package uk.jj.torusretrotv.library

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import uk.jj.torusretrotv.emu.Content

/** A file or folder in a source: on a USB stick through Android's document access, or a plain path. */
sealed class Node {
    abstract val name: String
    abstract val size: Long
    abstract val isDir: Boolean
    /** When the file was last changed (0 when that isn't known). */
    abstract val modified: Long
    abstract val location: String
    abstract fun children(): List<Node>
    abstract fun open(): InputStream
    abstract fun bytes(): Bytes
    val ext: String get() = name.substringAfterLast('.', "").lowercase()

    class Doc(private val c: Context, private val tree: Uri, val docId: String, override val name: String, override val size: Long, override val isDir: Boolean, override val modified: Long = 0) : Node() {
        val uri: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
        override val location: String get() = uri.toString()
        override fun children(): List<Node> {
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val out = ArrayList<Node>()
            // A folder that can't be read is an error, not an empty folder (so the games known in it aren't dropped).
            val cur = c.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null) ?: throw java.io.IOException("Couldn't read the folder")
            cur.use {
                while (it.moveToNext()) {
                    val dir = it.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR
                    out += Doc(c, tree, it.getString(0), it.getString(1) ?: "", if (it.isNull(2)) 0 else it.getLong(2), dir, if (it.isNull(4)) 0 else it.getLong(4))
                }
            }
            return out
        }
        override fun open(): InputStream = c.contentResolver.openInputStream(uri) ?: error("can't open")
        override fun bytes(): Bytes {
            val pfd = c.contentResolver.openFileDescriptor(uri, "r") ?: error("can't open")
            return PfdBytes(pfd)
        }
    }

    class Plain(val file: File) : Node() {
        override val name: String get() = file.name
        override val size: Long get() = file.length()
        override val isDir: Boolean get() = file.isDirectory
        override val modified: Long get() = file.lastModified()
        override val location: String get() = file.absolutePath
        override fun children(): List<Node> = (file.listFiles() ?: throw java.io.IOException("Couldn't read ${file.name}")).map { Plain(it) }
        override fun open(): InputStream = FileInputStream(file)
        override fun bytes(): Bytes = FileBytes(RandomAccessFile(file, "r"))
    }

    companion object {
        fun root(c: Context, location: String): Node? = if (location.startsWith("smb://")) {
            Smb.parse(location)?.let { a -> runCatching { Smb.share(a); SmbNode(a, a.path.substringAfterLast('/'), 0, true) }.getOrNull() }
        } else if (location.startsWith("content://")) {
            val tree = Uri.parse(location)
            runCatching { Doc(c, tree, DocumentsContract.getTreeDocumentId(tree), "", 0, true) }.getOrNull()
        } else File(location).takeIf { it.isDirectory }?.let { Plain(it) }
    }
}

/**
 * Random access through a document's own open handle. (Opening it again by its /proc path would be checked against the
 * app's own permissions, not the ones that came with the document, and refused on many TVs.)
 */
class PfdBytes(private val pfd: ParcelFileDescriptor) : Bytes {
    private val ch = FileInputStream(pfd.fileDescriptor).channel
    override val length: Long get() = pfd.statSize
    override fun read(at: Long, n: Int): ByteArray {
        if (at < 0 || at >= length) return ByteArray(0)
        val b = java.nio.ByteBuffer.allocate(minOf(n.toLong(), length - at).toInt())
        while (b.hasRemaining()) if (ch.read(b, at + b.position()) < 0) break
        return if (b.hasRemaining()) b.array().copyOf(b.position()) else b.array()
    }
    override fun close() { runCatching { ch.close() }; pfd.close() }
}

/**
 * Walks a source and works out what every game file is:
 * 1. The file type usually says the system.
 * 2. Where a type is shared (.bin, .iso, .chd, .pbp) the file itself is read to tell.
 * 3. Each game is fingerprinted (CRC32, or the disc's serial) and named from the built-in catalogue.
 * 4. Anything still unknown is kept as Unsorted for the player to place once.
 */
