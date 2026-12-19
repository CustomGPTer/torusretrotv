package uk.jj.torusretrotv.emu

import android.content.Context
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Game
import java.io.File

/**
 * Where each profile's saves live: in-game saves (battery memory), the automatic resume point and
 * ten numbered slots, each with a picture of the moment it was made.
 */
object Saves {
    private lateinit var root: File
    fun init(c: Context) { root = File(c.filesDir, "saves").apply { mkdirs() } }

    fun dir(g: Game, profile: String = Store.profile.id): File = File(root, "$profile/${g.system}/${g.id}").apply { mkdirs() }
    fun sram(g: Game): File = File(dir(g), "game.srm")
    fun resume(g: Game): File = File(dir(g), "resume.state")
    fun resumeShot(g: Game): File? = File(dir(g), "resume.png").takeIf { it.exists() && resume(g).exists() }
    fun slot(g: Game, n: Int): File = File(dir(g), "slot$n.state")
    fun slotShot(g: Game, n: Int): File = File(dir(g), "slot$n.png")
    fun hasResume(g: Game): Boolean = resume(g).exists()

    /** All slots in use, newest first. */
    fun slots(g: Game): List<Pair<Int, Long>> = (1..10).mapNotNull { n -> slot(g, n).takeIf { it.exists() }?.let { n to it.lastModified() } }.sortedByDescending { it.second }

    fun clearResume(g: Game) { resume(g).delete(); File(dir(g), "resume.png").delete() }

    fun bytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
