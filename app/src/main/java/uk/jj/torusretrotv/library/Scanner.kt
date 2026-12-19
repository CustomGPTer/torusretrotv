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

/** A file or folder in a source: on a USB stick through Android's document access, or a plain path. */
sealed class Node {
    abstract val name: String
    abstract val size: Long
    abstract val isDir: Boolean
    abstract val location: String
    abstract fun children(): List<Node>
    abstract fun open(): InputStream
    abstract fun bytes(): Bytes
    val ext: String get() = name.substringAfterLast('.', "").lowercase()

    class Doc(private val c: Context, private val tree: Uri, val docId: String, override val name: String, override val size: Long, override val isDir: Boolean) : Node() {
        val uri: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
        override val location: String get() = uri.toString()
        override fun children(): List<Node> {
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val out = ArrayList<Node>()
            runCatching {
                c.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { cur ->
                    while (cur.moveToNext()) {
                        val dir = cur.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR
                        out += Doc(c, tree, cur.getString(0), cur.getString(1) ?: "", if (cur.isNull(2)) 0 else cur.getLong(2), dir)
                    }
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
        override val location: String get() = file.absolutePath
        override fun children(): List<Node> = file.listFiles()?.map { Plain(it) } ?: emptyList()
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

/** Random access through a file descriptor (for documents). */
class PfdBytes(private val pfd: ParcelFileDescriptor) : Bytes {
    private val raf = RandomAccessFile("/proc/self/fd/${pfd.fd}", "r")
    override val length: Long get() = pfd.statSize
    override fun read(at: Long, n: Int): ByteArray {
        if (at < 0 || at >= length) return ByteArray(0)
        val len = minOf(n.toLong(), length - at).toInt()
        val b = ByteArray(len); raf.seek(at); raf.readFully(b); return b
    }
    override fun close() { runCatching { raf.close() }; pfd.close() }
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

    suspend fun scan(c: Context, source: Source, overrides: Map<String, String>, progress: (ScanState) -> Unit): List<Game>? = withContext(Dispatchers.IO) {
        val root = Node.root(c, source.location) ?: return@withContext null
        val files = ArrayList<Pair<Node, String>>() // node, folder path
        fun walk(n: Node, path: String, depth: Int) {
            if (depth > MAX_DEPTH) return
            val kids = n.children()
            progress(ScanState(true, source.label, path.ifBlank { "/" }, 0, files.size))
            for (k in kids) {
                if (k.name.startsWith(".")) continue
                if (k.isDir) { if (k.name.lowercase() !in skipDirs) walk(k, "$path/${k.name}", depth + 1) }
                else if (BiosFiles.isBiosName(k.name)) runCatching { BiosFiles.offer(k) }
                else if (k.ext in Systems.allExtensions || k.ext == "cue" || k.ext == "m3u") files += k to path
            }
        }
        walk(root, "", 0)

        // Files referenced by playlists and cue sheets are part of another game, not games of their own.
        val claimed = HashSet<String>()
        for ((n, path) in files) if (n.ext == "cue" || n.ext == "m3u" || n.ext == "ccd") {
            runCatching { n.open().bufferedReader().use { it.readText() } }.getOrNull()?.let { text ->
                val refs = if (n.ext == "cue") Regex("FILE\\s+\"?([^\"\\n]+?)\"?\\s+\\w+\\s*$", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1].trim() }.toList()
                           else text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                refs.forEach { claimed += "$path/${it.substringAfterLast('/').substringAfterLast('\\')}".lowercase() }
                if (n.ext == "ccd") claimed += "$path/${n.name.substringBeforeLast('.')}.img".lowercase()
            }
        }

        val byPath = files.associate { (n, path) -> "$path/${n.name}".lowercase() to n }
        val out = ArrayList<Game>()
        var checked = 0
        for ((n, path) in files) {
            checked++
            if ("$path/${n.name}".lowercase() in claimed) continue
            progress(ScanState(true, source.label, path.ifBlank { "/" }, out.size, checked))
            val g = runCatching { identify(n, source, overrides) { name -> byPath["$path/$name".lowercase()] } }.getOrNull() ?: continue
            out += g
        }
        mergeDiscs(out)
    }

    /** Puts "(Disc 1)", "(Disc 2)"... of the same game into one entry. */
    private fun mergeDiscs(games: List<Game>): List<Game> {
        val (multi, single) = games.partition { discPattern.containsMatchIn(it.fileName) && it.system in setOf("ps1", "amiga") }
        val merged = multi.groupBy { it.system + "|" + discPattern.replace(it.fileName.substringBeforeLast('.'), "").trim().lowercase() }.values.map { set ->
            val ordered = set.sortedBy { discPattern.find(it.fileName)?.groupValues?.get(1)?.toIntOrNull() ?: 99 }
            val first = ordered.first()
            first.copy(
                title = discPattern.replace(first.title, "").trim(),
                fullName = discPattern.replace(first.fullName, "").replace(Regex("\\s+"), " ").trim(),
                discs = ordered.map { it.location },
                size = ordered.sumOf { it.size },
            )
        }
        return single + merged
    }

    private fun identify(n: Node, source: Source, overrides: Map<String, String>, sibling: (String) -> Node?): Game? {
        var ext = n.ext
        var location = n.location
        var crc = ""
        var inner = n.name
        var size = n.size
        if (ext == "7z" && n is Node.Plain) {
            // A 7z lists its files (and their CRCs) in its header, so only that is read.
            val entry = SevenZ.first(n.file) { it.substringAfterLast('.', "").lowercase() in Systems.allExtensions - "zip" - "7z" }
            if (entry != null) {
                inner = entry.first; crc = entry.second; size = entry.third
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
        }
        val forced = overrides[location]?.let { Systems.of(it) }
        val system: GameSystem? = forced ?: pickSystem(n, ext, inner)
        var serial = ""
        if (system != null && crc.isEmpty() && n.ext != "zip" && n.ext != "7z") {
            when (system.media) {
                Media.DISC, Media.HANDHELD -> if (system.id == "ps1" || system.id == "psp") serial = discSerial(n, system.id, sibling) ?: ""
                else -> {}
            }
            if (serial.isEmpty() && n.size <= CRC_LIMIT && system.id != "psp" && system.id != "ps1") crc = crc(n, system.id)
        }
        if (system == null) {
            return Game(id = id(source.id, location), system = UNSORTED, title = Titles.clean(inner), fullName = inner.substringBeforeLast('.'),
                location = location, source = source.id, size = size, fileName = inner, crc = crc)
        }
        val db = (if (crc.isNotEmpty()) GameDb.byCrc(system.id, crc) else null)
            ?: (if (serial.isNotEmpty()) GameDb.bySerial(system.id, serial) else null)
            ?: GameDb.byName(system.id, inner)
        val base = Game(id = id(source.id, if (crc.isNotEmpty()) "${system.id}:$crc" else location), system = system.id, title = "", fullName = "",
            location = location, source = source.id, size = size, fileName = inner, crc = crc, serial = serial)
        return describe(base, system, db)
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

    /** The system for a file type, reading the file where the type is shared between systems. */
    private fun pickSystem(n: Node, ext: String, name: String): GameSystem? {
        val owners = Systems.all.filter { ext in it.extensions }
        if (owners.size == 1) {
            val s = owners.first()
            // A .gb that only works in colour goes with the Game Boy Color games.
            if (s.id == "gb" && n.ext != "zip") runCatching { n.bytes().use { b -> if ((b.read(0x143, 1).firstOrNull()?.toInt() ?: 0) and 0xFF == 0xC0) return Systems.GBC } }
            if (s.id == "md" && ext == "bin") return if (looksMegaDrive(n)) Systems.MD else null
            return s
        }
        if (n.ext == "zip") return owners.firstOrNull()
        return runCatching {
            n.bytes().use { b ->
                when (ext) {
                    "iso", "chd" -> if (ext == "chd") chdSystem(b) else isoSystem(ImageSectors(b))
                    "pbp" -> if (Sfo.fromPbp(b)["CATEGORY"] == "ME") Systems.PS1 else Systems.PSP
                    "img", "ccd" -> Systems.PS1
                    else -> owners.firstOrNull()
                }
            }
        }.getOrNull()
    }

    private fun looksMegaDrive(n: Node): Boolean = runCatching {
        n.bytes().use { b -> val h = String(b.read(0x100, 16), Charsets.US_ASCII); h.startsWith("SEGA") || h.contains("SEGA") }
    }.getOrDefault(false)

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
    private fun crc(n: Node, system: String): String = runCatching {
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
    }.getOrDefault("")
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
    fun rank(name: String): Int = sheets.indexOf(name.substringAfterLast('.', "").lowercase()).let { if (it < 0) sheets.size else it }
    /** A cue sheet or playlist needs the other files in the zip with it. */
    fun needsAll(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("m3u", "cue", "ccd")
}

/** .7z game archives: the file list (with CRCs) and unpacking one file. */
object SevenZ {
    fun first(f: File, want: (String) -> Boolean): Triple<String, String, Long>? = runCatching {
        org.apache.commons.compress.archivers.sevenz.SevenZFile.builder().setFile(f).get().use { z ->
            val best = z.entries.filter { !it.isDirectory && want(it.name) }.minByOrNull { ZipPick.rank(it.name) } ?: return@use null
            // Some archives don't store the checksum: work it out for cartridge-sized games.
            val crc = if (best.hasCrc) "%08X".format(best.crcValue) else if (best.size in 1..(64L shl 20)) {
                val c = java.util.zip.CRC32(); val buf = ByteArray(1 shl 16)
                z.getInputStream(best).use { i -> while (true) { val r = i.read(buf); if (r < 0) break; c.update(buf, 0, r) } }
                "%08X".format(c.value)
            } else ""
            Triple(best.name.substringAfterLast('/'), crc, best.size)
        }
    }.getOrNull()

    /** Unpacks [entry] (or, when it's a cue sheet or playlist, every file) from [f] into [dir]. Returns the entry's file. */
    fun extract(f: File, entry: String?, dir: File, progress: (Float, String) -> Unit): File {
        org.apache.commons.compress.archivers.sevenz.SevenZFile.builder().setFile(f).get().use { z ->
            val files = z.entries.filter { !it.isDirectory }
            val target = (if (entry != null) files.firstOrNull { it.name.substringAfterLast('/') == entry }
                else files.filter { it.name.substringAfterLast('.', "").lowercase() in Systems.allExtensions - "zip" - "7z" }.minByOrNull { ZipPick.rank(it.name) })
                ?: error("The game isn't in its 7z archive any more.")
            val name = target.name.substringAfterLast('/')
            val all = ZipPick.needsAll(name)
            val total = if (all) files.sumOf { it.size } else target.size
            var done = 0L; var last = 0L
            // Entries have to be read in order; ones not wanted are skipped.
            var e = z.nextEntry
            while (e != null) {
                val n = e.name.substringAfterLast('/')
                if (!e.isDirectory && (e === target || e.name == target.name || all)) {
                    val out = File(dir, n); val tmp = File(dir, "$n.part")
                    tmp.outputStream().use { o ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val r = z.read(buf); if (r < 0) break
                            o.write(buf, 0, r); done += r
                            if (total > 0 && done - last > (2 shl 20)) { last = done; progress((done.toFloat() / total).coerceIn(0f, 1f), name) }
                        }
                    }
                    out.delete(); tmp.renameTo(out)
                    if (!all) break
                }
                e = z.nextEntry
            }
            return File(dir, name).takeIf { it.isFile } ?: error("The game couldn't be unpacked from its 7z archive.")
        }
    }
}