object Scanner {
    const val UNSORTED = "unsorted"
    private const val MAX_DEPTH = 8
    private const val CRC_LIMIT = 96L * 1024 * 1024
    private val discPattern = Regex("\\((?:Disc|Disk|CD)\\s*(\\d+)(?:\\s*of\\s*\\d+)?\\)", RegexOption.IGNORE_CASE)
    private val skipDirs = setOf("android", "lost.dir", ".thumbnails", "\$recycle.bin", "system volume information", ".trashes", "dcim", "music", "movies")

    /** What a scan found. [complete] is false when a folder or file couldn't be read: then nothing known should be dropped. */
    data class Result(val games: List<Game>, val complete: Boolean, val skipped: Int)

    suspend fun scan(c: Context, source: Source, overrides: Map<String, String>, hold: suspend () -> Unit = {}, progress: (ScanState) -> Unit): Result? = withContext(Dispatchers.IO) {
        val cache = ScanCache.open(c.cacheDir, source.id)
        // The player's own choices, by file (an archive's choice is stored with the name of the game inside it).
        val chosen = overrides.entries.associate { fileOf(it.key) to it.value }
        val root = Node.root(c, source.location) ?: return@withContext null
        val files = ArrayList<Pair<Node, String>>() // node, folder path
        var complete = true
        var skipped = 0
        fun walk(n: Node, path: String, depth: Int) {
            if (depth > MAX_DEPTH) return
            val kids = try { n.children() } catch (e: Exception) { complete = false; return }
            progress(ScanState(true, source.label, path.ifBlank { "/" }, 0, files.size))
            for (k in kids) {
                if (k.name.startsWith(".")) continue
                if (k.isDir) { if (k.name.lowercase() !in skipDirs) walk(k, "$path/${k.name}", depth + 1) }
                else if (BiosFiles.isBiosName(k.name)) runCatching { BiosFiles.offer(k) }
                else if (k.ext in Systems.allExtensions || k.ext == "cue" || k.ext == "m3u" || k.ext == "ccd") files += k to path
            }
        }
        walk(root, "", 0)

        // Files referenced by playlists and cue sheets are part of another game, not games of their own.
        val claimed = HashSet<String>()
        for ((n, path) in files) if (n.ext == "cue" || n.ext == "m3u" || n.ext == "ccd") {
            runCatching { n.open().bufferedReader().use { it.readText() } }.getOrNull()?.let { text ->
                val refs = when (n.ext) { "cue" -> Content.cueFiles(text); "m3u" -> Content.m3uFiles(text); else -> emptyList() }
                refs.forEach { claimed += "$path/${it.replace('\\', '/')}".lowercase().let { p -> Content.normalise(p) } }
                if (n.ext == "ccd") { val base = n.name.substringBeforeLast('.'); listOf("img", "sub").forEach { claimed += "$path/$base.$it".lowercase() } }
            }
        }

        val byPath = files.associate { (n, path) -> "$path/${n.name}".lowercase() to n }
        val out = ArrayList<Pair<Game, String>>()
        var checked = 0
        for ((n, path) in files) {
            checked++
            // A game is being played: the stick or network is left to it.
            hold()
            if ("$path/${n.name}".lowercase() in claimed) continue
            progress(ScanState(true, source.label, path.ifBlank { "/" }, out.size, checked, skipped = skipped))
            val g = try { identify(n, source, chosen[n.location] ?: "", cache) { name -> byPath[Content.normalise("$path/${name.replace('\\', '/')}".lowercase())] } }
                catch (e: Exception) { complete = false; skipped++; null } ?: continue
            out += g to path
        }
        cache.save(complete)
        Result(uniqueIds(mergeDiscs(out), source.id), complete, skipped)
    }

    /** The file on the source that a game's location points into: the archive for "folder/game.zip#game.sfc", else the file itself. */
    fun fileOf(location: String): String = archiveEnd(location)?.let { location.substring(0, it) } ?: location

    /** Where the '#' after an archive's name is, or null for a plain file. ('#' can be in a plain name, and in the name inside.) */
    fun archiveEnd(location: String): Int? = archiveMark.find(location)?.range?.last
    private val archiveMark = Regex("\\.(?:zip|7z)#", RegexOption.IGNORE_CASE)

    /** The identity a game is given: by its content (system and CRC) where known, else by where it is. */
    fun idFor(source: String, system: String, crc: String, location: String): String =
        id(source, if (crc.isNotEmpty() && system != UNSORTED) "$system:$crc" else location)

