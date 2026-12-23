package uk.jj.torusretrotv.emu

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * What was played, for how long and by whom. The game (in its own process) adds a line each time it's paused or left;
 * the library takes them all when it's next in front. A game that Android closes in the background has already written
 * its line, so its time and its place in Continue playing are never lost, whichever way it ended.
 */
object PlayLog {
    data class Play(val profile: String, val game: String, val seconds: Long, val at: Long)

    private fun file(c: Context) = File(c.filesDir, "played.log")

    /** One at a time, across both processes. */
    private fun <T> locked(c: Context, f: () -> T): T = RandomAccessFile(File(c.filesDir, "played.lock"), "rw").use { it.channel.lock().use { f() } }

    fun add(c: Context, p: Play) {
        runCatching { locked(c) { FileOutputStream(file(c), true).use { it.write("${p.profile}\t${p.game}\t${p.seconds}\t${p.at}\n".toByteArray()) } } }
    }

    /** Everything since the last time, oldest first, and forgets it. */
    fun take(c: Context): List<Play> = runCatching {
        if (!file(c).exists()) return emptyList()
        locked(c) { val lines = file(c).readLines(); file(c).delete(); lines }.mapNotNull { l ->
            val f = l.split('\t'); if (f.size != 4) null else Play(f[0], f[1], f[2].toLongOrNull() ?: 0, f[3].toLongOrNull() ?: 0)
        }
    }.getOrDefault(emptyList())
}
