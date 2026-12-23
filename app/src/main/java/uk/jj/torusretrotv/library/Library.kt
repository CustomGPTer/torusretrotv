package uk.jj.torusretrotv.library

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import uk.jj.torusretrotv.core.JsonStore
import uk.jj.torusretrotv.core.RegionPref
import uk.jj.torusretrotv.core.Store
import java.io.File

/** Where games come from. */
enum class SourceKind { USB, FOLDER, PHONE, NETWORK }

@Serializable
data class Source(
    val id: String,
    val kind: SourceKind,
    /** A document tree URI (content://) or a folder path (file path). */
    val location: String,
    val label: String,
    val volume: String = "",
    val lastScan: Long = 0,
    val games: Int = 0,
    /** Network folders: the user name, and the password sealed with the TV's key store. */
    val user: String = "",
    val secret: String = "",
)

@Serializable
data class Game(
    val id: String,
    val system: String,
    val title: String,
    val fullName: String,
    val region: String = "",
    val year: String = "",
    val publisher: String = "",
    val developer: String = "",
    val genre: String = "",
    val players: Int = 0,
    val rating: String = "",
    val crc: String = "",
    val serial: String = "",
    /** The file to load: content:// or file path. Zipped games say which entry after a '#'. */
    val location: String,
    /** Every disc, in order, for games that come on more than one. */
    val discs: List<String> = emptyList(),
    val source: String,
    val size: Long = 0,
    val added: Long = System.currentTimeMillis(),
    val known: Boolean = false,
    val fileName: String = "",
) {
    val group: String get() = system + ":" + Titles.group(fullName)
    val gameSystem: GameSystem? get() = Systems.of(system)
}

@Serializable
data class LibraryData(
    val sources: List<Source> = emptyList(),
    val games: List<Game> = emptyList(),
    val systemOverrides: Map<String, String> = emptyMap(),
    /** Every folder ever added and the identity it had: adding it again (or reconnecting it) brings back the same games and saves. */
    val sourceIds: Map<String, String> = emptyMap(),
)

/** One title as shown in the library: the best version for the player's region, with the rest kept as alternatives. */
data class Title(val main: Game, val versions: List<Game>) {
    val id get() = main.id
}

data class ScanState(val running: Boolean = false, val source: String = "", val folder: String = "", val found: Int = 0, val checked: Int = 0, val message: String = "", val skipped: Int = 0)

/** The game library: sources, the games found in them and the views the screens use. */
object Library {
    lateinit var store: JsonStore<LibraryData>; private set
    val data: StateFlow<LibraryData> get() = store.flow
    val scan = MutableStateFlow(ScanState())
    /** Sources that can't be reached right now (stick unplugged), so their games show greyed out. */
    val offline = MutableStateFlow<Set<String>>(emptySet())

    fun init(c: Context) {
        store = JsonStore(File(c.filesDir, "library.json"), LibraryData.serializer()) { LibraryData() }
    }

    fun game(id: String): Game? = data.value.games.firstOrNull { it.id == id }

    fun isOnline(g: Game) = g.source !in offline.value

    /** Groups versions of the same game and picks the best one for [pref]: real copies first, then the region, then the latest revision. */
    fun titles(games: List<Game>, pref: RegionPref): List<Title> {
        if (pref == RegionPref.ALL) return games.map { Title(it, listOf(it)) }.sortedBy { it.main.title.lowercase() }
        return games.groupBy { it.group }.values.map { vs ->
            val sorted = vs.sortedWith(compareBy<Game>({ Titles.qualityRank(it.fullName) }, { Titles.regionRank(it.region, pref) }, { Titles.revisionRank(it.fullName) }, { !it.known }, { it.fullName }))
            Title(sorted.first(), sorted)
        }.sortedBy { it.main.title.lowercase() }
    }

    /** Takes a source out of the library. Its identity is remembered, so adding the same folder again links back to its saves. */
    fun removeSource(id: String) = store.update { d ->
        val s = d.sources.firstOrNull { it.id == id }
        d.copy(sources = d.sources.filter { it.id != id }, games = d.games.filter { it.source != id },
            sourceIds = if (s != null) d.sourceIds + (s.location to s.id) else d.sourceIds)
    }

    fun addSource(s: Source) = store.update { d -> d.copy(sources = d.sources.filter { it.location != s.location } + s, sourceIds = d.sourceIds + (s.location to s.id)) }

    /** The identity a folder had before, if it was ever added. */
    fun knownSourceId(location: String): String? = data.value.sourceIds[location] ?: data.value.sources.firstOrNull { it.location == location }?.id