    /** The identity of a further copy of a game the same source already has: by where that copy is. */
    fun copyId(source: String, location: String): String = id(source, "dup:$location")

    /**
     * Two entries must never share an identity (they'd share saves, and the screens need each to be distinct). When
     * two files give the same one, the first keeps it and the others are told apart by where they are.
     */
    private fun uniqueIds(games: List<Game>, source: String): List<Game> {
        val seen = HashSet<String>()
        return games.sortedBy { it.location }.map { g ->
            if (seen.add(g.id)) g else { val alt = copyId(source, g.location); seen.add(alt); g.copy(id = alt) }
        }
    }

    /** Puts "(Disc 1)", "(Disc 2)"... of the same game, in the same folder, into one entry. */
    private fun mergeDiscs(games: List<Pair<Game, String>>): List<Game> {
        val (multi, single) = games.partition { (g, _) -> discPattern.containsMatchIn(g.fileName) && g.system in setOf("ps1", "amiga") }
        val merged = multi.groupBy { (g, folder) -> folder.lowercase() + "|" + g.system + "|" + discPattern.replace(g.fileName.substringBeforeLast('.'), "").trim().lowercase() }.values.flatMap { set ->
            val ordered = set.map { it.first }.sortedBy { discPattern.find(it.fileName)?.groupValues?.get(1)?.toIntOrNull() ?: 99 }
            val numbers = ordered.map { discPattern.find(it.fileName)?.groupValues?.get(1)?.toIntOrNull() }
            // The same disc number twice means two different copies sit together: keep them apart rather than guess.
            if (numbers.toSet().size != numbers.size) return@flatMap ordered
            val first = ordered.first()
            listOf(first.copy(
                title = discPattern.replace(first.title, "").trim(),
                fullName = discPattern.replace(first.fullName, "").replace(Regex("\\s+"), " ").trim(),
                discs = ordered.map { it.location },
                size = ordered.sumOf { it.size },
            ))
        }
        return single.map { it.first } + merged
    }

    /** What kind of game a file is, or null when it isn't one. [forced] is the system the player chose for it, if any. */
    private fun identify(n: Node, source: Source, forced: String, cache: ScanCache, sibling: (String) -> Node?): Game? {
        val e = cache.get(n, forced) ?: look(n, forced, sibling)?.let { l ->
            // A disc whose serial couldn't be found is looked at again next time (it may only have been a bad read).
            if (l.serial.isEmpty() && (l.system == "ps1" || l.system == "psp")) l else cache.put(n, forced, l)
        } ?: return null
        if (e.system == NOT_A_GAME) return null
        val system = Systems.of(e.system) ?: return Game(id = idFor(source.id, UNSORTED, e.crc, e.location), system = UNSORTED, title = Titles.clean(e.inner),
            fullName = e.inner.substringBeforeLast('.'), location = e.location, source = source.id, size = e.size, fileName = e.inner, crc = e.crc)
        val db = (if (e.crc.isNotEmpty()) GameDb.byCrc(system.id, e.crc) else null)
            ?: (if (e.serial.isNotEmpty()) GameDb.bySerial(system.id, e.serial) else null)
            ?: GameDb.byName(system.id, e.inner)
        val base = Game(id = idFor(source.id, system.id, e.crc, e.location), system = system.id, title = "", fullName = "",
            location = e.location, source = source.id, size = e.size, fileName = e.inner, crc = e.crc, serial = e.serial)
        return describe(base, system, db)
    }

    private const val NOT_A_GAME = "-"
    private val nothing = ScanCache.Entry("", NOT_A_GAME, "", "", "", 0, "")

