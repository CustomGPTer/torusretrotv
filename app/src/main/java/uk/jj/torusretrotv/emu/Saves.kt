package uk.jj.torusretrotv.emu

import android.content.Context
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Game
import java.io.File

/**
 * Where each profile's saves live: in-game saves (battery memory, and a cartridge's clock where it has one),
 * the automatic resume point and nine numbered slots, each with a picture of the moment it was made.
 */
object Saves {
    /** The numbered slots every screen offers. (Older versions could make a tenth; it's still shown where it exists.) */
    val SLOTS = 1..9
    private const val LEGACY_SLOT = 10

    private lateinit var root: File
    fun init(c: Context) { root = File(c.filesDir, "saves").apply { mkdirs() } }

    fun dir(g: Game, profile: String = Store.profile.id): File = File(root, "$profile/${g.system}/${g.id}").apply { mkdirs() }
    fun sram(g: Game): File = File(dir(g), "game.srm")
    fun rtc(g: Game): File = File(dir(g), "game.rtc")
    fun resume(g: Game): File = File(dir(g), "resume.state")
    /** A moment kept so the game can carry on after the TV threw its picture away (N64, PSP); used once. */
    fun recover(g: Game): File = File(dir(g), "recover.state")
    /** Marks a resume point that was made before automatic resume was switched off: it's only used if asked for. */
    private fun staleMark(g: Game): File = File(dir(g), "resume.stale")
    fun resumeShot(g: Game): File? = File(dir(g), "resume.png").takeIf { it.exists() && resume(g).exists() }
    fun slot(g: Game, n: Int): File = File(dir(g), "slot$n.state")
    fun slotShot(g: Game, n: Int): File = File(dir(g), "slot$n.png")
    fun hasResume(g: Game): Boolean = resume(g).exists()
    /** A resume point that Play may use by itself (not one left from before resume was switched off). */
    fun freshResume(g: Game): Boolean = hasResume(g) && !staleMark(g).exists()
    fun markResumeStale(g: Game) { if (hasResume(g)) runCatching { staleMark(g).createNewFile() } }
    fun clearStale(g: Game) { staleMark(g).delete() }

    /** The slot numbers to show: the nine, plus an older tenth if one exists. */
    fun slotNumbers(g: Game): List<Int> = SLOTS.toList() + (if (slot(g, LEGACY_SLOT).exists()) listOf(LEGACY_SLOT) else emptyList())

    /** All slots in use, newest first. */
    fun slots(g: Game): List<Pair<Int, Long>> = slotNumbers(g).mapNotNull { n -> slot(g, n).takeIf { it.exists() }?.let { n to it.lastModified() } }.sortedByDescending { it.second }

    fun clearResume(g: Game) { resume(g).delete(); File(dir(g), "resume.png").delete(); staleMark(g).delete() }

    /**
     * Moves a save that couldn't be read out of the way (kept beside it, never deleted), so nothing new is written
     * over it. Returns the kept copy.
     */
    fun quarantine(f: File): File? {
        if (!f.exists()) return null
        val to = File(f.parentFile, f.name + ".unreadable-" + System.currentTimeMillis())
        return if (f.renameTo(to)) to else null
    }

    /**
     * Writes [bytes] to [f] safely: a temporary file first, the previous copy kept as [f].prev, then swapped in.
     * Either the old file or the complete new one is there afterwards, never a part.
     */
    fun writeSafely(f: File, bytes: ByteArray): Boolean = runCatching {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        java.io.FileOutputStream(tmp).use { o -> o.write(bytes); o.fd.sync() }
        if (tmp.length() != bytes.size.toLong()) { tmp.delete(); error("short write") }
        if (f.exists()) {
            val prev = File(f.path + ".prev")
            prev.delete()
            if (!f.renameTo(prev)) { tmp.delete(); error("couldn't keep the previous copy") }
        }
        if (!tmp.renameTo(f)) {
            // Put the previous copy back so the slot isn't left empty.
            File(f.path + ".prev").renameTo(f); tmp.delete(); error("rename failed")
        }
    }.isSuccess

    /** Moves every save of [oldId] to [newId] for every profile (a game whose identity had to change). */
    fun move(oldSystem: String, oldId: String, newSystem: String, newId: String) {
        if (oldSystem == newSystem && oldId == newId) return
        root.listFiles()?.filter { it.isDirectory }?.forEach { prof ->
            val from = File(prof, "$oldSystem/$oldId")
            if (!from.isDirectory) return@forEach
            val to = File(prof, "$newSystem/$newId")
            if (to.exists() && (to.list()?.isNotEmpty() == true)) return@forEach // never mix two games' saves
            to.parentFile?.mkdirs(); to.delete()
            from.renameTo(to)
        }
    }

    /** Deletes every save a profile had (only when a removed profile's saves are deleted for good). */
    fun deleteProfile(profile: String) { if (profile.isNotBlank() && !profile.contains('/')) File(root, profile).deleteRecursively() }

    fun bytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
