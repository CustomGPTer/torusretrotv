package uk.jj.torusretrotv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.torusretrotv.core.Settings
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.LibraryData
import uk.jj.torusretrotv.library.Source
import uk.jj.torusretrotv.library.SourceKind
import uk.jj.torusretrotv.link.Link
import uk.jj.torusretrotv.ui.AttractScreen
import uk.jj.torusretrotv.ui.Nav
import uk.jj.torusretrotv.ui.RetroRoot
import uk.jj.torusretrotv.ui.Route
import uk.jj.torusretrotv.ui.Tab
import java.io.File

/** Stage 3 screens at 1080p: phone, controllers, network folder, add games, settings and the screensaver. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class LinkShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("build/shots").apply { mkdirs() }

    @Before fun seed() {
        Nav.stack.clear(); Nav.tab = Tab.HOME
        Store.settings.set(Settings(firstRunDone = true, introOnStart = false, askProfile = false, phoneLink = true, linkToken = "k7m2pq9xtv4w"))
        Link.url.value = "http://192.168.1.42:8485/?k=k7m2pq9xtv4w"
        val games = listOf(
            Game(id = "a1", system = "snes", title = "Mode 7 Racer", fullName = "Mode 7 Racer (Europe)", year = "1992", publisher = "Torus", genre = "Racing", location = "/x/1", source = "s1", known = true),
            Game(id = "a2", system = "md", title = "Image Demo", fullName = "Image Demo (World)", year = "1991", publisher = "SGDK", genre = "Demo", location = "smb://nas/games/x.zip#x.md", source = "n1", known = true),
            Game(id = "a3", system = "ps1", title = "Polygon Test", fullName = "Polygon Test (Europe)", year = "1995", publisher = "Krom", genre = "Demo", location = "/x/3", source = "s1", known = true),
        )
        Library.offline.value = emptySet()
        Library.store.set(LibraryData(listOf(
            Source("s1", SourceKind.USB, "/x", "SanDisk 64GB", games = 412),
            Source("n1", SourceKind.NETWORK, "smb://192.168.1.20/Games", "Games on 192.168.1.20", games = 1288, user = "jon"),
            Source("inbox", SourceKind.PHONE, "/inbox", "Sent from phone", games = 6)), games))
        for ((g, f) in games.zip(listOf("snes", "md", "ps1"))) {
            val file = Covers.file(g, Covers.Kind.SNAP)!!; file.parentFile?.mkdirs()
            javaClass.getResourceAsStream("/frames/$f.png")!!.use { i -> val b = BitmapFactory.decodeStream(i); file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    private fun settle() { rule.mainClock.advanceTimeBy(1500); if (rule.mainClock.autoAdvance) rule.waitForIdle() else rule.mainClock.advanceTimeBy(4000) }
    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.setContent { content() }; settle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun phone() { Link.uploads.value = mapOf("Mode 7 Racer (Europe).zip" to 0.64f); Nav.go(Route.Phone); shot("23_phone") { RetroRoot() } }
    @Test fun controllers() { Nav.go(Route.Controllers); shot("24_controllers") { RetroRoot() } }
    @Test fun network() { Nav.go(Route.AddNetwork); shot("25_network") { RetroRoot() } }
    @Test fun addGames() { Nav.switch(Tab.ADD); shot("26_add_games") { RetroRoot() } }
    @Test fun attract() { rule.mainClock.autoAdvance = false; shot("27_screensaver") { uk.jj.torusretrotv.ui.theme.RetroTheme(Store.settings.value.theme, false) { AttractScreen(start = 0, clock = "21:47") } } }
}
