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
data class LibraryData(val sources: List<Source> = emptyList(), val games: List<Game> = emptyList(), val systemOverrides: Map<String, String> = emptyMap())

/** One title as shown in the library: the best version for the player's region, with the rest kept as alternatives. */
data class Title(val main: Game, val versions: List<Game>) {
    val id get() = main.id
}

data class ScanState(val running: Boolean = false, val source: String = "", val folder: String = "", val found: Int = 0, val checked: Int = 0, val message: String = "")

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

    /** Groups versions of the same game and picks the best one for [pref]. */
    fun titles(games: List<Game>, pref: RegionPref): List<Title> {
        if (pref == RegionPref.ALL) return games.map { Title(it, listOf(it)) }.sortedBy { it.main.title.lowercase() }
        return games.groupBy { it.group }.values.map { vs ->
            val sorted = vs.sortedWith(compareBy<Game>({ Titles.qualityRank(it.fullName) }, { Titles.regionRank(it.region, pref) }, { !it.known }, { it.fullName }))
            Title(sorted.first(), sorted)
        }.sortedBy { it.main.title.lowercase() }
    }

    fun removeSource(id: String) = store.update { d -> d.copy(sources = d.sources.filter { it.id != id }, games = d.games.filter { it.source != id }) }

    fun addSource(s: Source) = store.update { d -> d.copy(sources = d.sources.filter { it.location != s.location } + s) }

    /** The player told us which system an unsorted game is for. */
    fun setSystem(gameId: String, system: String) = store.update { d ->
        val g = d.games.firstOrNull { it.id == gameId } ?: return@update d
        val sys = Systems.of(system) ?: return@update d
        val db = when { g.crc.isNotEmpty() -> GameDb.byCrc(system, g.crc); else -> null } ?: GameDb.byName(system, g.fileName)
        val fixed = Scanner.describe(g.copy(system = system), sys, db)
        d.copy(games = d.games.map { if (it.id == gameId) fixed else it }, systemOverrides = d.systemOverrides + (g.location to system))
    }

    fun replaceGames(sourceId: String, games: List<Game>, at: Long) = store.update { d ->
        d.copy(
            games = d.games.filter { it.source != sourceId } + games,
            sources = d.sources.map { if (it.id == sourceId) it.copy(lastScan = at, games = games.size) else it },
        )
    }

    /** Games the current profile may see (Kids hides games rated for older players). */
    fun visible(games: List<Game>): List<Game> {
        if (!Store.profile.kids) return games
        return games.filter { it.rating.uppercase() !in setOf("M", "AO", "MATURE", "ADULTS ONLY", "18", "PEGI 18") }
    }
}