    /**
     * The player told us which system a game is for. Its identity is worked out the way the next scan will, and its
     * saves, favourites and history move with it, so nothing is lost when the library is next refreshed.
     */
    fun setSystem(gameId: String, system: String): String? {
        var moved: Pair<Game, Game>? = null
        store.update { d ->
            val g = d.games.firstOrNull { it.id == gameId } ?: return@update d
            val sys = Systems.of(system) ?: return@update d
            val db = when { g.crc.isNotEmpty() -> GameDb.byCrc(system, g.crc); else -> null } ?: GameDb.byName(system, g.fileName)
            val newId = Scanner.idFor(g.source, system, g.crc, g.location)
            val fixed = Scanner.describe(g.copy(system = system, id = newId), sys, db)
            moved = g to fixed
            d.copy(games = d.games.map { if (it.id == gameId) fixed else it }, systemOverrides = d.systemOverrides + (g.location to system))
        }
        moved?.let { (old, new) -> if (old.id != new.id || old.system != new.system) migrate(old, new) }
        return moved?.second?.id
    }

    /** A game's identity changed: its saves and every profile's references follow it. */
    fun migrate(old: Game, new: Game) {
        uk.jj.torusretrotv.emu.Saves.move(old.system, old.id, new.system, new.id)
        if (old.id == new.id) return
        Store.profiles.update { ps -> ps.copy(list = ps.list.map { p -> p.reId(old.id, new.id) }, removed = ps.removed.map { p -> p.reId(old.id, new.id) }) }
    }

    private fun uk.jj.torusretrotv.core.Profile.reId(o: String, n: String) = copy(
        favourites = favourites.map { if (it == o) n else it }, recent = recent.map { if (it == o) n else it },
        playSeconds = playSeconds.mapKeys { if (it.key == o) n else it.key }, lastPlayed = lastPlayed.mapKeys { if (it.key == o) n else it.key },
        approved = approved.map { if (it == o) n else it },
        collections = collections.map { c -> c.copy(games = c.games.map { if (it == o) n else it }) },
    )

    /**
     * A scan's result goes into the library. A complete scan replaces the source's games; a partial one (a folder
     * couldn't be read, the drive went away) only adds and updates, so games already known are never hidden by it.
     * First-seen dates are kept, so Recently added still means recently added. Nothing is written for a source
     * that was removed meanwhile.
     */
    fun replaceGames(sourceId: String, games: List<Game>, at: Long, complete: Boolean = true) = store.update { d ->
        if (d.sources.none { it.id == sourceId }) return@update d
        val before = d.games.filter { it.source == sourceId }.associateBy { it.id }
        val kept = games.map { g -> before[g.id]?.let { g.copy(added = it.added) } ?: g }
        val merged = if (complete) kept else { val ids = kept.map { it.id }.toSet(); before.values.filter { it.id !in ids } + kept }
        d.copy(
            games = d.games.filter { it.source != sourceId } + merged,
            sources = d.sources.map { if (it.id == sourceId) it.copy(lastScan = at, games = merged.size) else it },
        )
    }

    private val unrated = setOf("", "NOT RATED", "RP", "PENDING", "UNRATED")
    private val ratingOrder = listOf(setOf("EC", "E", "KA", "K-A", "EVERYONE", "3", "PEGI 3", "6", "7", "PEGI 7"), setOf("E10+", "E10", "EVERYONE 10+"), setOf("T", "TEEN", "12", "PEGI 12", "13", "16", "PEGI 16"))

    /**
     * Whether a profile may see and start a game. Grown-up profiles see everything. Kids profiles see games rated up
     * to the profile's level, plus any an adult has allowed by hand; games with no known rating only if the adult
     * said so (the built-in catalogue has no rating for most games, so that's the adult's call, not a guess).
     */
    fun allowed(g: Game, p: uk.jj.torusretrotv.core.Profile = Store.profile): Boolean {
        if (!p.kids) return true
        if (g.id in p.approved) return true
        val r = g.rating.trim().uppercase()
        if (r in unrated || ratingOrder.none { r in it }) return p.kidsUnrated && r !in setOf("M", "AO", "MATURE", "ADULTS ONLY", "18", "PEGI 18")
        val level = when (p.kidsLevel) { "T" -> 2; "E" -> 0; else -> 1 }
        return ratingOrder.take(level + 1).any { r in it }
    }

    /** Games the current profile may see. */
    fun visible(games: List<Game>): List<Game> {
        val p = Store.profile
        if (!p.kids) return games
        return games.filter { allowed(it, p) }
    }

    /** A game by id, only if the current profile may see it (shortcuts, history and phones go through this). */
    fun visibleGame(id: String): Game? = game(id)?.takeIf { allowed(it) }
}
