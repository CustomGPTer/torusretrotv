package uk.jj.torusretrotv.library

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.security.bc.BCSecurityProvider
import java.io.FilterInputStream
import java.io.InputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * Network folders: shared folders on a NAS or computer (SMB 2 and 3, the kind Windows, macOS and
 * almost every NAS offer). Locations look like smb://host/share/folder.
 */
object Smb {
    data class Address(val host: String, val share: String, val path: String) {
        override fun toString() = "smb://$host/$share" + if (path.isEmpty()) "" else "/$path"
        fun child(name: String) = copy(path = if (path.isEmpty()) name else "$path/$name")
        val win: String get() = path.replace('/', '\\')
    }

    fun parse(location: String): Address? {
        if (!location.startsWith("smb://")) return null
        val parts = location.removePrefix("smb://").trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        return Address(parts[0], parts[1], parts.drop(2).joinToString("/"))
    }

    /** Makes smb://host/share/folder from what people type: \\host\share\folder, host/share, smb://... */
    fun normalise(input: String): String? {
        val t = input.trim().replace('\\', '/').removePrefix("smb:").trim('/')
        val parts = t.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        return "smb://" + parts.joinToString("/")
    }

    /** True when [a] is the folder [root] or inside it (same computer and share, whole folder names only). */
    fun within(a: Address, root: Address): Boolean {
        if (!a.host.equals(root.host, true) || !a.share.equals(root.share, true)) return false
        if (root.path.isEmpty()) return true
        val p = a.path.lowercase(); val r = root.path.lowercase().trimEnd('/')
        return p == r || p.startsWith("$r/")
    }

    /**
     * User name and password for a location; the main app reads them from the library (the most specific folder
     * that contains it wins, so a parent and a child folder with different logins each get their own), the game
     * screen from its start-up details.
     */
    var credentials: (String) -> Pair<String, String>? = { loc -> runCatching {
        val a = parse(loc) ?: return@runCatching null
        Library.data.value.sources.filter { it.kind == SourceKind.NETWORK }
            .mapNotNull { s -> parse(s.location)?.takeIf { within(a, it) }?.let { s to it } }
            .maxByOrNull { it.second.path.length }?.first
            ?.let { it.user to uk.jj.torusretrotv.core.Secret.open(it.secret) }
    }.getOrNull() }

    private val client by lazy {
        SMBClient(SmbConfig.builder()
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(20, TimeUnit.SECONDS).withSoTimeout(30, TimeUnit.SECONDS)
            .withMultiProtocolNegotiate(true).withSigningRequired(false)
            .withDfsEnabled(false)
            .build())
    }
    private val sessions = HashMap<String, Session>()
    private val shares = HashMap<String, DiskShare>()

    private fun auth(user: String, pass: String): AuthenticationContext {
        if (user.isBlank()) return AuthenticationContext.guest()
        val domain = user.substringBefore('\\', "")
        val name = user.substringAfter('\\')
        return AuthenticationContext(name, pass.toCharArray(), domain.ifBlank { null })
    }

    /** The share for [a], connecting (or reconnecting) as needed. */
    @Synchronized fun share(a: Address, creds: Pair<String, String>? = credentials(a.toString())): DiskShare {
        val user = creds?.first ?: ""; val pass = creds?.second ?: ""
        val who = "$user|${pass.hashCode()}"
        val key = "${a.host.lowercase()}|${a.share.lowercase()}|$who"
        shares[key]?.let { if (it.isConnected) return it; shares.remove(key) }
        val sKey = "${a.host.lowercase()}|$who"
        var session = sessions[sKey]?.takeIf { it.connection.isConnected }
        if (session == null) {
            val conn: Connection = client.connect(a.host)
            session = try { conn.authenticate(auth(user, pass)) } catch (e: Exception) {
                // Many home NAS boxes accept "guest" but not an empty name.
                if (user.isBlank()) conn.authenticate(AuthenticationContext.anonymous()) else throw e
            }
            sessions[sKey] = session
        }
        val share = session!!.connectShare(a.share) as? DiskShare ?: error("${a.share} isn't a shared folder.")
        shares[key] = share
        return share
    }

    /** Drops cached connections to [a]'s computer (a NAS that slept or restarted leaves dead ones behind). */
    @Synchronized fun forget(a: Address) {
        val h = a.host.lowercase() + "|"
        shares.keys.filter { it.startsWith(h) }.forEach { k -> runCatching { shares.remove(k)?.close() } }
        sessions.keys.filter { it.startsWith(h) }.forEach { k -> runCatching { sessions.remove(k)?.connection?.close() } }
    }

