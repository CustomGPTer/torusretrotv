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
        // The game process only needs settings, saves and firmware.
        if (getProcessName().endsWith(":game")) { BiosFiles.init(this); Saves.init(this); return }
        GameDb.init(this)
        Library.init(this)
        Covers.init(this)
        BiosFiles.init(this)
        Saves.init(this)
        Sound.init(this)
        Sources.ensureInbox(this)
    }

    /** Pictures come from the TV's own storage only (covers are downloaded separately), so no network loader. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context).crossfade(220).build()
}
