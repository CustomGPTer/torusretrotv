package uk.jj.torusretrotv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import uk.jj.torusretrotv.core.Sound

/** Places in the app. */
sealed class Route {
    data object Home : Route()
    data object Search : Route()
    data object Systems : Route()
    data object Collections : Route()
    data object AddGames : Route()
    data object Settings : Route()
    data object Profiles : Route()
    data object Unsorted : Route()
    data object Licences : Route()
    data object Phone : Route()
    data object Controllers : Route()
    data object AddNetwork : Route()
    data class EditNetwork(val id: String) : Route()
    data class EditProfile(val id: String) : Route()
    data class System(val id: String) : Route()
    data class Game(val id: String) : Route()
    data class Collection(val key: String, val title: String) : Route()
    data class Play(val id: String, val slot: Int = 0, val fresh: Boolean = false) : Route()
}

/** The left rail's top-level destinations. */
enum class Tab(val route: Route, val label: String) {
    SEARCH(Route.Search, "Search"), HOME(Route.Home, "Home"), SYSTEMS(Route.Systems, "Systems"),
    COLLECTIONS(Route.Collections, "Collections"), ADD(Route.AddGames, "Add games"), SETTINGS(Route.Settings, "Settings"),
}

object Nav {
    var tab by mutableStateOf(Tab.HOME)
    /** Pages opened on top of the current tab. */
    val stack = mutableStateListOf<Route>()
    val current: Route get() = stack.lastOrNull() ?: tab.route

    /** Places a Kids profile can't go: settings, adding games and folders, phone setup, controller settings. */
    fun restricted(r: Route) = r is Route.Settings || r is Route.AddGames || r is Route.AddNetwork || r is Route.EditNetwork || r is Route.Phone || r is Route.Controllers || r is Route.Licences || r is Route.Unsorted
    fun go(r: Route) { if (uk.jj.torusretrotv.core.Store.profile.kids && restricted(r)) return; stack.add(r) }
    fun switch(t: Tab) { stack.clear(); tab = if (uk.jj.torusretrotv.core.Store.profile.kids && restricted(t.route)) Tab.HOME else t }
    fun back(): Boolean {
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); Sound.play(Sound.Fx.BACK); return true }
        if (tab != Tab.HOME) { tab = Tab.HOME; Sound.play(Sound.Fx.BACK); return true }
        return false
    }
    fun replace(r: Route) { if (stack.isNotEmpty()) stack[stack.lastIndex] = r else stack.add(r) }
}