    /**
     * Reads a file to find its system and fingerprint. An error reading it is thrown, never taken for "no fingerprint".
     * Null for an archive with no game in it (or one that couldn't be opened just now, so that isn't remembered).
     */
    private fun look(n: Node, chosen: String, sibling: (String) -> Node?): ScanCache.Entry? {
        if (n.size == 0L && n.modified > 0) return nothing // an empty file is never a game
        var ext = n.ext
        var location = n.location
        var crc = ""
        var inner = n.name
        var size = n.size
        /** The start of the game file inside an archive, so its system can be read from it rather than guessed. */
        var head: Bytes? = null
        if (ext == "7z") {
            // A 7z lists its files (and their CRCs) in its header, so only that is read (from any kind of source).
            val entry = runCatching { n.bytes().use { b -> SevenZ.first(BytesChannel(b)) { it.substringAfterLast('.', "").lowercase() in Systems.allExtensions - "zip" - "7z" } } }.getOrNull()
            if (entry != null) {
                inner = entry.name; crc = entry.crc; size = entry.size; head = entry.head?.let { MemBytes(it, entry.size) }
                ext = inner.substringAfterLast('.', "").lowercase()
                location = n.location + "#" + inner
            }
        }
        if (ext == "zip") {
            // Zips are opened only to look at the list inside; the CRC is already stored there.
            val entry = zipEntry(n) ?: return null
            inner = entry.first; crc = entry.second; size = entry.third
            ext = inner.substringAfterLast('.', "").lowercase()
            location = n.location + "#" + inner
            if (Systems.all.count { ext in it.extensions } > 1 || ext in checked) head = runCatching { zipHead(n, inner) }.getOrNull()?.let { MemBytes(it, size) }
        }
        // A zipped cue sheet's CRC is the sheet's, not the disc's: it can't tell two discs apart, so it isn't used as identity.
        if (ZipPick.needsAll(inner) && n.ext in setOf("zip", "7z")) crc = ""
        val forced = Systems.of(chosen)
        if (forced == null && !couldBeGame(n, ext, head)) return nothing
        val system: GameSystem? = forced ?: pickSystem(n, ext, inner, head)
        var serial = ""
        if (system != null && crc.isEmpty() && n.ext != "zip" && n.ext != "7z") {
            if (system.id == "ps1" || system.id == "psp") serial = discSerial(n, system.id, sibling) ?: ""
            else if (n.size <= CRC_LIMIT) crc = crc(n, system.id)
        }
        return ScanCache.Entry("", system?.id ?: "", crc, serial, inner, size, location)
    }

    /** File types that ordinary files share: README.md, setup.exe, a camera card's .img, a music playlist. */
    internal val checked = setOf("md", "exe", "img", "bin", "m3u")

    /**
     * Whether a file of a shared type really is a game. The start of the file says: a Mega Drive game isn't readable
     * text, a PlayStation program starts "PS-X EXE", a disc image has a PlayStation disc's file system, and a playlist
     * lists discs or floppies. Anything that can't be read here is given the benefit of the doubt.
     */
    private fun couldBeGame(n: Node, ext: String, head: Bytes?): Boolean {
        if (ext !in checked || ext == "bin") return true
        val archived = n.ext == "zip" || n.ext == "7z"
        if (archived && head == null) return true
        fun <T> content(f: (Bytes) -> T): T? = if (archived) head?.let { runCatching { f(it) }.getOrNull() } else runCatching { n.bytes().use(f) }.getOrNull()
        return when (ext) {
            "md" -> content { b -> looksMegaDrive(b) || !isText(b.read(0, 512)) } ?: true
            "exe" -> content { b -> String(b.read(0, 8), Charsets.US_ASCII) == "PS-X EXE" } ?: true
            "img" -> content { b -> isoSystem(ImageSectors(b)) == Systems.PS1 } ?: false
            "m3u" -> archived || runCatching { n.open().bufferedReader().use { it.readText() } }.getOrNull()?.let { t ->
                Content.m3uFiles(t).any { f -> f.substringAfterLast('.', "").lowercase().let { x -> x in Systems.AMIGA.extensions || x in discs } } } ?: true
            else -> true
        }
    }
    private val discs = setOf("cue", "chd", "pbp", "ccd", "img", "iso", "bin", "ecm", "mds", "toc", "cbn")

    /** Readable text: no control characters other than line breaks and tabs. */
    private fun isText(b: ByteArray): Boolean = b.isNotEmpty() && b.none { val c = it.toInt() and 0xFF; c < 0x20 && c != 0x09 && c != 0x0A && c != 0x0C && c != 0x0D || c == 0x7F }

