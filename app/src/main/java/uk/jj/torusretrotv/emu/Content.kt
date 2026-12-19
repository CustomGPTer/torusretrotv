package uk.jj.torusretrotv.emu

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Smb
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import uk.jj.torusretrotv.library.ZipPick

/**
 * Turns a game's location into a file path an engine can open. Games read in place where possible:
 * a plain path, or a USB document mapped to its real path. Zipped games are unpacked once into the
 * cache; a cue sheet seen only through the folder picker is copied with its tracks.
 */
class Content(private val c: Context) {
    private val open = ArrayList<ParcelFileDescriptor>()
    private val cache = File(c.cacheDir, "run").apply { mkdirs() }

    /** Progress for slow copies (0..1), and the name being worked on. */
    var progress: ((Float, String) -> Unit)? = null

    fun close() { open.forEach { runCatching { it.close() } }; open.clear() }

    fun path(g: Game): String {
        if (g.discs.size > 1) {
            val m3u = File(cache, "${g.id}/${g.title.replace(Regex("[^A-Za-z0-9 ]"), "")}.m3u")
            m3u.parentFile?.mkdirs()
            m3u.writeText(g.discs.joinToString("\n") { one(it, g) } + "\n")
            return m3u.absolutePath
        }
        return one(g.location, g)
    }

    private fun one(location: String, g: Game): String {
        if ('#' in location && location.substringAfterLast('#').contains('.')) {
            val archive = location.substringBeforeLast('#')
            return if (archive.lowercase().endsWith(".7z")) un7z(archive, location.substringAfterLast('#'), g)
            else unzip(archive, location.substringAfterLast('#'), g)
        }
        if (location.lowercase().endsWith(".7z")) return un7z(location, null, g)
        if (location.startsWith("smb://")) return fromNetwork(location, g)
        if (!location.startsWith("content://")) {
            if (!File(location).isFile) error("This game's file isn't there any more. If it's on a USB drive, plug it back in and try again.")
            return location
        }
        val uri = Uri.parse(location)
        realPath(uri)?.let { return it }
        val name = location.substringAfterLast("%2F").let { Uri.decode(it) }.substringAfterLast('/')
        if (name.lowercase().endsWith(".cue")) return copyCue(uri, g)
        // A single file the engine can read through the open handle.
        val pfd = c.contentResolver.openFileDescriptor(uri, "r") ?: error("Couldn't open the game on the USB drive.")
        open += pfd
        return "/proc/self/fd/${pfd.fd}"
    }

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

