package uk.jj.torusretrotv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import uk.jj.torusretrotv.core.Sound
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Saves
import uk.jj.torusretrotv.library.BiosFiles
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.GameDb
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Sources

class RetroApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        // The game process only needs settings, saves, firmware and (to show, never fetch) cover pictures.
        if (getProcessName().endsWith(":game")) { BiosFiles.init(this); Saves.init(this); Covers.initReadOnly(this); return }
        GameDb.init(this)
        Library.init(this)
        Covers.init(this)
        BiosFiles.init(this)
        Saves.init(this)
        Sound.init(this)
        Sources.ensureInbox(this)
        Sources.sealOldPasswords()
        // The game (in its own process) says when it's on screen or in the background: the phone link follows it.
        val f = android.content.IntentFilter().apply { addAction(uk.jj.torusretrotv.emu.GameActivity.ACTION_GAME_SHOWN); addAction(uk.jj.torusretrotv.emu.GameActivity.ACTION_GAME_HIDDEN) }
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                if (i.action == uk.jj.torusretrotv.emu.GameActivity.ACTION_GAME_SHOWN) uk.jj.torusretrotv.link.Link.start(c)
                else {
                    if (!MainActivity.visible) uk.jj.torusretrotv.link.Link.stop()
                    // Home was pressed in the game: when the library is next in front, the app has been opened again.
                    if (i.getBooleanExtra(uk.jj.torusretrotv.emu.GameActivity.EXTRA_AWAY, false)) MainActivity.ownScreen = false
                }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, android.content.Context.RECEIVER_NOT_EXPORTED) else registerReceiver(r, f)
    }

    /** Pictures come from the TV's own storage only (covers are downloaded separately), so no network loader. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context).crossfade(220).build()
}
