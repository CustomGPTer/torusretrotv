package uk.jj.torusretrotv.emu

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Smb
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import uk.jj.torusretrotv.library.ZipPick

/**
 * Turns a game's location into a file path an engine can open. Games read in place where possible:
 * a plain path, or a USB document mapped to its real path. Zipped games are unpacked once into the
 * cache; a disc (cue sheet, playlist or CloneCD image) seen only through the folder picker or on a network
 * folder is copied with every file it needs, keeping their folders, so the engine finds them all.
 *
 * Nothing half-copied is ever used: every file is written to a temporary name, checked, then put in place, and a
 * game's cached copy only counts once all of it arrived.
 */
class Content(private val c: Context) {
    private val open = ArrayList<ParcelFileDescriptor>()
    private val cache = File(c.cacheDir, "run").apply { mkdirs() }

    /** Links to open files, each in a folder for its disc. Only ever removed one by one, never followed. */
    private val links = File(c.cacheDir, "links").apply { listFiles()?.forEach { d -> d.listFiles()?.forEach { it.delete() } } }

    /** Progress for slow copies (0..1), and the name being worked on. */
    var progress: ((Float, String) -> Unit)? = null

    fun close() { open.forEach { runCatching { it.close() } }; open.clear() }

    fun path(g: Game): String {
        val top = File(cache, g.id)
        disc = 0
        val path = if (g.discs.size > 1) {
            // Older versions kept every disc in this one folder, each clearing the one before.
            if (complete(top)) top.deleteRecursively()
            val m3u = File(top, "${g.title.replace(Regex("[^A-Za-z0-9 ]"), "").trim().ifEmpty { "game" }}.m3u")
            val lines = g.discs.map { loc -> disc++; one(loc, g) }
            top.mkdirs()
            m3u.writeText(lines.joinToString("\n") + "\n")
            m3u.absolutePath
        } else one(g.location, g)
        // The copies played longest ago are cleared first when room is needed, so playing one counts as using it.
        if (top.isDirectory) top.setLastModified(System.currentTimeMillis())
        return path
    }

    /** The disc being got ready (1, 2...) for games on more than one; 0 for the rest. */
    private var disc = 0

    private fun one(location: String, g: Game): String {
        // "folder/game.zip#game.sfc": only when the part before '#' really is an archive (a '#' can be in a plain name).
        val hash = Scanner.archiveEnd(location)
        if (hash != null) {
            val archive = location.substring(0, hash)
            val entry = location.substring(hash + 1)
            when {
                archive.lowercase().endsWith(".7z") -> return un7z(archive, entry, g)
                archive.lowercase().endsWith(".zip") -> return unzip(archive, entry, g)
            }
        }
        if (location.lowercase().endsWith(".7z")) return un7z(location, null, g)
        if (location.startsWith("smb://")) return fromNetwork(location, g)
        if (!location.startsWith("content://")) {
            if (!File(location).isFile) error("This game's file isn't there any more. If it's on a USB drive, plug it back in and try again.")
            return location
        }
        val uri = Uri.parse(location)
        realPath(uri)?.let { return it }
        val name = runCatching { DocumentsContract.getDocumentId(uri) }.getOrDefault(location).substringAfterLast('/').substringAfterLast(':')
        if (isSheet(name)) return copySheet(uri, g)
        return picked(uri, name, g)
    }

