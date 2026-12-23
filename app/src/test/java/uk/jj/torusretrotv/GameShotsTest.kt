package uk.jj.torusretrotv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.KeyEvent
import android.content.Intent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.torusretrotv.core.Settings
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.GameActivity
import uk.jj.torusretrotv.emu.Saves
import uk.jj.torusretrotv.library.Game
import java.io.File

/** Renders the game screen's overlays (loading, problem, pause menu, save slots, picture styles) at 1080p. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
@OptIn(ExperimentalTestApi::class)
class GameShotsTest {
    private val missing = Game(id = "t1", system = "snes", title = "Neon Drift", fullName = "Neon Drift (Europe)", location = "/nowhere/neon-drift.sfc", source = "s1", fileName = "Neon Drift (Europe).sfc", known = true)

    private fun launch(): Intent {
        Store.settings.set(Settings(firstRunDone = true, introOnStart = false, askProfile = false, linkToken = "k7m2pq9xtv4w"))
        uk.jj.torusretrotv.link.Link.url.value = "http://192.168.1.42:8485/?k=k7m2pq9xtv4w"
        return GameActivity.intent(ApplicationProvider.getApplicationContext(), missing, 0, false)
    }

    @get:Rule val rule = AndroidComposeTestRule(ActivityScenarioRule<GameActivity>(launch())) { r -> var a: GameActivity? = null; r.scenario.onActivity { a = it }; a!! }
    private val out = File("build/shots").apply { mkdirs() }

    private fun frame(name: String): Bitmap = javaClass.getResourceAsStream("/demo/snap_" + mapOf("snes" to "neon-drift", "md" to "thunder-ridge", "ps1" to "midnight-circuit")[name] + ".png")!!.use { BitmapFactory.decodeStream(it) }

    private fun settle(ms: Long = 700) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    private fun snap(a: GameActivity, name: String) {
        settle()
        val view = a.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun press(a: GameActivity, code: Int) {
        rule.runOnUiThread { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }; settle(300)
    }

    @Test fun overlays() {
        // A game file that isn't there: the problem screen.
        val a = rule.activity
        rule.waitUntil(8000) { a.phase == GameActivity.Phase.FAILED }
        snap(a, "16_game_problem")

        a.phase = GameActivity.Phase.LOADING; a.error = null; a.loadingText = "Copying Neon Drift (Europe).sfc"; a.loadingProgress = 0.42f
        snap(a, "17_game_loading")

        a.phase = GameActivity.Phase.PLAYING; a.hint = true; a.fastForward = true
        snap(a, "18_game_hint")
        a.hint = false; a.fastForward = false

        // Two used save slots with pictures.
        listOf(1 to "snes", 2 to "md", 4 to "ps1").forEach { (n, f) ->
            Saves.slot(a.game, n).apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(16))
            Saves.slotShot(a.game, n).outputStream().use { frame(f).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        a.menuShot = frame("snes"); a.menuOpen = true
        snap(a, "19_game_menu")
        press(a, KeyEvent.KEYCODE_DPAD_DOWN); press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        snap(a, "20_game_save")
        press(a, KeyEvent.KEYCODE_BACK)
        a.menuOpen = true; settle()
        repeat(3) { press(a, KeyEvent.KEYCODE_DPAD_DOWN) }; press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        snap(a, "21_game_picture")
        press(a, KeyEvent.KEYCODE_BACK); a.menuOpen = true; settle()
        repeat(4) { press(a, KeyEvent.KEYCODE_DPAD_DOWN) }; press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        snap(a, "21b_game_controls")
        a.menuOpen = false; a.toast = "Saved to slot 3"
        snap(a, "22_game_toast")
    }
}
