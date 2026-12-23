package uk.jj.torusretrotv.library

import uk.jj.torusretrotv.BuildConfig
import java.io.File

/**
 * What the last scan found out about each file of a source, so a file that hasn't changed isn't read again: reading
 * every cartridge game in full each time the app starts would mean gigabytes from a USB stick or the network.
 * An entry counts only while the file's size and date, the app's version and the player's own choice of system are
 * all the same. Kept in the cache folder: losing it only means the next scan reads everything once.
 */
class ScanCache private constructor(private val file: File?, private val old: Map<String, Entry>) {
    /** One file: its system (empty when it couldn't be told, "-" when it isn't a game), fingerprint, and the file inside an archive. */
    data class Entry(val stamp: String, val system: String, val crc: String, val serial: String, val inner: String, val size: Long, val location: String)

    private val now = LinkedHashMap<String, Entry>()
    /** How many files were taken from the last scan, and how many had to be read. (For tests.) */
    var kept = 0; private set
    var read = 0; private set

    /** The entry for [n] if nothing about it has changed. [forced] is the system the player chose for it, if any. */
    fun get(n: Node, forced: String): Entry? {
        val e = old[n.location]?.takeIf { n.modified > 0 && it.stamp == stamp(n, forced) } ?: run { read++; return null }
        kept++; now[n.location] = e
        return e
    }

    fun put(n: Node, forced: String, e: Entry): Entry {
        val s = e.copy(stamp = stamp(n, forced))
        if (n.modified > 0) now[n.location] = s
        return s
    }

    /** Written after the scan. After a partial one, the files it couldn't reach keep their old entries. */
    fun save(complete: Boolean) {
        val f = file ?: return
        val all = if (complete) now else LinkedHashMap(old).apply { putAll(now) }
        if (all == old) return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            tmp.bufferedWriter().use { w ->
                for ((loc, e) in all) {
                    val row = listOf(loc, e.stamp, e.system, e.crc, e.serial, e.inner, e.size.toString(), e.location)
                    if (row.any { '\t' in it || '\n' in it || '\r' in it }) continue
                    w.write(row.joinToString("\t")); w.write("\n")
                }
            }
            if (!tmp.renameTo(f)) tmp.delete()
        }
    }

    companion object {
        private fun stamp(n: Node, forced: String) = "${BuildConfig.VERSION_CODE}:${n.modified}:${n.size}:$forced"

        fun open(dir: File, source: String): ScanCache {
            val f = File(dir, "scan/$source.tsv")
            val m = HashMap<String, Entry>()
            runCatching {
                if (f.exists()) f.forEachLine { l ->
                    val c = l.split('\t')
                    if (c.size == 8) m[c[0]] = Entry(c[1], c[2], c[3], c[4], c[5], c[6].toLongOrNull() ?: 0, c[7])
                }
            }
            return ScanCache(f, m)
        }
    }
}
