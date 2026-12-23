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

    override fun onStart() { super.onStart(); visible = true; Sound.setForeground(true); Link.start(this); UpdateFlow.onAppOpened(this) }

    override fun onResume() {
        super.onResume()
        DriveWatch.tick++
        if (UpdateFlow.waitingForPermission && SelfUpdate.allowed(this)) { UpdateFlow.waitingForPermission = false; UpdateFlow.start(this) }
        // Back from the TV's "All files access" screen: pick up any drive that can now be read.
        if (Sources.canReadDirectly(this)) for (d in Sources.drives(this)) {
            val p = d.path ?: continue
            if (p.canRead() && uk.jj.torusretrotv.library.Library.data.value.sources.none { it.volume == d.uuid || it.location == p.absolutePath })
                if (pendingDrive == d.uuid) { Sources.add(this, uk.jj.torusretrotv.library.SourceKind.USB, p.absolutePath, d.label, d.uuid); pendingDrive = null }
        }
    }

    override fun onStop() {
        super.onStop(); visible = false; Sound.setForeground(false); Store.flushAll()
        // The phone link only listens while Torus Retro TV is on screen (or a game from it is).
        if (Link.playing.value == null && !isChangingConfigurations) Link.stop()
    }

    override fun onDestroy() { runCatching { unregisterReceiver(mounts) }; if (current === this) current = null; super.onDestroy() }

    @Deprecated("Used for the folder picker and voice search")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            Sources.PICK_TREE -> data?.data?.let { if (resultCode == RESULT_OK) Sources.onPicked(this, it) }
            REQ_GAME -> {
                Link.setPlaying(null)
                Attract.touch()
                Store.settings.reload()
                val id = data?.getStringExtra(uk.jj.torusretrotv.emu.GameActivity.EXTRA_ID)
                val secs = data?.getLongExtra(uk.jj.torusretrotv.emu.GameActivity.EXTRA_SECONDS, 0) ?: 0
                if (id != null) Store.markPlayed(id, secs)
                uk.jj.torusretrotv.library.Covers.version.value++
                // The TV threw away a hardware-drawn game's picture: start it again in a fresh process, carrying on from its checkpoint.
                if (id != null && data.getBooleanExtra(uk.jj.torusretrotv.emu.GameActivity.EXTRA_RESTART, false))
                    uk.jj.torusretrotv.library.Library.game(id)?.let { g -> lastLaunch = 0; launchGame(g, 0, resume = false, recover = true) }
            }
            VoiceSearch.REQ -> data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { VoiceSearch.result = it }
        }
    }

    @Deprecated("Storage permission on Android 9 and 10")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION") super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Only the drive that was chosen is added, not every drive that happens to be plugged in.
        if (requestCode == Sources.ASK_READ && Sources.canReadDirectly(this)) {
            val want = pendingDrive; pendingDrive = null
            for (d in Sources.drives(this)) {
                if (d.uuid != want) continue
                val p = d.path ?: continue
                if (p.canRead()) Sources.add(this, uk.jj.torusretrotv.library.SourceKind.USB, p.absolutePath, d.label, d.uuid)
            }
        }
    }

    /** Starts a game in the game process; the result says how long it was played. */
    /** Starts a game: from [slot] if given, else from the resume point when [resume], or (after a lost picture) its checkpoint. */
    fun launchGame(g: uk.jj.torusretrotv.library.Game, slot: Int, resume: Boolean, recover: Boolean = false) {
        // A double press (or the TV and a phone at once) mustn't start the game twice.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastLaunch < 2000) return
        lastLaunch = now
        // Only the settings and profiles are written here (small); the library is written in the background as it changes.
        Store.flushAll()
        Link.setPlaying(g)
        @Suppress("DEPRECATION") startActivityForResult(uk.jj.torusretrotv.emu.GameActivity.intent(this, g, slot, resume, recover), REQ_GAME)
    }

    fun keepAwake(on: Boolean) = if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    companion object {
        @Volatile var current: MainActivity? = null
        @Volatile var visible = false
        /** A drive waiting on "All files access" being switched on. */
        @Volatile var pendingDrive: String? = null
        const val REQ_GAME = 4301
        private var netWatch = false
        private var lastLaunch = 0L
    }
}
