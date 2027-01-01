package uk.jj.torusretrotv

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.ui.Moment
import java.io.File

/** A saved moment's picture changes on screen when the game's been played again, with the app still open. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class MomentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun paint(f: File, c: Int, at: Long) { Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }.let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }; f.setLastModified(at) }
    private fun seen(): Int {
        repeat(4) { rule.mainClock.advanceTimeBy(300); rule.waitForIdle(); Thread.sleep(150) }
        val v = rule.activity.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }; return b.getPixel(100, 100)
    }

    @Test fun showsTheNewestMoment() {
        val f = File(rule.activity.cacheDir, "resume.png"); paint(f, Color.RED, 1_700_000_000_000)
        rule.setContent { Moment(f, Modifier.size(200.dp)) }
        assertEquals(Color.RED, seen())
        paint(f, Color.GREEN, 1_700_000_100_000); rule.runOnUiThread { Covers.version.value++ }
        assertEquals(Color.GREEN, seen())
    }
}
