package uk.jj.torusretrotv.emu

import uk.jj.torusretrotv.library.Game
import java.io.File

/**
 * In-game saves that versions 1.0.5 and 1.0.6 set aside by mistake. Those versions took a Mega Drive or Game Boy
 * Advance save for a cut-short file, because it's smaller than the engine's memory before the game runs, renamed it
 * to game.srm.unreadable-<time> and started the game without it.
 *
 * The save is put back by itself when nothing newer was made since. When there is a newer one as well, only the player
 * can say which has the progress they want, so they're asked once. The saves not picked are kept beside the game and
 * can be swapped in later from the game's page.
 */
object EarlierSaves {
    private const val ASIDE = "game.srm.unreadable-"
    private const val KEPT = "game.srm.earlier-"
    private val systems = setOf("md", "gba")

    /** One in-game save: when it was made, and whether it's the one the game uses now. */
    data class Save(val file: File, val at: Long, val current: Boolean)

    sealed class Found {
        data object Nothing : Found()
        /** The save set aside is back in place. */
        data object PutBack : Found()
        /** More than one save with progress in it: newest first. */
        data class Ask(val saves: List<Save>) : Found()
    }

    /**
     * Looks for saves set aside for [g] and puts one back if that's certainly right. [resuming] is whether the game is
     * about to carry on from its resume point, which brings its own copy of the in-game save. Reads small files, so
     * not for the main thread.
     */
    @Synchronized fun check(g: Game, resuming: Boolean = false): Found {
        if (g.system !in systems) return Found.Nothing
        val aside = files(g, ASIDE)
        if (aside.isEmpty()) return Found.Nothing
        val now = Saves.sram(g)
        val current = content(now)
        val seen = ArrayList<ByteArray>()
        if (current != null && current.isNotEmpty()) seen += current
        val good = ArrayList<File>()
        for (f in aside) {
            val c = content(f) ?: continue // can't be read right now: left exactly where it is
            // Empty memory, or the same as a newer one: nothing in it that isn't kept already.
            if (c.isEmpty() || seen.any { it.contentEquals(c) }) { f.delete(); continue }
            seen += c; good += f
        }
        if (good.isEmpty()) return Found.Nothing
        if (current == null && now.exists()) return Found.Nothing // the one in use can't be read right now: change nothing
        val inUse = current != null && current.isNotEmpty()
        if (!inUse && good.size == 1) {
            // A resume point made after the save was lost doesn't have it, and would write over it: the player picks.
            if (resuming && !holds(Saves.resume(g), seen.last())) return Found.Ask(listOf(Save(now, Saves.resume(g).lastModified(), true), Save(good[0], good[0].lastModified(), false)))
            now.delete()
            return if (good[0].renameTo(now)) Found.PutBack else Found.Nothing
        }
        return Found.Ask((if (inUse) listOf(Save(now, now.lastModified(), true)) else emptyList()) + good.map { Save(it, it.lastModified(), false) })
    }

    /** Every in-game save there is for [g], the one in use first. For the game's page. */
    fun all(g: Game): List<Save> {
        val now = Saves.sram(g).takeIf { !content(it).let { c -> c == null || c.isEmpty() } }
        return listOfNotNull(now?.let { Save(it, it.lastModified(), true) }) + (files(g, ASIDE) + files(g, KEPT)).sortedByDescending { it.lastModified() }.map { Save(it, it.lastModified(), false) }
    }

    /** Whether the game's page should offer the earlier saves. */
    fun any(g: Game): Boolean = g.system in systems && (files(g, KEPT).isNotEmpty() || files(g, ASIDE).isNotEmpty())

    /**
     * The player picked [s]. The one in use is kept as an earlier save, and the resume point is no longer used by
     * itself, because it holds the other save's memory and would put it straight back. False if nothing could be changed.
     */
    @Synchronized fun use(g: Game, s: Save): Boolean {
        val now = Saves.sram(g)
        if (!s.current) {
            if (!s.file.isFile) return false
            var held: File? = null
            if (now.exists()) { held = free(g, now.lastModified()); if (!now.renameTo(held)) return false }
            if (!s.file.renameTo(now)) { held?.renameTo(now); return false }
            Saves.markResumeStale(g)
        }
        // Asked and answered: the rest are kept under a name that isn't asked about again.
        files(g, ASIDE).forEach { it.renameTo(free(g, it.lastModified())) }
        return true
    }

    /** Whether the saved moment [state] has [save] inside it, byte for byte (both engines store the memory as it is). */
    private fun holds(state: File, save: ByteArray): Boolean {
        val b = runCatching { state.readBytes() }.getOrNull() ?: return false
        var i = 0
        while (i + save.size <= b.size) { var n = 0; while (n < save.size && b[i + n] == save[n]) n++; if (n == save.size) return true; i++ }
        return false
    }

    private fun files(g: Game, prefix: String): List<File> =
        Saves.dir(g).listFiles()?.filter { it.isFile && it.name.startsWith(prefix) }?.sortedByDescending { it.lastModified() } ?: emptyList()

    private fun free(g: Game, at: Long): File { var t = at; while (true) { val f = File(Saves.dir(g), KEPT + t); if (!f.exists()) return f; t++ } }

    /**
     * What a save holds, without the unused 0xFF at its end (engines trim that differently). Empty when the memory was
     * never written to, null when the file isn't there or can't be read.
     */
    private fun content(f: File): ByteArray? {
        val b = runCatching { f.takeIf { it.isFile && it.length() <= 1 shl 20 }?.readBytes() }.getOrNull() ?: return null
        var n = b.size
        while (n > 0 && b[n - 1] == 0xFF.toByte()) n--
        if ((0 until n).all { b[it] == 0.toByte() }) return ByteArray(0)
        return b.copyOf(n)
    }
}
