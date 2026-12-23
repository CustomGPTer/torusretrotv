package uk.jj.torusretrotv.ui

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusretrotv.core.SelfUpdate
import uk.jj.torusretrotv.core.Store
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** "Check for updates": allow once, download, check, install. */
object UpdateFlow {
    @Volatile var waitingForPermission = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (!SelfUpdate.allowed(app)) { askPermission(ctx); return }
        scope.launch {
            if (SelfUpdate.state.value.phase != SelfUpdate.Phase.READY) {
                withContext(Dispatchers.Main) { Toast.show("Checking torusapps.com for a newer version…") }
                SelfUpdate.check(app, fetch = true)
            }
            val st = SelfUpdate.state.value
            withContext(Dispatchers.Main) {
                when (st.phase) {
                    SelfUpdate.Phase.READY -> {
                        Store.flushAll()
                        Toast.show("Installing Torus Retro TV ${st.version}. It closes for a moment; open it again from the home screen.")
                        // Checking the download again and handing it to Android is file work: done off the screen's thread.
                        scope.launch {
                            val ok = SelfUpdate.install(app, quiet = false)
                            if (!ok) withContext(Dispatchers.Main) { SelfUpdate.state.value.message?.let { Toast.show(it) } }
                        }
                    }
                    SelfUpdate.Phase.UP_TO_DATE -> Toast.show("Torus Retro TV is up to date")
                    SelfUpdate.Phase.FAILED -> Toast.show(st.message ?: "The update didn't download. Try again later.")
                    else -> {}
                }
            }
        }
    }

    fun askPermission(ctx: Context) {
        Confirm.show(Confirm.Ask("Let Torus Retro TV update itself",
            "The TV needs your OK once. In its settings, find \u201cInstall unknown apps\u201d (on some TVs \u201cUnknown sources\u201d, under Security & restrictions) and switch Torus Retro TV on. After that, Update now installs new versions straight away.",
            "Open settings", "Not now") {
            val i = SelfUpdate.permissionIntent(ctx)
            if (i != null && runCatching { ctx.startActivity(i) }.isSuccess) waitingForPermission = true
            else Toast.show("Open the TV's Settings and look for Install unknown apps or Unknown sources")
        })
    }

    /** The version the update box has been shown for since the app was last opened (Later lasts until the next open). */
    @Volatile var popupShownFor: String? = null
    /** Goes up each time the app is opened, so the box gets its fresh chance even if nothing else changed. */
    var opens by androidx.compose.runtime.mutableIntStateOf(0)
    private var lastCheck = 0L

    /** Quietly checks (and downloads, once installing is allowed) when Settings › Update automatically is on; the update box then offers it. */
    fun background(ctx: Context) {
        if (!Store.settings.value.autoUpdate) return
        val now = System.currentTimeMillis()
        if (now - lastCheck < 10_000L) return
        lastCheck = now
        val app = ctx.applicationContext
        scope.launch { runCatching { SelfUpdate.check(app, fetch = SelfUpdate.allowed(app)) } }
    }

    /** Each time the app is opened (not each time a game or a settings page closes): a fresh chance for the update box, and a fresh check. */
    fun onAppOpened(ctx: Context) { popupShownFor = null; opens++; background(ctx) }
}

/**
 * The update box: when torusapps.com has a newer Torus Retro TV, it comes up by itself with "Update now" and "Later".
 * It shows once each time the app is opened, so Later (or Back) keeps it away until the next time. It never shows on
 * a Kids profile. Games run in
 * their own screen, so it never covers one; it also waits for the screensaver and any other box to close.
 * Torus Retro TV looks for a new version every time it's opened, and every hour while it's left open.
 */
@androidx.compose.runtime.Composable
fun UpdatePopupHost(ready: Boolean) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val st by SelfUpdate.state.collectAsState()
    val ver = st.version
    val newer = ver != null && (st.phase == SelfUpdate.Phase.IDLE || st.phase == SelfUpdate.Phase.READY)
    // Updating is a grown-up's choice: on a Kids profile the box waits until another profile is in use.
    val profiles by Store.profiles.flow.collectAsState()
    val settings by Store.settings.flow.collectAsState()
    val kids = androidx.compose.runtime.remember(profiles, settings.profile) { Store.profile.kids }
    val busy = Confirm.ask != null || PickSave.ask != null || Parent.asking != null || Attract.showing || kids
    // Left open on its home screen: look again every hour while the TV is showing it.
    val updLife = (androidx.compose.ui.platform.LocalContext.current as? androidx.lifecycle.LifecycleOwner)?.lifecycle
    androidx.compose.runtime.LaunchedEffect(ready) {
        if (!(ready)) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(3_600_000L)
            if (updLife?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) != false) UpdateFlow.background(ctx)
        }
    }
    androidx.compose.runtime.LaunchedEffect(newer, ready, busy, ver, UpdateFlow.opens) {
        if (!newer || !ready || busy || UpdateFlow.popupShownFor == ver) return@LaunchedEffect
        kotlinx.coroutines.delay(1500)
        if (Confirm.ask != null || PickSave.ask != null || Parent.asking != null || Attract.showing || Store.profile.kids || SelfUpdate.state.value.version != ver) return@LaunchedEffect
        UpdateFlow.popupShownFor = ver
        Confirm.show(Confirm.Ask("Torus Retro TV $ver is ready",
            "A new version is out on torusapps.com. It takes about a minute, and your games, saves and settings stay. Choose Later to be asked next time the app is opened.",
            "Update now", "Later") { UpdateFlow.start(ctx) })
    }
}
