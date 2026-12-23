package uk.jj.torusretrotv.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uk.jj.torusretrotv.core.Store
import java.io.File
import java.util.UUID

/** A USB drive (or SD card) the TV can see right now. */
data class Drive(val label: String, val uuid: String, val path: File?, val volume: StorageVolume?, val readOnly: Boolean = false)

/**
 * Where games come from: USB drives (opened through [Access]), network folders, and files sent from a phone, which
 * land in the app's own Inbox folder.
 */
object Sources {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun inbox(c: Context): File = File(c.filesDir, "inbox").apply { mkdirs() }

    /** Removable drives currently plugged in. */
    fun drives(c: Context): List<Drive> {
        val sm = c.getSystemService(StorageManager::class.java) ?: return emptyList()
        // Read-only cards and drives count too: games are only read, and saves live on the TV.
        return sm.storageVolumes.filter { it.isRemovable && (it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY) }.map { v ->
            val uuid = v.uuid ?: ""
            val path = (if (Build.VERSION.SDK_INT >= 30) v.directory else null) ?: File("/storage/$uuid").takeIf { uuid.isNotEmpty() }
            Drive(v.getDescription(c) ?: "USB drive", uuid, path, v, readOnly = v.state == Environment.MEDIA_MOUNTED_READ_ONLY)
        }
    }