    /** Runs [block] against [a]'s share, reconnecting once if the old connection has gone dead. */
    fun <T> retry(a: Address, block: (DiskShare) -> T): T = try { block(share(a)) } catch (e: Exception) {
        if (e is com.hierynomus.mssmb2.SMBApiException && ("LOGON_FAILURE" in (e.message ?: "") || "ACCESS_DENIED" in (e.message ?: "") || "OBJECT_NAME_NOT_FOUND" in (e.message ?: ""))) throw e
        forget(a); block(share(a))
    }

    /** Tries a location; returns null when it works, or a message saying what went wrong. */
    fun check(location: String, user: String, pass: String): String? {
        val a = parse(location) ?: return "Type it like \\\\192.168.1.20\\Games"
        return runCatching {
            val s = share(a, user to pass)
            if (a.path.isNotEmpty() && !s.folderExists(a.win)) return "The folder ${a.path} isn't on ${a.share}."
            s.list(a.win.ifEmpty { "" }); null
        }.getOrElse { e -> explain(e) }
    }

    fun explain(e: Throwable): String {
        val m = (e.message ?: "") + " " + (e.cause?.message ?: "")
        return when {
            "LOGON_FAILURE" in m || "ACCESS_DENIED" in m -> "The name or password wasn't accepted."
            "BAD_NETWORK_NAME" in m -> "There's no shared folder with that name."
            "UnknownHost" in e.javaClass.simpleName || "resolve" in m -> "The TV couldn't find that computer. Try its IP address, like 192.168.1.20."
            "timed out" in m || "Timeout" in m || "ConnectException" in e.javaClass.name || "refused" in m -> "The computer didn't answer. Check it's switched on and sharing is on."
            "NOT_SUPPORTED" in m || "dialect" in m.lowercase() -> "That device only speaks the old SMB 1. Turn on SMB 2 or 3 in its settings."
            else -> "Couldn't open it (${m.trim().take(80)})."
        }
    }

    fun reachable(location: String): Boolean = runCatching {
        val a = parse(location) ?: return false
        retry(a) { s -> if (a.path.isEmpty()) true else s.folderExists(a.win) }
    }.getOrDefault(false)

    fun openRead(a: Address): com.hierynomus.smbj.share.File =
        retry(a) { it.openFile(a.win, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null) }

    fun size(a: Address): Long = runCatching { retry(a) { it.getFileInformation(a.win).standardInformation.endOfFile } }.getOrDefault(-1)

    /** A file's size and last-changed time, or null if it isn't there (or can't be reached). */
    fun info(a: Address): Pair<Long, Long>? = runCatching {
        retry(a) { val i = it.getFileInformation(a.win); i.standardInformation.endOfFile to i.basicInformation.changeTime.toEpochMillis() }
    }.getOrNull()

    /** A stream of the whole file; closing it closes the file on the server. */
    fun stream(a: Address): InputStream {
        val f = openRead(a)
        return object : FilterInputStream(f.inputStream) { override fun close() { runCatching { super.close() }; runCatching { f.close() } } }
    }
}

/** A file or folder in a network share. */
class SmbNode(val addr: Smb.Address, override val name: String, override val size: Long, override val isDir: Boolean, override val modified: Long = 0) : Node() {
    override val location: String get() = addr.toString()
    override fun children(): List<Node> = Smb.retry(addr) { it.list(addr.win) }.filter { it.fileName != "." && it.fileName != ".." }.map { f ->
        val dir = f.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
        SmbNode(addr.child(f.fileName), f.fileName, f.endOfFile, dir, runCatching { f.lastWriteTime.toEpochMillis() }.getOrDefault(0))
    }
    override fun open(): InputStream = Smb.stream(addr)
    override fun bytes(): Bytes = SmbBytes(Smb.openRead(addr), size)
}

/** Random access to a network file, reading only the parts asked for. */
class SmbBytes(private val f: com.hierynomus.smbj.share.File, override val length: Long) : Bytes {
    override fun read(at: Long, n: Int): ByteArray {
        if (at < 0 || at >= length) return ByteArray(0)
        val len = minOf(n.toLong(), length - at).toInt()
        val out = ByteArray(len); var got = 0
        while (got < len) { val r = f.read(out, at + got, got, len - got); if (r <= 0) break; got += r }
        return if (got == len) out else out.copyOf(got)
    }
    override fun close() { runCatching { f.close() } }
}
