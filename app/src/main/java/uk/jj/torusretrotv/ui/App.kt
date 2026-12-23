package uk.jj.torusretrotv.ui

import androidx.compose.foundation.focusGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.RetroTheme

/** Where the app is: the opening, choosing a profile, or the main screens. */
enum class Stage { OPENING, WHO, MAIN }

@Composable
fun RetroRoot() {
    val settings by Store.settings.flow.collectAsState()
    val ctx = LocalContext.current
    var stage by rememberSaveable { mutableStateOf(if (settings.introOnStart) Stage.OPENING else Stage.WHO) }
    RetroTheme(settings.theme, settings.lightMotion) {
        val pal = LocalPalette.current
        Box(Modifier.fillMaxSize().background(pal.bg)) {
            AnimatedContent(stage, transitionSpec = { (fadeIn(tween(700)) + scaleIn(tween(900), initialScale = 1.04f)) togetherWith fadeOut(tween(500)) }, label = "stage") { st ->
                when (st) {
                    Stage.OPENING -> {
                        val skip = remember { FocusRequester() }
                        LaunchedEffect(Unit) {
                            if (settings.introSound) Sting.play(ctx)
                            delay(50); runCatching { skip.requestFocus() }
                        }
                        Box(Modifier.fillMaxSize().focusRequester(skip).onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyUp) stage = afterOpening(); true }.focusable()) {
                            OpeningScreen(settings.lightMotion) { stage = afterOpening() }
                        }
                    }
                    Stage.WHO -> {
                        LaunchedEffect(Unit) { if (afterOpening() == Stage.MAIN) stage = Stage.MAIN }
                        if (afterOpening() == Stage.WHO) ProfilesScreen(remember { FocusRequester() }, startup = true) { stage = Stage.MAIN }
                    }
                    Stage.MAIN -> Main()
                }
            }
            if (stage == Stage.MAIN) AttractWatcher()
            ToastHost()
            ConfirmHost()
            PickSaveHost()
            PinHost()
            UpdatePopupHost(stage == Stage.MAIN)
        }
    }
}

private fun afterOpening(): Stage = if (Store.settings.value.askProfile && Store.profiles.value.list.size > 1) Stage.WHO else Stage.MAIN

@Composable
private fun Main() {
    val pal = LocalPalette.current
    val entry = remember { FocusRequester() }
    val route = Nav.current
    val playing = route is Route.Play
    BackHandler(enabled = Confirm.ask != null || PickSave.ask != null || Nav.stack.isNotEmpty() || Nav.tab != Tab.HOME) {
        if (Confirm.ask != null) Confirm.ask = null else if (PickSave.ask != null) PickSave.ask = null else Nav.back()
    }
    // A Kids profile never sees Settings or Add games, however it got there (a stale page, a phone, Back).
    val profilesNow by Store.profiles.flow.collectAsState()
    val settingsNow by Store.settings.flow.collectAsState()
    val kids = remember(profilesNow, settingsNow.profile) { Store.profile.kids }
    LaunchedEffect(kids, route) { if (kids && Nav.restricted(route)) Nav.switch(Tab.HOME) }
    LaunchedEffect(route) { delay(120); runCatching { entry.requestFocus() } }
    // A question over the screen has gone: the remote goes back to where it was, else to the page's main button, not the corner of the rail.
    val asking = PickSave.ask != null || Confirm.ask != null || Parent.asking != null
    var asked by remember { mutableStateOf(false) }
    val page = remember { FocusRequester() }
    LaunchedEffect(asking) {
        if (asking) { asked = true; runCatching { page.saveFocusedChild() } }
        else if (asked) { asked = false; delay(60); if (!runCatching { page.restoreFocusedChild() }.getOrDefault(false)) runCatching { entry.requestFocus() } }
    }
    // After an update, said once.
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { uk.jj.torusretrotv.core.SelfUpdate.justUpdatedFrom(ctx)?.let { delay(1500); Toast.show("Updated to Torus Retro TV ${uk.jj.torusretrotv.BuildConfig.VERSION_NAME}") } }
    Box(Modifier.fillMaxSize().background(pal.bg).focusRequester(page).focusGroup()) {
        AnimatedContent(route, transitionSpec = { fadeIn(tween(320)) togetherWith fadeOut(tween(200)) }, label = "route") { r ->
            Box(Modifier.fillMaxSize()) {
                when (r) {
                    Route.Home -> HomeScreen(entry)
                    Route.Search -> SearchScreen(entry)
                    Route.Systems -> SystemsScreen(entry)
                    Route.Collections -> CollectionsScreen(entry)
                    Route.AddGames -> if (!kids) AddGamesScreen(entry)
                    Route.Settings -> if (!kids) SettingsScreen(entry)
                    Route.Profiles -> ProfilesScreen(entry)
                    Route.Unsorted -> UnsortedScreen(entry)
                    Route.Licences -> LicencesScreen(entry)
                    Route.Phone -> PhoneScreen(entry)
                    Route.Controllers -> ControllersScreen(entry)
                    Route.AddNetwork -> if (!kids) AddNetworkScreen(entry)
                    is Route.EditNetwork -> if (!kids) AddNetworkScreen(entry, r.id)
                    is Route.EditProfile -> EditProfileScreen(r.id, entry)
                    is Route.System -> SystemScreen(r.id, entry)
                    is Route.Game -> GameScreen(r.id, entry)
                    is Route.Collection -> CollectionScreen(r.key, r.title, entry)
                    is Route.Play -> {}
                }
            }
        }
        if (!playing && route !is Route.Profiles && route !is Route.EditProfile && !(kids && Nav.restricted(route))) Rail(entry)
    }
}