    /** Called with the folder the player picked. */
    fun onPicked(c: Context, uri: Uri) {
        runCatching { c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
        val volume = docId.substringBefore(':')
        val label = drives(c).firstOrNull { it.uuid == volume }?.label ?: "USB drive"
        val folder = docId.substringAfter(':', "")
        add(c, SourceKind.USB, uri.toString(), if (folder.isBlank()) label else "$label · ${folder.substringAfterLast('/')}", volume)
    }

    fun ensureInbox(c: Context) {
        val path = inbox(c).absolutePath
        if (Library.data.value.sources.none { it.location == path }) Library.addSource(Source("inbox", SourceKind.PHONE, path, "Sent from phone"))
    }

    /** Whether anything sent from a phone is on the TV (games or not). */
    fun inboxUsed(c: Context): Boolean = inbox(c).list()?.isNotEmpty() == true

    /** Deletes every game sent from a phone from the TV. Saves are kept, so a game sent again carries on. */
    fun clearInbox(c: Context) {
        val app = c.applicationContext
        scope.launch {
            inbox(app).listFiles()?.forEach { it.deleteRecursively() }
            Library.data.value.sources.firstOrNull { it.kind == SourceKind.PHONE }?.let { Library.replaceGames(it.id, emptyList(), System.currentTimeMillis()) }
        }
    }

    fun add(c: Context, kind: SourceKind, location: String, label: String, volume: String = "") {
        val existing = Library.data.value.sources.firstOrNull { it.location == location }
        // A folder added before keeps the identity it had, so its games link back to their saves, favourites and history.
        val s = existing ?: Source(Library.knownSourceId(location) ?: UUID.randomUUID().toString().take(8), kind, location, label, volume)
        Library.addSource(s)
        scanAll(c, only = s.id)
    }

    /** Whether a drive has been added whole (not just one or more folders on it). */
    fun wholeDriveAdded(d: Drive): Source? = Library.data.value.sources.firstOrNull { s ->
        s.location == d.path?.absolutePath ||
            (s.volume == d.uuid && s.location.startsWith("content://") && runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(s.location)).substringAfter(':', "").isBlank() }.getOrDefault(false))
    }

    /** Folders added from a drive (through the folder picker). */
    fun foldersOn(d: Drive): List<Source> = Library.data.value.sources.filter { it.volume == d.uuid && it != wholeDriveAdded(d) }

    /** Old readable passwords (from before) are sealed with the key store now, or dropped from disk if it doesn't work. */
    fun sealOldPasswords() {
        val old = Library.data.value.sources.filter { uk.jj.torusretrotv.core.Secret.needsResealing(it.secret) }
        if (old.isEmpty()) return
        Library.store.update { d -> d.copy(sources = d.sources.map { s ->
            if (!uk.jj.torusretrotv.core.Secret.needsResealing(s.secret)) s
            else s.copy(secret = uk.jj.torusretrotv.core.Secret.reseal(s.secret) ?: "")
        }) }
        Library.store.flush()
    }

    /** Waits while a game is being played: the drive, the network and the TV's processor are left to it. */
    private suspend fun hold() { while (uk.jj.torusretrotv.link.Link.playing.value != null) kotlinx.coroutines.delay(1000) }

    private val queued = LinkedHashSet<String>()
    private var everything = false
    private var scanning = false

    /**
     * Re-reads sources (all, or one) and refreshes which are reachable. Scans run one at a time: asking again while one
     * runs queues the source (asking twice for the same one only runs it once more), so a late result can never
     * replace a newer one or bring back a source that was removed meanwhile.
     */
    fun scanAll(c: Context, only: String? = null) {
        val app = c.applicationContext
        synchronized(this) {
            if (only == null) everything = true else queued += only
            if (scanning) return
            scanning = true
        }
        job = scope.launch {
            try {
                while (true) {
                    val ids = synchronized(this@Sources) {
                        if (!everything && queued.isEmpty()) { scanning = false; return@launch }
                        val list = if (everything) Library.data.value.sources.map { it.id } else queued.toList()
                        everything = false; queued.clear(); list
                    }
                    // Network folders are checked first (and waited for), so one that's come back is scanned straight away.
                    refreshOnline(app, wait = true)
                    var skippedSources = 0; var partial = false
                    for (id in ids) {
                        hold()
                        val s = Library.data.value.sources.firstOrNull { it.id == id } ?: continue
                        if (s.id in Library.offline.value) { skippedSources++; continue }
                        val r = Scanner.scan(app, s, Library.data.value.systemOverrides, ::hold) { Library.scan.value = it }
                        if (r == null) { skippedSources++; continue }
                        if (!r.complete) partial = true
                        hold()
                        Library.replaceGames(s.id, r.games, System.currentTimeMillis(), complete = r.complete)
                        Covers.fetch(Library.titles(r.games, Store.settings.value.region).map { it.main })
                    }
                    Library.scan.value = ScanState(false, message = when {
                        partial -> "Some folders couldn't be read, so the games already found there were kept. Try again when the drive or network is back."
                        skippedSources > 0 -> "Library up to date, except ${if (skippedSources == 1) "one source that couldn't be reached" else "$skippedSources sources that couldn't be reached"}."
                        else -> "Library up to date"
                    })
                }
            } finally {
                synchronized(this@Sources) { scanning = false }
                if (Library.scan.value.running) Library.scan.value = ScanState(false)
            }
        }
    }

    fun reachable(c: Context, location: String): Boolean = if (location.startsWith("smb://")) Smb.reachable(location)
    else if (location.startsWith("content://"))
        runCatching { androidx.documentfile.provider.DocumentFile.fromTreeUri(c, Uri.parse(location))?.let { it.exists() && it.canRead() } == true }.getOrDefault(false)
    else File(location).let { it.isDirectory && it.canRead() }

    /**
     * Which sources can be reached now. Always off the screen's thread: a drive that's just been plugged in or a
     * sleeping NAS can take a moment to answer. With [wait], returns once every one has been checked.
     */
    fun refreshOnline(c: Context, wait: Boolean = false) {
        val app = c.applicationContext
        if (wait) check(app) else scope.launch { check(app) }
    }

    private fun check(c: Context) {
        val (net, local) = Library.data.value.sources.partition { it.kind == SourceKind.NETWORK }
        for (part in listOf(local, net)) {
            if (part.isEmpty()) continue
            val down = part.filter { !reachable(c, it.location) }.map { it.id }.toSet()
            val here = Library.data.value.sources.map { it.id }.toSet()
            Library.offline.update { now -> (now.filter { id -> part.none { it.id == id } } + down).filter { it in here }.toSet() }
        }
    }

    /**
     * Adds a network folder after checking it opens, or with [change] gives one that's already here a new address (its
     * games and saves stay with it). Returns null on success or what went wrong.
     */
    suspend fun addNetwork(c: Context, input: String, user: String, pass: String, change: String? = null): String? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val loc = Smb.normalise(input) ?: return@withContext "Type it like \\\\192.168.1.20\\Games"
        val sources = Library.data.value.sources
        val existing = sources.firstOrNull { it.location.equals(loc, true) }
        if (change != null && existing != null && existing.id != change) return@withContext "That folder is already in your library as ${existing.label}."
        Smb.check(loc, user, pass)?.let { return@withContext it }
        val a = Smb.parse(loc)!!
        val label = "${a.share}" + (if (a.path.isNotEmpty()) " · ${a.path.substringAfterLast('/')}" else "") + " on ${a.host}"
        val secret = uk.jj.torusretrotv.core.Secret.seal(pass)
        val id = change?.takeIf { x -> sources.any { it.id == x } } ?: existing?.id
        if (change != null && id == change) Library.moveSource(id, loc, label, user, secret)
        else {
            // A folder added before keeps the identity it had, so its games link back to their saves, favourites and history.
            val s = existing ?: Source(Library.knownSourceId(loc) ?: UUID.randomUUID().toString().take(8), SourceKind.NETWORK, loc, label)
            Library.addSource(s.copy(user = user, secret = secret))
        }
        val s = Library.data.value.sources.firstOrNull { it.location == loc || it.id == id } ?: return@withContext null
        Library.offline.update { it - s.id }
        scanAll(c, only = s.id)
        null
    }
}