    private fun unzip(zip: String, entry: String, g: Game): String {
        val out = File(cache, "${g.id}/$entry")
        if (out.exists() && out.length() > 0) return out.absolutePath
        out.parentFile?.mkdirs()
        val tmp = File(out.path + ".part")
        val real = if (zip.startsWith("smb://")) null else if (zip.startsWith("content://")) realPath(Uri.parse(zip)) else zip
        // A zipped disc (cue sheet plus tracks) is unpacked whole so the engine can find the tracks.
        val all = ZipPick.needsAll(entry)
        fun others(name: String) = all && name.substringAfterLast('/') != entry && !name.endsWith("/")
        if (real != null) {
            ZipFile(real).use { z ->
                val e = z.entries().asSequence().firstOrNull { it.name.substringAfterLast('/') == entry } ?: error("The game isn't in its zip any more.")
                z.entries().asSequence().filter { others(it.name) }.forEach { t ->
                    val f = File(out.parentFile, t.name.substringAfterLast('/'))
                    if (!(f.exists() && f.length() == t.size)) z.getInputStream(t).use { i -> f.outputStream().use { i.copyTo(it, 1 shl 20) } }
                }
                z.getInputStream(e).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            }
        } else {
            var found = false
            ZipInputStream(stream(zip)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.name.substringAfterLast('/') == entry) {
                        tmp.outputStream().use { copy(z, it, e.size.takeIf { s -> s > 0 } ?: g.size, entry) }; found = true
                        if (!all) break
                    } else if (others(e.name)) {
                        File(out.parentFile, e.name.substringAfterLast('/')).outputStream().use { copy(z, it, g.size, e.name.substringAfterLast('/')) }
                    }
                }
            }
            if (!found) { tmp.delete(); error("The game isn't in its zip any more.") }
        }
        tmp.renameTo(out)
        trimCache(keep = g.id)
        return out.absolutePath
    }

    /** A .7z is read from the drive when it can be; from a network folder or the folder picker it's copied first. */
    private fun un7z(archive: String, entry: String?, g: Game): String {
        val dir = File(cache, g.id).apply { mkdirs() }
        if (entry != null) File(dir, entry).takeIf { it.isFile && it.length() > 0 }?.let { return it.absolutePath }
        val local = when {
            archive.startsWith("smb://") -> null
            archive.startsWith("content://") -> realPath(Uri.parse(archive))
            else -> archive.takeIf { File(it).isFile } ?: error("This game's file isn't there any more. If it's on a USB drive, plug it back in and try again.")
        }
        val src = local?.let { File(it) } ?: run {
            val copy = File(dir, "game.7z.part")
            try { stream(archive).use { i -> copy.outputStream().use { copy(i, it, g.size, archive.substringAfterLast('/').substringAfterLast("%2F")) } } }
            catch (e: Exception) { copy.delete(); throw e }
            copy
        }
        try {
            val out = uk.jj.torusretrotv.library.SevenZ.extract(src, entry, dir) { p, n -> progress?.invoke(p, n) }
            progress?.invoke(1f, "")
            trimCache(keep = g.id)
            return out.absolutePath
        } finally { if (local == null) src.delete() }
    }

    private fun copyCue(cue: Uri, g: Game): String {
        val dir = File(cache, g.id).apply { mkdirs() }
        val text = c.contentResolver.openInputStream(cue)!!.bufferedReader().use { it.readText() }
        val parentDoc = DocumentsContract.getDocumentId(cue).substringBeforeLast('/')
        val tree = DocumentsContract.getTreeDocumentId(cue)
        val treeUri = DocumentsContract.buildTreeDocumentUri(cue.authority, tree)
        val files = Regex("FILE\\s+\"?([^\"\\n]+?)\"?\\s+\\w+\\s*$", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1].trim() }.toList()
        val cueName = DocumentsContract.getDocumentId(cue).substringAfterLast('/')
        File(dir, cueName).writeText(text)
        for ((i, f) in files.withIndex()) {
            val out = File(dir, f)
            if (out.exists() && out.length() > 0) continue
            val doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, "$parentDoc/$f")
            progress?.invoke(i / files.size.toFloat(), f)
            c.contentResolver.openInputStream(doc)!!.use { i2 -> out.outputStream().use { i2.copyTo(it, 1 shl 20) } }
        }
        progress?.invoke(1f, "")
        trimCache(keep = g.id)
        return File(dir, cueName).absolutePath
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
     * Network games are copied to the TV once and kept with the last few played, so the next start is
     * instant. A cue sheet brings its tracks with it.
     */
    private fun fromNetwork(location: String, g: Game): String {
        val a = Smb.parse(location) ?: error("That network location isn't right.")
        val dir = File(cache, g.id).apply { mkdirs() }
        fun fetch(addr: Smb.Address): File {
            val name = addr.path.substringAfterLast('/')
            val out = File(dir, name)
            val size = Smb.size(addr)
            if (out.exists() && (size < 0 || out.length() == size)) return out
            val tmp = File(out.path + ".part")
            try {
                Smb.stream(addr).use { i -> tmp.outputStream().use { copy(i, it, size, name) } }
            } catch (e: Exception) {
                tmp.delete(); error("Couldn't copy the game from the network folder. " + Smb.explain(e))
            }
            tmp.renameTo(out)
            return out
        }
        val main = fetch(a)
        if (main.name.lowercase().endsWith(".cue")) {
            val parent = a.path.substringBeforeLast('/', "")
            Regex("FILE\\s+\"?([^\"\\n]+?)\"?\\s+\\w+\\s*$", RegexOption.MULTILINE).findAll(main.readText()).map { it.groupValues[1].trim() }.forEach { t ->
                fetch(a.copy(path = if (parent.isEmpty()) t else "$parent/$t"))
            }
        }
        progress?.invoke(1f, "")
        trimCache(keep = g.id)
        return main.absolutePath
    }

    /** Unpacked games are kept for the last few played, so the next start is instant. */
    private fun trimCache(keep: String) {
        val dirs = cache.listFiles()?.filter { it.isDirectory && it.name != keep }?.sortedByDescending { it.lastModified() } ?: return
        var total = dirs.sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        for (d in dirs.drop(2).reversed()) { if (total < 2L * 1024 * 1024 * 1024) break; total -= d.walkTopDown().filter { it.isFile }.sumOf { it.length() }; d.deleteRecursively() }
    }
}
