package uk.jj.torusretrotv.ui

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusretrotv.core.SelfUpdate
import uk.jj.torusretrotv.core.Store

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
                        if (!SelfUpdate.install(app, quiet = false)) SelfUpdate.state.value.message?.let { Toast.show(it) }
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
            "The TV needs your OK once. In its settings, find \u201cInstall unknown apps\u201d (on some TVs \u201cUnknown sources\u201d, under Security & restrictions) and switch Torus Retro TV on. After that, updates install by themselves.",
            "Open settings", "Not now") {
            val i = SelfUpdate.permissionIntent(ctx)
            if (i != null && runCatching { ctx.startActivity(i) }.isSuccess) waitingForPermission = true
            else Toast.show("Open the TV's Settings and look for Install unknown apps or Unknown sources")
        })
    }

    /** Quietly checks, downloads and installs in the background when allowed (Settings › Update automatically). */
    fun background(ctx: Context) {
        if (!Store.settings.value.autoUpdate) return
        val app = ctx.applicationContext
        scope.launch {
            val e = runCatching { SelfUpdate.check(app, fetch = SelfUpdate.allowed(app)) }.getOrNull() ?: return@launch
            if (SelfUpdate.state.value.phase == SelfUpdate.Phase.READY) withContext(Dispatchers.Main) {
                Toast.show("Torus Retro TV ${e.version} is ready. Settings › Check for updates installs it.")
            }
        }
    }
}