    /** The first part (up to 1 MiB) of one file inside a zip, for telling which system it's for. */
    private fun zipHead(n: Node, entry: String, limit: Int = 1 shl 20): ByteArray? {
        fun take(i: java.io.InputStream): ByteArray { val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024)
            while (out.size() < limit) { val r = i.read(buf, 0, minOf(buf.size, limit - out.size())); if (r < 0) break; out.write(buf, 0, r) }; return out.toByteArray() }
        if (n is Node.Plain) ZipFile(n.file).use { z -> val e = z.entries().asSequence().firstOrNull { it.name.substringAfterLast('/') == entry } ?: return null; return z.getInputStream(e).use(::take) }
        ZipInputStream(n.open()).use { z -> while (true) { val e = z.nextEntry ?: return null; if (e.name.substringAfterLast('/') == entry) return take(z) } }
    }

    /** Fills in names and details from the catalogue entry, or from the file name when the game isn't listed. */
    fun describe(g: Game, system: GameSystem, db: DbEntry?): Game {
        val full = db?.fullName ?: g.fileName.substringBeforeLast('.')
        return g.copy(
            system = system.id, fullName = full, title = Titles.clean(full), region = Titles.region(full),
            year = db?.year ?: "", publisher = db?.publisher ?: "", developer = db?.developer ?: "", genre = db?.genre ?: "",
            players = db?.players ?: 0, rating = db?.rating ?: "", known = db != null, serial = g.serial.ifEmpty { db?.serial ?: "" },
        )
    }

    private fun id(source: String, key: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest("$source|$key".toByteArray())
        return d.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun zipEntry(n: Node): Triple<String, String, Long>? {
        // Plain files can use ZipFile (reads the central directory only); documents are streamed.
        if (n is Node.Plain) runCatching {
            ZipFile(n.file).use { z ->
                val e = z.entries().asSequence().filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in Systems.allExtensions - "zip" }.minByOrNull { ZipPick.rank(it.name) }
                    ?: return null
                return Triple(e.name.substringAfterLast('/'), "%08X".format(e.crc), e.size)
            }
        }
        // Elsewhere read just the zip's index from its end, so a big zip on a network folder isn't downloaded.
        runCatching { n.bytes().use { b -> ZipIndex.first(b) { it.substringAfterLast('.', "").lowercase() in Systems.allExtensions - "zip" } } }.getOrNull()?.let { return it }
        return runCatching {
            ZipInputStream(n.open()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.isDirectory && e.name.substringAfterLast('.', "").lowercase() in Systems.allExtensions - "zip") {
                        // Streaming entries may not carry the CRC up front, so work it out.
                        val crc = CRC32(); val buf = ByteArray(64 * 1024); var total = 0L
                        while (true) { val r = z.read(buf); if (r < 0) break; crc.update(buf, 0, r); total += r }
                        return Triple(e.name.substringAfterLast('/'), "%08X".format(crc.value), total)
                    }
                }
                null
            }
        }.getOrNull()
    }

    /**
     * The system for a file type, reading the file where the type is shared between systems. For a game inside an
     * archive, [head] is the start of the game itself (never the archive's own bytes). If it still can't be told, null:
     * the game goes to Unsorted and the player picks, rather than it being sent to the wrong engine.
     */
    private fun pickSystem(n: Node, ext: String, name: String, head: Bytes?): GameSystem? {
        val owners = Systems.all.filter { ext in it.extensions }
        val archived = n.ext == "zip" || n.ext == "7z"
        fun <T> content(f: (Bytes) -> T): T? = if (archived) head?.let { runCatching { f(it) }.getOrNull() } else runCatching { n.bytes().use(f) }.getOrNull()
        if (owners.size == 1) {
            val s = owners.first()
            // A .gb that only works in colour goes with the Game Boy Color games.
            if (s.id == "gb" && !archived) runCatching { n.bytes().use { b -> if ((b.read(0x143, 1).firstOrNull()?.toInt() ?: 0) and 0xFF == 0xC0) return Systems.GBC } }
            if (s.id == "md" && ext == "bin") return if (content(::looksMegaDrive) == true) Systems.MD else null
            return s
        }
        if (ext == "m3u") {
            // A playlist goes with what it lists: floppy images for the Amiga, discs for the PlayStation.
            val text = if (archived) null else runCatching { n.open().bufferedReader().use { it.readText() } }.getOrNull()
            val exts = text?.let { Content.m3uFiles(it).map { f -> f.substringAfterLast('.', "").lowercase() } } ?: emptyList()
            return when { exts.any { it in Systems.AMIGA.extensions } -> Systems.AMIGA; exts.isNotEmpty() -> Systems.PS1; else -> null }
        }
        return content { b ->
            when (ext) {
                "iso", "chd" -> if (ext == "chd") chdSystem(b) else isoSystem(ImageSectors(b))
                "pbp" -> if (Sfo.fromPbp(b)["CATEGORY"] == "ME") Systems.PS1 else Systems.PSP
                "img", "ccd" -> Systems.PS1
                else -> null
            }
        }
    }

    private fun looksMegaDrive(b: Bytes): Boolean = runCatching { val h = String(b.read(0x100, 16), Charsets.US_ASCII); h.startsWith("SEGA") || h.contains("SEGA") }.getOrDefault(false)

    private fun isoSystem(r: SectorReader): GameSystem? {
        val iso = Iso9660(r)
        val id = iso.systemId.uppercase()
        return when {
            "PSP" in id -> Systems.PSP
            "PLAYSTATION" in id -> Systems.PS1
            iso.read("PSP_GAME/PARAM.SFO", 16) != null -> Systems.PSP
            iso.read("SYSTEM.CNF", 16) != null -> Systems.PS1
            else -> null
        }
    }

    /** CHD files say whether they hold a CD (PlayStation) or a DVD (PSP) in their metadata. */
    private fun chdSystem(b: Bytes): GameSystem {
        val head = b.read(0, 256 * 1024)
        val s = String(head, Charsets.ISO_8859_1)
        return if ("CHT2" in s || "CHTR" in s || "CHCD" in s) Systems.PS1 else Systems.PSP
    }

    private fun discSerial(n: Node, system: String, sibling: (String) -> Node?): String? = runCatching {
        when (n.ext) {
            "cue" -> {
                val text = n.open().bufferedReader().use { it.readText() }
                val first = Regex("FILE\\s+\"?([^\"\\n]+?)\"?\\s+\\w+\\s*$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.trim() ?: return null
                val bin = sibling(first.substringAfterLast('/').substringAfterLast('\\')) ?: return null
                bin.bytes().use { b -> DiscInfo.ps1Serial(Iso9660(ImageSectors(b))) }
            }
            "pbp" -> n.bytes().use { b -> Sfo.fromPbp(b)["DISC_ID"]?.let { GameDb.normSerial(it) } }
            "cso" -> n.bytes().use { b -> DiscInfo.pspId(Iso9660(CsoSectors(b))) }
            "iso", "img", "bin" -> n.bytes().use { b -> val iso = Iso9660(ImageSectors(b)); if (system == "psp") DiscInfo.pspId(iso) else DiscInfo.ps1Serial(iso) }
            else -> null
        }
    }.getOrNull()

    /** CRC32 of the game data, ignoring copier headers and fixing N64 byte order so it matches the catalogue. */
    private fun crc(n: Node, system: String): String =
        n.open().buffered(256 * 1024).use { inp ->
            val crc = CRC32()
            val buf = ByteArray(256 * 1024)
            var first = true
            var skip = if (system == "snes" && n.size % 1024 == 512L) 512 else 0
            var swap = 0
            while (true) {
                var r = inp.read(buf); if (r < 0) break
                var off = 0
                if (skip > 0) { val s = minOf(skip, r); off = s; skip -= s }
                if (first && system == "n64" && r >= 4) {
                    swap = when { buf[0] == 0x37.toByte() && buf[1] == 0x80.toByte() -> 2; buf[0] == 0x40.toByte() && buf[1] == 0x12.toByte() -> 4; else -> 0 }
                }
                first = false
                if (swap == 2) { var i = off; while (i + 1 < r) { val t = buf[i]; buf[i] = buf[i + 1]; buf[i + 1] = t; i += 2 } }
                if (swap == 4) { var i = off; while (i + 3 < r) { val a = buf[i]; val b = buf[i + 1]; buf[i] = buf[i + 3]; buf[i + 1] = buf[i + 2]; buf[i + 2] = b; buf[i + 3] = a; i += 4 } }
                crc.update(buf, off, r - off)
            }
            "%08X".format(crc.value)
        }
}

