package uk.jj.torusretrotv.library

import android.content.Context
import java.util.zip.GZIPInputStream

/** What the built-in catalogue knows about one game file. */
data class DbEntry(
    val crc: String,
    val serial: String,
    val fullName: String,
    val year: String,
    val publisher: String,
    val developer: String,
    val genre: String,
    val players: Int,
    val rating: String,
)

/**
 * The offline game catalogue (from libretro-database, CC BY-SA 4.0), shipped in the app so naming
 * games needs no internet. Each system's list is read the first time it's needed.
 */
object GameDb {
    private class Table(val byCrc: Map<String, DbEntry>, val bySerial: Map<String, DbEntry>, val byName: Map<String, List<DbEntry>>)
    private val tables = HashMap<String, Table>()
    private lateinit var app: Context

    fun init(c: Context) { app = c.applicationContext }

    @Synchronized private fun table(system: String): Table = tables.getOrPut(system) {
        val crc = HashMap<String, DbEntry>(); val ser = HashMap<String, DbEntry>(); val name = HashMap<String, MutableList<DbEntry>>()
        runCatching {
            GZIPInputStream(app.assets.open("gamedb/$system.db")).bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val f = line.split('\t')
                    if (f.size < 9) return@forEach
                    val e = DbEntry(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7].toIntOrNull() ?: 0, f[8])
                    if (e.crc.isNotEmpty()) crc.putIfAbsent(e.crc, e)
                    if (e.serial.isNotEmpty()) ser.putIfAbsent(normSerial(e.serial), e)
                    name.getOrPut(Titles.key(e.fullName)) { ArrayList(2) }.add(e)
                }
            }
        }
        Table(crc, ser, name)
    }

    fun byCrc(system: String, crc: String): DbEntry? = table(system).byCrc[crc.uppercase()]
    fun bySerial(system: String, serial: String): DbEntry? = table(system).bySerial[normSerial(serial)]
    /**
     * By name, when there's no CRC or serial to go on. Several catalogue entries can share a name (regions, editions,
     * revisions), so the one whose full name matches best is chosen: the exact name, else the same region and tags as
     * the file. Null if nothing fits well enough to say.
     */
    fun byName(system: String, fileName: String): DbEntry? {
        val list = table(system).byName[Titles.key(fileName)] ?: return null
        if (list.size == 1) return list.first()
        val stem = Titles.stripExt(fileName.substringAfterLast('/'))
        list.firstOrNull { it.fullName.equals(stem, true) }?.let { return it }
        val region = Titles.region(stem)
        val tags = Titles.tags(stem)
        val scored = list.map { e ->
            var sc = 0
            val er = Titles.region(e.fullName)
            if (region.isNotEmpty() && er == region) sc += 10 else if (region.isNotEmpty() && er.isNotEmpty() && er != region) sc -= 10
            val et = Titles.tags(e.fullName)
            sc += (tags intersect et).size * 2 - (et - tags).size
            e to sc
        }.sortedByDescending { it.second }
        val best = scored.first()
        // No region in the file name and nothing else to tell them apart: don't pretend to know which edition it is.
        if (region.isEmpty() && scored.size > 1 && scored[1].second == best.second && Titles.region(best.first.fullName) != Titles.region(scored[1].first.fullName)) return null
        return best.first
    }

    /** Which systems list this CRC (used when the file type alone can't tell). */
    fun systemsWithCrc(crc: String, among: List<String>): List<String> = among.filter { byCrc(it, crc) != null }

    fun normSerial(s: String) = s.uppercase().replace('_', '-').replace(".", "").replace(" ", "").let {
        // SLUS00594 -> SLUS-00594
        Regex("^([A-Z]{4})-?(\\d{3,5})$").find(it)?.let { m -> "${m.groupValues[1]}-${m.groupValues[2]}" } ?: it
    }
}

/** Turns catalogue and file names into tidy titles, and finds a game's region and version. */
object Titles {
    private val tags = Regex("\\s*[(\\[][^)\\]]*[)\\]]")

    /** "Sonic The Hedgehog 2 (World) (Rev A)" -> "Sonic The Hedgehog 2". Also tidies "Legend of Zelda, The". */
    private val ext = Regex("\\.[A-Za-z0-9]{1,4}$")
    /** Drops a file extension (".sfc"), but not a dot inside the name such as "(v1.05)". */
    fun stripExt(name: String): String = ext.replace(name, "")

    fun clean(name: String): String {
        var t = stripExt(name)
        t = tags.replace(t, "").replace('_', ' ').trim()
        Regex("^(.*), (The|A|An)( - .*)?$").find(t)?.let { m -> t = "${m.groupValues[2]} ${m.groupValues[1]}${m.groupValues[3]}" }
        return t.replace(Regex("\\s+"), " ").trim().ifBlank { name }
    }

    /** A loose key for matching names: lower case, letters and digits only. */
    fun key(name: String): String = tags.replace(stripExt(name), "").lowercase().filter { it.isLetterOrDigit() }

    /** The bracketed tags in a name, lower case: "(USA)", "(Rev 1)", "[!]" become usa, rev 1, !. */
    fun tags(name: String): Set<String> = Regex("[(\\[]([^)\\]]*)[)\\]]").findAll(name).flatMap { it.groupValues[1].split(',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    /** The group a version belongs to, so one game shows once however many regions are on the stick. */
    fun group(name: String): String = key(clean(name))

    fun region(name: String): String {
        val n = name.lowercase()
        return when {
            "(europe" in n || "(uk" in n || ", europe" in n || "(e)" in n || "(pal" in n -> "Europe"
            "(usa" in n || "(u)" in n || ", usa" in n -> "USA"
            "(japan" in n || "(j)" in n -> "Japan"
            "(world" in n || "(w)" in n -> "World"
            "(germany" in n -> "Germany"
            "(france" in n -> "France"
            "(spain" in n -> "Spain"
            "(italy" in n -> "Italy"
            "(australia" in n -> "Australia"
            "(korea" in n -> "Korea"
            else -> ""
        }
    }

    /** Lower is better: how well a version matches the region the player prefers. */
    fun regionRank(region: String, pref: uk.jj.torusretrotv.core.RegionPref): Int {
        val order = when (pref) {
            uk.jj.torusretrotv.core.RegionPref.EUROPE -> listOf("Europe", "World", "Australia", "USA", "Japan")
            uk.jj.torusretrotv.core.RegionPref.USA -> listOf("USA", "World", "Europe", "Australia", "Japan")
            uk.jj.torusretrotv.core.RegionPref.JAPAN -> listOf("Japan", "World", "USA", "Europe")
            uk.jj.torusretrotv.core.RegionPref.ALL -> listOf("World", "Europe", "USA", "Japan")
        }
        val i = order.indexOf(region)
        return if (i < 0) order.size else i
    }

    /** Bad dumps, betas, hacks and demos sort after the real thing (lower is better). Revisions aren't counted here. */
    fun qualityRank(name: String): Int {
        val n = name.lowercase()
        var r = 0
        if ("(beta" in n || "(proto" in n || "(demo" in n || "(sample" in n) r += 4
        if ("[b" in n || "(hack" in n || "[h" in n) r += 6
        return r
    }

    /** Among equally good copies from the preferred region, the latest revision first (lower is better). */
    fun revisionRank(name: String): Int {
        val m = Regex("\\(rev\\s*([0-9a-z]+)\\)", RegexOption.IGNORE_CASE).find(name) ?: return 0
        val v = m.groupValues[1]
        return -(v.toIntOrNull() ?: (v.lowercase().first() - 'a' + 1)) - 1
    }
}
