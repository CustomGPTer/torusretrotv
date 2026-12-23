package uk.jj.torusretrotv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.imageDecoderEnabled
import coil3.request.allowHardware
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Saves
import uk.jj.torusretrotv.library.BiosFiles
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.GameDb
import uk.jj.torusretrotv.library.Library

class TestApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        // Robolectric reports no free space unless told; give the test file system plenty.
        org.robolectric.shadows.ShadowStatFs.registerStats("/", 1 shl 24, 1 shl 23, 1 shl 23)
        org.robolectric.shadows.ShadowStatFs.registerStats(filesDir, 1 shl 24, 1 shl 23, 1 shl 23)
        org.robolectric.shadows.ShadowStatFs.registerStats(cacheDir, 1 shl 24, 1 shl 23, 1 shl 23)
        Store.init(this); GameDb.init(this); Library.init(this); Covers.init(this); BiosFiles.init(this); Saves.init(this)
    }
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context).allowHardware(false).imageDecoderEnabled(false).build()
}