/** Reads a zip's central directory (at the end of the file) without reading the rest. */
object ZipIndex {
    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, i: Int) = u16(b, i).toLong() or (u16(b, i + 2).toLong() shl 16)

    /** The entry whose name passes [want] (a cue sheet ahead of its tracks): its file name, CRC (hex) and size. */
    fun first(b: Bytes, want: (String) -> Boolean): Triple<String, String, Long>? {
        val tailLen = minOf(b.length, 65_557L).toInt()
        val tail = b.read(b.length - tailLen, tailLen)
        var e = tail.size - 22
        while (e >= 0 && !(tail[e] == 0x50.toByte() && tail[e + 1] == 0x4b.toByte() && tail[e + 2] == 5.toByte() && tail[e + 3] == 6.toByte())) e--
        if (e < 0) return null
        val cdSize = u32(tail, e + 12); val cdOff = u32(tail, e + 16)
        if (cdSize <= 0 || cdSize > 64L * 1024 * 1024 || cdOff == 0xFFFFFFFFL) return null
        val cd = b.read(cdOff, cdSize.toInt())
        var i = 0
        var best: Triple<String, String, Long>? = null; var bestRank = Int.MAX_VALUE
        while (i + 46 <= cd.size && u32(cd, i) == 0x02014b50L) {
            val crc = u32(cd, i + 16); val usize = u32(cd, i + 24)
            val nl = u16(cd, i + 28); val xl = u16(cd, i + 30); val cl = u16(cd, i + 32)
            if (i + 46 + nl > cd.size) break
            val name = String(cd, i + 46, nl, Charsets.UTF_8)
            if (!name.endsWith("/") && want(name)) {
                val r = ZipPick.rank(name)
                if (best == null || r < bestRank) { best = Triple(name.substringAfterLast('/'), "%08X".format(crc), usize); bestRank = r }
            }
            i += 46 + nl + xl + cl
        }
        return best
    }
}

