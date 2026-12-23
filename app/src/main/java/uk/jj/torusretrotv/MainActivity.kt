package uk.jj.torusretrotv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import uk.jj.torusretrotv.core.SelfUpdate
import uk.jj.torusretrotv.core.Sound
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Sources
import uk.jj.torusretrotv.link.Link
import uk.jj.torusretrotv.ui.Attract
import uk.jj.torusretrotv.ui.DriveWatch
import uk.jj.torusretrotv.ui.RetroRoot
import uk.jj.torusretrotv.ui.UpdateFlow
import uk.jj.torusretrotv.ui.VoiceSearch
import uk.jj.torusretrotv.emu.GameActivity
import uk.jj.torusretrotv.emu.PlayLog
import uk.jj.torusretrotv.library.Access
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.ui.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /** A USB stick going in or out: refresh the drives list and the library. */
    private val mounts = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            DriveWatch.tick++
            Sources.refreshOnline(c)
            if (i.action == Intent.ACTION_MEDIA_MOUNTED) Sources.scanAll(c)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened a second time on top of what's already running (the first time was from another app, say): that one is
        // brought back instead, with any paused game still on top of it.
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN) { finish(); return }
        current = this
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent { RetroRoot() }
        registerReceiver(mounts, IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED); addAction(Intent.ACTION_MEDIA_UNMOUNTED); addAction(Intent.ACTION_MEDIA_REMOVED); addAction(Intent.ACTION_MEDIA_EJECT)
            addDataScheme("file")
        })
        Sources.scanAll(this)
        // The TV's address can change (Wi-Fi to Ethernet, a new router): keep the phone code right.
        if (!netWatch) runCatching {
            applicationContext.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(n: Network) { Thread { Thread.sleep(1500); Link.refreshUrl() }.start() }
                override fun onLost(n: Network) { Link.refreshUrl() }
            })
            netWatch = true
        }
    }

    /** Any button wakes the screensaver (and is then ignored, so it doesn't also start something). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        Attract.touch()
        if (Attract.showing) { if (event.action == KeyEvent.ACTION_UP) Attract.dismiss(); return true }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean { Attract.touch(); if (Attract.showing) { Attract.dismiss(); return true }; return super.dispatchGenericMotionEvent(ev) }

    override fun onStart() {
        super.onStart(); visible = true
        takePlays()
        Sound.setForeground(true); Link.start(this)
        // Coming back from a game, a settings page or the folder picker isn't opening the app, so Later still means later.
        if (ownScreen) UpdateFlow.background(this) else UpdateFlow.onAppOpened(this)
        ownScreen = false
    }

    /** What was played since the library was last in front, whichever way each game ended. */
    private fun takePlays() {
        val plays = PlayLog.take(this)
        if (plays.isEmpty()) return
        Store.settings.reload()
        plays.forEach { Store.markPlayed(it.game, it.seconds, it.profile, it.at) }
        Covers.version.value++
    }

    override fun onResume() {
        super.onResume()
        DriveWatch.tick++
        if (UpdateFlow.waitingForPermission && SelfUpdate.allowed(this)) { UpdateFlow.waitingForPermission = false; UpdateFlow.start(this) }
        Access.onResume(this)
    }

    override fun onStop() {
        super.onStop(); visible = false; Sound.setForeground(false); Store.flushAll()
        // The phone link only listens while Torus Retro TV is on screen (or a game from it is).
        if (Link.playing.value == null && !isChangingConfigurations) Link.stop()
    }

    override fun onDestroy() { runCatching { unregisterReceiver(mounts) }; if (current === this) current = null; super.onDestroy() }

    // Every screen opened from here is the app's own doing: see onStart.
    override fun startActivity(intent: Intent) { ownScreen = true; super.startActivity(intent) }
    @Deprecated("Used for games, the folder picker and voice search")
    override fun startActivityForResult(intent: Intent, requestCode: Int) { ownScreen = true; @Suppress("DEPRECATION") super.startActivityForResult(intent, requestCode) }

    @Deprecated("Used for the folder picker and voice search")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            Access.PICK_TREE -> Access.onPicked(this, data?.data?.takeIf { resultCode == RESULT_OK })
            REQ_GAME -> {
                Link.setPlaying(null)
                Attract.touch()
                Store.settings.reload()
                takePlays()
                Covers.version.value++
                val id = data?.getStringExtra(GameActivity.EXTRA_ID)
                // The TV threw away a hardware-drawn game's picture: start it again in a fresh process, carrying on from its checkpoint.
                if (id != null && data.getBooleanExtra(GameActivity.EXTRA_RESTART, false))
                    Library.game(id)?.let { g -> lastLaunch = 0; launchGame(g, 0, resume = false, recover = true) }
            }
            VoiceSearch.REQ -> data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { VoiceSearch.result = it }
        }
    }

    @Deprecated("Storage permission")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION") super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == Access.ASK) Access.onAnswer(this, grantResults)
    }

    /** Starts a game: from [slot] if given, else from the resume point when [resume], or (after a lost picture) its checkpoint. */
    fun launchGame(g: Game, slot: Int, resume: Boolean, recover: Boolean = false) {
        // A double press (or the TV and a phone at once) mustn't start the game twice.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastLaunch < 2000 || starting) return
        lastLaunch = now
        // Only the settings and profiles are written here (small); the library is written in the background as it changes.
        Store.flushAll()
        Link.setPlaying(g)
        // The last game's process ends itself once its saves are on the TV. Starting another in it would take that one down too.
        if (gameProcess() == null) { open(g, slot, resume, recover); return }
        starting = true
        lifecycleScope.launch {
            try {
                Toast.show("Starting ${g.title}…")
                repeat(120) { if (gameProcess() != null) delay(100) }
                gameProcess()?.let { android.os.Process.killProcess(it); delay(300) }
                open(g, slot, resume, recover)
            } finally { starting = false }
        }
    }

    private fun open(g: Game, slot: Int, resume: Boolean, recover: Boolean) {
        @Suppress("DEPRECATION") startActivityForResult(GameActivity.intent(this, g, slot, resume, recover), REQ_GAME)
    }

    /** The process games run in, while there is one. */
    private fun gameProcess(): Int? = getSystemService(android.app.ActivityManager::class.java).runningAppProcesses?.firstOrNull { it.processName == "$packageName:game" }?.pid

    fun keepAwake(on: Boolean) = if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    companion object {
        @Volatile var current: MainActivity? = null
        @Volatile var visible = false
        /** The app itself opened what's on screen now (a game, a settings page, the folder picker), so coming back isn't opening the app again. */
        @Volatile var ownScreen = false
        private var starting = false
        const val REQ_GAME = 4301
        private var netWatch = false
        private var lastLaunch = 0L
    }
}
