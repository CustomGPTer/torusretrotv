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

    /** Copies a firmware file found while scanning, if it's one we know and don't already have. */
    fun offer(n: Node): Boolean {
        val (_, bios) = wanted[n.name.lowercase()] ?: return false
        val target = File(dir, bios.file)
        if (target.exists() && md5(target) in bios.md5) return false
        if (n.size > 4L * 1024 * 1024) return false
        val bytes = runCatching { n.open().use { it.readBytes() } }.getOrNull() ?: return false
        val sum = md5(bytes)
        if (sum !in bios.md5 && target.exists()) return false // keep a verified copy over an unknown one
        target.writeBytes(bytes)
        changed.value++
        return true
    }

    data class Status(val bios: Bios, val present: Boolean, val verified: Boolean)

    fun status(s: GameSystem): List<Status> = s.bios.map { b ->
        val f = File(dir, b.file)
        Status(b, f.exists(), f.exists() && md5(f) in b.md5)
    }

    fun md5(f: File): String = md5(f.readBytes())
    private fun md5(b: ByteArray): String = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
}