/** Which file in a zip is the game: a disc's cue sheet or playlist comes before its track files. */
object ZipPick {
    private val sheets = listOf("m3u", "cue", "ccd", "chd", "pbp")
    /** Types that often are something else (a README.md, a cracktro .exe): picked only when there's nothing better. */
    private val doubtful = setOf("md", "exe", "img")
    fun rank(name: String): Int {
        val ext = name.substringAfterLast('.', "").lowercase()
        val i = sheets.indexOf(ext)
        return if (i >= 0) i else if (name.substringAfterLast('/').startsWith("readme", true)) sheets.size + 2 else if (ext in doubtful) sheets.size + 1 else sheets.size
    }
    /** A cue sheet or playlist needs the other files in the zip with it. */
    fun needsAll(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("m3u", "cue", "ccd")
}

/** .7z game archives: the file list (with CRCs) and unpacking one file. */
object SevenZ {
    data class Entry(val name: String, val crc: String, val size: Long, val head: ByteArray?)

    /** The game file listed in a 7z (from a file or any random-access source), its CRC and the start of it. */
    fun first(ch: java.nio.channels.SeekableByteChannel, want: (String) -> Boolean): Entry? = runCatching {
        org.apache.commons.compress.archivers.sevenz.SevenZFile.builder().setSeekableByteChannel(ch).get().use { z ->
            val best = z.entries.filter { !it.isDirectory && want(it.name) }.minByOrNull { ZipPick.rank(it.name) } ?: return@use null
            val shared = best.name.substringAfterLast('.', "").lowercase().let { e -> Systems.all.count { e in it.extensions } > 1 || e in Scanner.checked }
            var crc = if (best.hasCrc) "%08X".format(best.crcValue) else ""
            var head: ByteArray? = null
            // Some archives don't store the checksum (work it out for cartridge-sized games); shared file types need a look inside.
            if ((crc.isEmpty() && best.size in 1..(64L shl 20)) || shared) {
                val c = java.util.zip.CRC32(); val buf = ByteArray(1 shl 16); val h = java.io.ByteArrayOutputStream()
                z.getInputStream(best).use { i -> while (true) { val r = i.read(buf); if (r < 0) break
                    if (h.size() < (1 shl 20)) h.write(buf, 0, minOf(r, (1 shl 20) - h.size()))
                    if (crc.isNotEmpty() && h.size() >= (1 shl 20)) break
                    c.update(buf, 0, r) } }
                if (crc.isEmpty() && best.size in 1..(64L shl 20)) crc = "%08X".format(c.value)
                head = h.toByteArray()
            }
            Entry(best.name.substringAfterLast('/'), crc, best.size, head)
        }
    }.getOrNull()