    /**
     * A single file seen only through the folder picker. Where the TV lets the open handle be opened again by path,
     * the engine reads it in place through a link with the file's own name (engines go by the file type). Where it
     * doesn't, the file is copied first, as network games are.
     */
    private fun picked(uri: Uri, name: String, g: Game): String {
        val dir = stage(g)
        val out = File(dir, safeRel(name))
        val pfd = c.contentResolver.openFileDescriptor(uri, "r") ?: error("Couldn't open the game on the USB drive.")
        val link = File(links, "$disc").apply { mkdirs() }.let { File(it, safeRel(name)) }
        link.delete()
        val inPlace = runCatching {
            android.system.Os.symlink("/proc/self/fd/${pfd.fd}", link.path)
            java.io.RandomAccessFile(link, "r").use { it.length() == pfd.statSize && it.read() >= 0 }
        }.getOrDefault(false)
        if (inPlace) { open += pfd; return link.path }
        link.delete(); pfd.close()
        val doc = documentInfo(uri)
        val meta = File(dir, ".source")
        val want = "$name|${doc.first}|${doc.second}"
        if (complete(dir) && out.isFile && (doc.first < 0 || out.length() == doc.first) && meta.isFile && meta.readText() == want) return out.path
        startOver(dir)
        ensureRoom(if (doc.first > 0) doc.first else size(g), g)
        val input = c.contentResolver.openInputStream(uri) ?: error("Couldn't open the game on the USB drive.")
        try { writeChecked(input, out, doc.first, name) { } } catch (e: Exception) { startOver(dir); throw e }
        progress?.invoke(1f, "")
        meta.writeText(want); markComplete(dir)
        return out.path
    }

