package uk.jj.torusretrotv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import uk.jj.torusretrotv.core.JsonStore
import uk.jj.torusretrotv.core.Profile
import uk.jj.torusretrotv.core.RegionPref
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Title
import uk.jj.torusretrotv.library.Titles

/**
 * The library as one profile sees it: one entry per title, in A to Z order. Worked out once, away from the screen's
 * thread, whenever the games, the region or what the profile may see change, and shared by every page. (Grouping and
 * sorting thousands of games takes long enough on a TV to make the remote stutter.)
 */
class Shown(val profile: String, val titles: List<Title>) {
    val games: List<Game> = titles.map { it.main }
    val byId: Map<String, Game> = games.associateBy { it.id }
    val bySystem: Map<String, List<Game>> = games.groupBy { it.system }
    private val versions: Map<String, Title> = HashMap<String, Title>().apply { titles.forEach { t -> t.versions.forEach { put(it.id, t) } } }
    /** What Search looks in, made ready once: a title's own words, then its publisher, genre and system. */
    private val keys: List<Triple<Game, String, String>> = games.map { Triple(it, Titles.key(it.title), Titles.key(it.publisher + it.genre + (it.gameSystem?.name ?: ""))) }

    /** Every version of the title [id] belongs to, the preferred one first. */
    fun versions(id: String): List<Game> = versions[id]?.versions ?: emptyList()

    /** The best 60 matches: titles that start with [q], then those with it anywhere, then by publisher, genre or system. */
    fun search(q: String): List<Game> {
        val k = Titles.key(q)
        if (k.isBlank()) return emptyList()
        return keys.mapNotNull { (g, title, rest) -> (if (title.startsWith(k)) 0 else if (title.contains(k)) 1 else if (rest.contains(k)) 2 else null)?.let { it to g } }
            .sortedWith(compareBy({ it.first }, { it.second.title })).map { it.second }.take(60)
    }

    companion object {
        /** What decides the list besides the games: whose it is, and what that profile may see. */
        private data class View(val region: RegionPref, val profile: Profile)

        fun of(games: List<Game>, region: RegionPref, p: Profile) = Shown(p.id, Library.titles(games.filter { Library.allowed(it, p) }.distinctBy { it.id }, region))

        /** Follows the library file it was made from. (There's only ever one in the app; each test opens its own.) */
        private var made: Pair<StateFlow<*>, StateFlow<Shown?>>? = null
        val now: StateFlow<Shown?> @Synchronized get() = made?.takeIf { it.first === Library.data }?.second ?: follow().also { made = Library.data to it }

        @OptIn(ExperimentalCoroutinesApi::class)
        private fun follow(): StateFlow<Shown?> {
            val view = combine(Store.settings.flow, Store.profiles.flow) { s, _ ->
                // Favourites and history change all the time and make no difference here.
                val p = Store.profile
                View(s.region, Profile(p.id, "", kids = p.kids, kidsUnrated = p.kidsUnrated, kidsLevel = p.kidsLevel, approved = if (p.kids) p.approved else emptyList()))
            }.distinctUntilChanged()
            return combine(Library.data.map { it.games }.distinctUntilChanged { a, b -> a === b }, view) { g, v -> g to v }
                .mapLatest { (g, v) -> of(g, v.region, v.profile) }.flowOn(Dispatchers.Default)
                .stateIn(JsonStore.scope, SharingStarted.Eagerly, null)
        }
    }
}

/** The library for the profile in use, or null for the moment before it's ready (another profile's is never shown). */
@Composable
fun shown(): Shown? {
    val s by Shown.now.collectAsState()
    val settings by Store.settings.flow.collectAsState()
    return s?.takeIf { it.profile == settings.profile || it.profile == Store.profile.id }
}

/**
 * Something worked out off the screen's thread: null until the first answer, then always the latest one, kept until a
 * newer one is ready so the page never blinks.
 */
@Composable
fun <T : Any> worked(vararg keys: Any?, on: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default, f: () -> T): T? {
    var v by remember { mutableStateOf<T?>(null) }
    LaunchedEffect(*keys) { v = withContext(on) { f() } }
    return v
}