    fun first(f: File, want: (String) -> Boolean): Triple<String, String, Long>? =
        java.nio.file.Files.newByteChannel(f.toPath()).use { ch -> first(ch, want)?.let { Triple(it.name, it.crc, it.size) } }

    /**
     * Unpacks [entry] (or, when it's a cue sheet or playlist, every file, keeping the archive's folders) from [f]
     * into [dir]. Each file is written to a temporary name and checked against its listed size before it's used.
     * Returns the entry's file.
     */
    fun extract(f: File, entry: String?, dir: File, progress: (Float, String) -> Unit): File {
        org.apache.commons.compress.archivers.sevenz.SevenZFile.builder().setFile(f).get().use { z ->
            val files = z.entries.filter { !it.isDirectory }
            val target = (if (entry != null) files.firstOrNull { it.name.substringAfterLast('/') == entry }
                else files.filter { it.name.substringAfterLast('.', "").lowercase() in Systems.allExtensions - "zip" - "7z" }.minByOrNull { ZipPick.rank(it.name) })
                ?: error("The game isn't in its 7z archive any more.")
            val name = target.name.substringAfterLast('/')
            val all = ZipPick.needsAll(name)
            fun out(n: String) = File(dir, if (all) Content.safeRel(n) else n.substringAfterLast('/'))
            val total = if (all) files.sumOf { it.size } else target.size
            var done = 0L; var last = 0L
            // Entries have to be read in order; ones not wanted are skipped.
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory && (e === target || e.name == target.name || all)) {
                    val o = out(e.name); o.parentFile?.mkdirs(); val tmp = File(o.path + ".part"); var wrote = 0L
                    tmp.outputStream().use { os ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val r = z.read(buf); if (r < 0) break
                            os.write(buf, 0, r); done += r; wrote += r
                            if (total > 0 && done - last > (2 shl 20)) { last = done; progress((done.toFloat() / total).coerceIn(0f, 1f), name) }
                        }
                    }
                    if (e.size >= 0 && wrote != e.size) { tmp.delete(); error("${e.name.substringAfterLast('/')} didn't unpack in full.") }
                    o.delete(); if (!tmp.renameTo(o)) { tmp.delete(); error("The game couldn't be unpacked. Check the TV's free space.") }
                    if (!all) break
                }
                e = z.nextEntry
            }
            return out(target.name).takeIf { it.isFile } ?: error("The game couldn't be unpacked from its 7z archive.")
        }
    }
}

/** A random-access source (a document or a network file) as a read-only channel, for reading archives in place. */
class BytesChannel(private val b: Bytes) : java.nio.channels.SeekableByteChannel {
    private var pos = 0L
    private var open = true
    override fun read(dst: java.nio.ByteBuffer): Int {
        if (pos >= b.length) return -1
        val got = b.read(pos, minOf(dst.remaining(), 1 shl 20))
        if (got.isEmpty()) return -1
        dst.put(got); pos += got.size; return got.size
    }
    override fun write(src: java.nio.ByteBuffer): Int = throw java.nio.channels.NonWritableChannelException()
    override fun position(): Long = pos
    override fun position(newPosition: Long): java.nio.channels.SeekableByteChannel { pos = newPosition; return this }
    override fun size(): Long = b.length
    override fun truncate(size: Long): java.nio.channels.SeekableByteChannel = throw java.nio.channels.NonWritableChannelException()
    override fun isOpen(): Boolean = open
    override fun close() { open = false }
}

/** The first part of a file held in memory; reads past it come back empty. */
class MemBytes(private val data: ByteArray, private val fullLength: Long) : Bytes {
    override val length: Long get() = fullLength
    override fun read(at: Long, n: Int): ByteArray {
        if (at < 0 || at >= data.size) return ByteArray(0)
        val len = minOf(n.toLong(), data.size - at).toInt()
        return data.copyOfRange(at.toInt(), at.toInt() + len)
    }
    override fun close() {}
}