    /** A document's size and last-changed time (-1 where the TV doesn't say). */
    private fun documentInfo(u: Uri): Pair<Long, Long> = runCatching {
        c.contentResolver.query(u, arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use {
            if (it.moveToFirst()) (if (it.isNull(0)) -1L else it.getLong(0)) to (if (it.isNull(1)) -1L else it.getLong(1)) else null
        }
    }.getOrNull() ?: (-1L to -1L)

    /** "USB volume:folder/file" from the picker becomes /storage/<volume>/folder/file when that can be read directly. */
    private fun realPath(uri: Uri): String? = runCatching {
        val id = DocumentsContract.getDocumentId(uri)
        val vol = id.substringBefore(':'); val rel = id.substringAfter(':', "")
        val base = if (vol.equals("primary", true)) Environment.getExternalStorageDirectory().absolutePath else "/storage/$vol"
        File(base, rel).takeIf { it.isFile && it.canRead() }?.absolutePath
    }.getOrNull()

    private fun stream(location: String): InputStream =
        if (location.startsWith("smb://")) Smb.stream(Smb.parse(location) ?: error("Couldn't open the archive"))
        else if (location.startsWith("content://")) c.contentResolver.openInputStream(Uri.parse(location)) ?: error("Couldn't open the archive")
        else File(location).inputStream()

    /** The folder a game (or one disc of it) is staged in. Marked complete only once everything is there, so a cut-off copy is never reused. */
    private fun stage(g: Game) = File(cache, if (disc > 0) "${g.id}/disc$disc" else g.id).apply { mkdirs() }
    /** About how big the game is (for a game on several discs, one disc). */
    private fun size(g: Game) = if (disc > 0) g.size / g.discs.size else g.size
    private fun complete(dir: File) = File(dir, ".complete").exists()
    private fun markComplete(dir: File) = runCatching { File(dir, ".complete").createNewFile() }
    private fun startOver(dir: File) { dir.deleteRecursively(); dir.mkdirs() }

    private fun unzip(zip: String, entry: String, g: Game): String {
        val dir = stage(g)
        // A zipped disc (cue sheet plus tracks) is unpacked whole, keeping the zip's folders, so the engine finds the tracks.
        val all = ZipPick.needsAll(entry)
        fun wanted(name: String) = !name.endsWith("/") && (all || name.substringAfterLast('/') == entry)
        fun target(name: String) = File(dir, if (all) safeRel(name) else entry)
        val real = if (zip.startsWith("smb://")) null else if (zip.startsWith("content://")) realPath(Uri.parse(zip)) else zip
        var main: File? = null
        if (complete(dir)) {
            // Already unpacked: find the entry again (its folder inside the zip may not be the top).
            dir.walkTopDown().firstOrNull { it.isFile && it.name == entry }?.let { return it.absolutePath }
        }
        startOver(dir)
        if (real != null) {
            ZipFile(real).use { z ->
                val list = z.entries().asSequence().filter { wanted(it.name) }.toList()
                if (list.none { it.name.substringAfterLast('/') == entry }) error("The game isn't in its zip any more.")
                ensureRoom(list.sumOf { it.size.coerceAtLeast(0) }, g)
                val total = list.sumOf { it.size.coerceAtLeast(0) }; var done = 0L
                for (e in list) {
                    val out = target(e.name)
                    z.getInputStream(e).use { i -> writeChecked(i, out, e.size, e.name.substringAfterLast('/')) { n -> done += n; if (total > 0) progress?.invoke(done.toFloat() / total, e.name.substringAfterLast('/')) } }
                    if (e.name.substringAfterLast('/') == entry) main = out
                }
            }
        } else {
            ensureRoom(size(g), g)
            ZipInputStream(stream(zip)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!wanted(e.name)) continue
                    val out = target(e.name)
                    writeChecked(z, out, e.size.takeIf { it > 0 } ?: -1, e.name.substringAfterLast('/'), closeInput = false) { }
                    if (e.name.substringAfterLast('/') == entry) { main = out; if (!all) break }
                }
            }
        }
        val m = main ?: run { startOver(dir); error("The game isn't in its zip any more.") }
        markComplete(dir)
        return m.absolutePath
    }

    /** A .7z is read from the drive when it can be; from a network folder or the folder picker it's copied first. */
    private fun un7z(archive: String, entry: String?, g: Game): String {
        val dir = stage(g)
        if (entry != null && complete(dir)) dir.walkTopDown().firstOrNull { it.isFile && it.name == entry }?.let { return it.absolutePath }
        startOver(dir)
        val local = when {
            archive.startsWith("smb://") -> null
            archive.startsWith("content://") -> realPath(Uri.parse(archive))
            else -> archive.takeIf { File(it).isFile } ?: error("This game's file isn't there any more. If it's on a USB drive, plug it back in and try again.")
        }
        ensureRoom(size(g) * (if (local == null) 2 else 1), g)
        val src = local?.let { File(it) } ?: run {
            val copy = File(dir, "game.7z.part")
            try { stream(archive).use { i -> copy.outputStream().use { copy(i, it, g.size, archive.substringAfterLast('/').substringAfterLast("%2F")) } } }
            catch (e: Exception) { copy.delete(); throw e }
            copy
        }
        try {
            val out = uk.jj.torusretrotv.library.SevenZ.extract(src, entry, dir) { p, n -> progress?.invoke(p, n) }
            progress?.invoke(1f, "")
            if (local == null) src.delete()
            markComplete(dir)
            return out.absolutePath
        } catch (e: Exception) { startOver(dir); throw e }
        finally { if (local == null) src.delete() }
    }

    /**
     * A disc seen only through the folder picker: the sheet and every file it needs (tracks, the discs of a playlist,
     * a CloneCD image's .img and .sub) are copied with their folders kept.
     */
    private fun copySheet(sheet: Uri, g: Game): String {
        val dir = stage(g)
        val sheetId = DocumentsContract.getDocumentId(sheet)
        val tree = DocumentsContract.getTreeDocumentId(sheet)
        val treeUri = DocumentsContract.buildTreeDocumentUri(sheet.authority, tree)
        val parentDoc = sheetId.substringBeforeLast('/')
        val sheetName = sheetId.substringAfterLast('/').substringAfterLast(':')
        fun doc(rel: String) = DocumentsContract.buildDocumentUriUsingTree(treeUri, normalise("$parentDoc/$rel"))
        fun size(u: Uri): Long = documentInfo(u).first
        val files = companions(sheetName) { rel -> c.contentResolver.openInputStream(doc(rel))?.bufferedReader()?.use { it.readText() } }
        if (complete(dir) && files.all { optional(it) || File(dir, safeRel(it)).let { f -> f.isFile && (size(doc(it)) < 0 || f.length() == size(doc(it))) } }) return File(dir, safeRel(sheetName)).absolutePath
        startOver(dir)
        ensureRoom(files.sumOf { size(doc(it)).coerceAtLeast(0) }, g)
        for ((i, rel) in files.withIndex()) {
            val u = doc(rel)
            progress?.invoke(i / files.size.toFloat(), rel.substringAfterLast('/'))
            val input = runCatching { c.contentResolver.openInputStream(u) }.getOrNull()
            if (input == null) { if (optional(rel)) continue; startOver(dir); error("${rel.substringAfterLast('/')} isn't next to the game on the USB drive.") }
            try { writeChecked(input, File(dir, safeRel(rel)), size(u), rel.substringAfterLast('/')) { } } catch (e: Exception) { startOver(dir); throw e }
        }
        progress?.invoke(1f, "")
        markComplete(dir)
        return File(dir, safeRel(sheetName)).absolutePath
    }

    /** Copies with progress (for network folders and zips, which can take a while). */
    private fun copy(i: InputStream, o: java.io.OutputStream, total: Long, name: String) {
        val buf = ByteArray(1 shl 20); var done = 0L; var last = 0L
        while (true) {
            val r = i.read(buf); if (r < 0) break
            o.write(buf, 0, r); done += r
            if (total > 0 && done - last > (2 shl 20)) { last = done; progress?.invoke((done.toFloat() / total).coerceIn(0f, 1f), name) }
        }
    }

    /**
     * Writes one file: to a temporary name, then checks it's complete ([expected] bytes, when known), then puts it
     * in place. Anything short or failing leaves nothing behind under the real name.
     */
    private fun writeChecked(input: InputStream, out: File, expected: Long, name: String, closeInput: Boolean = true, onBytes: (Long) -> Unit) {
        out.parentFile?.mkdirs()
        val tmp = File(out.path + ".part")
        var done = 0L; var last = 0L
        try {
            tmp.outputStream().use { o ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val r = input.read(buf); if (r < 0) break
                    o.write(buf, 0, r); done += r; onBytes(r.toLong())
                    if (expected > 0 && done - last > (2 shl 20)) { last = done; progress?.invoke((done.toFloat() / expected).coerceIn(0f, 1f), name) }
                }
            }
        } finally { if (closeInput) runCatching { input.close() } }
        if (expected >= 0 && done != expected) { tmp.delete(); error("$name didn't copy in full. Check the drive or network and try again.") }
        out.delete()
        if (!tmp.renameTo(out)) { tmp.delete(); error("$name couldn't be put in place. Check the TV's free space.") }
    }

    /**
     * Network games are copied to the TV once and kept with the last few played, so the next start is instant. A disc
     * brings every file it needs. A cached copy is used again only if the file on the network folder is unchanged
     * (same size and date); anything else is copied afresh.
     */
    private fun fromNetwork(location: String, g: Game): String {
        val a = Smb.parse(location) ?: error("That network location isn't right.")
        val dir = stage(g)
        val parent = a.path.substringBeforeLast('/', "")
        val name = a.path.substringAfterLast('/')
        fun addr(rel: String) = a.copy(path = normalise(if (parent.isEmpty()) rel else "$parent/$rel"))
        val files = companions(name) { rel -> runCatching { Smb.stream(addr(rel)).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull() }
        val infos = files.associateWith { Smb.info(addr(it)) }.filter { (rel, i) -> i != null || !optional(rel) }
        val meta = File(dir, ".source")
        val want = infos.entries.joinToString("\n") { (rel, i) -> "$rel|${i?.first}|${i?.second}" }
        val fresh = complete(dir) && meta.isFile && meta.readText() == want && infos.values.all { it != null } &&
            infos.keys.all { rel -> File(dir, safeRel(rel)).let { f -> f.isFile && f.length() == infos[rel]!!.first } }
        if (!fresh) {
            startOver(dir)
            ensureRoom(infos.values.sumOf { it?.first?.coerceAtLeast(0) ?: 0 }, g)
            for (rel in infos.keys) {
                val i = infos[rel]
                try { Smb.stream(addr(rel)).use { s -> writeChecked(s, File(dir, safeRel(rel)), i?.first ?: -1, rel.substringAfterLast('/'), closeInput = false) { } } }
                catch (e: Exception) { startOver(dir); error("Couldn't copy the game from the network folder. " + Smb.explain(e)) }
            }
            meta.writeText(want)
            markComplete(dir)
        }
        progress?.invoke(1f, "")
        return File(dir, safeRel(name)).absolutePath
    }

    /**
     * Unpacked and copied games are kept for the last few played, within 2 GB and always leaving room for saves.
     * Room is made before copying (not after), longest unplayed first; the game being started is never removed. For a
     * game on several discs, room is made for the whole set before the first is copied.
     */
    private fun ensureRoom(bytes: Long, g: Game) {
        val reserve = reserve(g.system)
        val limit = 2L * 1024 * 1024 * 1024
        val dirs = cache.listFiles()?.filter { it.isDirectory && it.name != g.id }?.sortedBy { it.lastModified() }?.toMutableList() ?: return
        fun size(d: File) = d.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val incoming = if (disc > 0) maxOf(bytes, g.size - size(File(cache, g.id))) else bytes
        var total = dirs.sumOf(::size)
        fun free() = runCatching { StatFs(cache.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        while (dirs.isNotEmpty() && (total + incoming > limit || free() < incoming + reserve)) {
            val d = dirs.removeAt(0); total -= size(d); d.deleteRecursively()
        }
        if (free() < incoming + reserve) error("There isn't room on the TV to copy this game and still keep your saves safe. Free some space, or play it from a USB drive.")
    }

    companion object {
        /** Room always left on the TV for a system's saves: a PSP or N64 moment is large, a cartridge one is tiny. */
        fun reserve(system: String): Long = (when (system) { "psp", "n64" -> 300L; "ps1", "amiga" -> 100L; else -> 20L }) * 1024 * 1024

        private val cueFile = Regex("FILE\\s+\"?([^\"\\n]+?)\"?\\s+\\w+\\s*$", RegexOption.MULTILINE)
        fun cueFiles(text: String): List<String> = cueFile.findAll(text).map { it.groupValues[1].trim() }.toList()
        fun m3uFiles(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

        /** Files a disc can do without (a CloneCD image's subchannel data). */
        fun optional(rel: String) = rel.lowercase().endsWith(".sub")

        /** Sheet types that need other files with them. */
        fun isSheet(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("cue", "m3u", "ccd")

        /** "a/b/../c" -> "a/c", backslashes to slashes. */
        fun normalise(p: String): String {
            val out = ArrayList<String>()
            for (part in p.replace('\\', '/').split('/')) when (part) { "", "." -> {}; ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex); else -> out += part }
            return (if (p.startsWith("/")) "/" else "") + out.joinToString("/")
        }

        /** A relative path that can't leave the folder it's put in. */
        fun safeRel(p: String): String = normalise(p).trimStart('/').split('/').filter { it != ".." && it.isNotBlank() }.joinToString("/").ifBlank { "file" }

        /**
         * Every file a game needs, relative to the first one: the file itself, a cue sheet's tracks, a playlist's
         * discs (and their tracks), a CloneCD image's .img and .sub. [read] gives a sheet's text.
         */
        fun companions(first: String, read: (String) -> String?): List<String> {
            val out = LinkedHashSet<String>()
            fun add(rel: String, depth: Int) {
                val r = normalise(rel)
                if (!out.add(r) || depth > 3) return
                val base = r.substringBeforeLast('/', "")
                fun child(x: String) = if (base.isEmpty()) x else "$base/$x"
                when (r.substringAfterLast('.', "").lowercase()) {
                    "cue" -> read(r)?.let { cueFiles(it).forEach { t -> add(child(t.replace('\\', '/')), depth + 1) } }
                    "m3u" -> read(r)?.let { m3uFiles(it).forEach { t -> add(child(t.replace('\\', '/')), depth + 1) } }
                    "ccd" -> { val stem = r.substringBeforeLast('.'); out += "$stem.img"; out += "$stem.sub" }
                }
            }
            add(first, 0)
            return out.toList()
        }
    }
}
