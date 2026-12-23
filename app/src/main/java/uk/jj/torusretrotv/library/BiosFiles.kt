package uk.jj.torusretrotv.library

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.security.MessageDigest

/**
 * Firmware files. They're found automatically wherever they sit on a source, checked against the
 * known good fingerprints and copied into the app's own system folder, where the engines look.
 */
object BiosFiles {
    private lateinit var dir: File
    val changed = MutableStateFlow(0)

    fun init(c: Context) { dir = File(c.filesDir, "system").apply { mkdirs() } }
    fun systemDir(): File = dir

    private val wanted: Map<String, Pair<GameSystem, Bios>> by lazy {
        Systems.all.flatMap { s -> s.bios.map { b -> b.file.lowercase() to (s to b) } }.toMap()
    }

    fun isBiosName(name: String) = name.lowercase() in wanted

    /**
     * Copies a firmware file found while scanning, if it's one we know. Only a file that matches a known good dump,
     * or at least has the right size, is put where the engine looks; an empty, cut-off or wrong-size file is kept
     * aside (in "unrecognised") and never replaces anything.
     */
    fun offer(n: Node): Boolean {
        val (_, bios) = wanted[n.name.lowercase()] ?: return false
        val target = File(dir, bios.path)
        if (target.exists() && md5(target) in bios.md5) return false
        if (n.size > 8L * 1024 * 1024) return false
        val bytes = runCatching { n.open().use { it.readBytes() } }.getOrNull() ?: return false
        val sum = md5(bytes)
        val known = sum in bios.md5
        val rightSize = bytes.isNotEmpty() && (bios.size <= 0 || bytes.size.toLong() == bios.size)
        if (!known && !rightSize) {
            runCatching { File(dir, "unrecognised").apply { mkdirs() }.resolve(bios.file).writeBytes(bytes) }
            unrecognised.value = unrecognised.value + bios.file
            changed.value++
            return false
        }
        if (!known && target.exists() && target.length() == bios.size) return false // keep the copy already in place
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) { tmp.delete(); return false }
        unrecognised.value = unrecognised.value - bios.file
        changed.value++
        return true
    }

    /** Firmware files that were found but didn't look right (shown in Add games). */
    val unrecognised = MutableStateFlow<Set<String>>(emptySet())

    data class Status(val bios: Bios, val present: Boolean, val verified: Boolean)

    /** Whether a firmware file is there at all. (Quick, unlike [status], which reads and checks every file.) */
    fun present(b: Bios): Boolean = File(dir, b.path).length() > 0

    fun status(s: GameSystem): List<Status> = s.bios.map { b ->
        val f = File(dir, b.path)
        Status(b, f.exists() && f.length() > 0, f.exists() && md5(f) in b.md5)
    }

    fun md5(f: File): String = md5(f.readBytes())
    private fun md5(b: ByteArray): String = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
}
