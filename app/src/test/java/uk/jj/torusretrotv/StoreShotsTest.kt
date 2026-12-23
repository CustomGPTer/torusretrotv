package uk.jj.torusretrotv

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.torusretrotv.core.Profile
import uk.jj.torusretrotv.core.Profiles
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

/**
 * The screens for the app's store page and README, at 1080p, with a library of made-up games
 * (original box art from tools/make_demo_art.py). Written to build/store_shots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
@OptIn(ExperimentalTestApi::class)
class StoreShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("build/store_shots").apply { mkdirs() }

    private val demo = listOf(
        Triple("neon-drift", "snes", "Neon Drift|1993|Racing|2"), Triple("thunder-ridge", "md", "Thunder Ridge|1992|Action|2"),
        Triple("castle-of-echoes", "nes", "Castle of Echoes|1988|Platform|1"), Triple("star-courier", "gba", "Star Courier|2003|Shooter|1"),
        Triple("midnight-circuit", "ps1", "Midnight Circuit|1998|Racing|2"), Triple("sky-lancer", "n64", "Sky Lancer|1999|Flight|4"),
        Triple("gem-cavern", "psp", "Gem Cavern|2007|Puzzle|1"), Triple("pocket-golem", "gb", "Pocket Golem|1994|Adventure|1"),
        Triple("turbo-tide", "amiga", "Turbo Tide|1991|Sport|2"), Triple("jet-pack-pete", "zx", "Jet Pack Pete|1985|Platform|1"),
        Triple("lantern-fox", "gbc", "Lantern Fox|2000|Platform|1"), Triple("pixel-knights", "snes", "Pixel Knights|1995|Role-playing|1"),
        Triple("coral-blaster", "md", "Coral Blaster|1993|Shooter|2"), Triple("rocket-mole", "nes", "Rocket Mole|1990|Puzzle|2"),
    )
    private val publishers = listOf("Torus Arcade", "Lumen Soft", "Pixelwave", "Arcadia Works")

    @Before fun seed() {
        Nav.stack.clear(); Nav.tab = Tab.HOME
        Store.settings.set(Settings(firstRunDone = true, introOnStart = false, askProfile = false, phoneLink = true, linkToken = "k7m2pq9xtv4w"))
        Link.url.value = "http://192.168.1.42:8485/?k=k7m2pq9xtv4w"
        val games = demo.mapIndexed { i, (id, sys, rest) ->
            val (title, year, genre, players) = rest.split('|')
            Game(id = id, system = sys, title = title, fullName = "$title (Europe)", region = "Europe", year = year, publisher = publishers[i % 4], developer = publishers[(i + 1) % 4],
                genre = genre, players = players.toInt(), location = "/storage/USB/Games/$title.zip", source = "s1", fileName = "$title (Europe).zip", known = true,
                added = System.currentTimeMillis() - i * 5_400_000L)
        }
        Library.offline.value = emptySet()
        Library.store.set(LibraryData(listOf(Source("s1", SourceKind.USB, "/storage/USB", "SanDisk 64GB", games = games.size)), games))
        for (g in games) for ((k, f) in listOf(Covers.Kind.BOX to "box", Covers.Kind.SNAP to "snap")) {
            val file = Covers.file(g, k)!!; file.parentFile?.mkdirs()
            javaClass.getResourceAsStream("/demo/${f}_${g.id}.png")!!.use { i -> file.outputStream().use { i.copyTo(it) } }
            if (k == Covers.Kind.BOX) Covers.tintFrom(g, file)
        }
        Store.profiles.set(Profiles(listOf(
            Profile("p1", "Jon", 0, favourites = listOf("castle-of-echoes", "sky-lancer", "gem-cavern", "pixel-knights"), recent = listOf("neon-drift", "star-courier", "midnight-circuit"),
                lastPlayed = mapOf("neon-drift" to System.currentTimeMillis() - 7_200_000, "star-courier" to System.currentTimeMillis() - 90_000_000, "midnight-circuit" to System.currentTimeMillis() - 260_000_000),
                playSeconds = mapOf("neon-drift" to 15_300L)),
            Profile("p2", "Amy", 1), Profile("p3", "Kids", 2, kids = true))))
        Covers.version.value++
    }

    private fun settle() { rule.mainClock.advanceTimeBy(1500); if (rule.mainClock.autoAdvance) rule.waitForIdle() else rule.mainClock.advanceTimeBy(4000) }
    private fun snap(name: String) {
        rule.mainClock.advanceTimeBy(300); if (rule.mainClock.autoAdvance) rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shot(name: String, content: @Composable () -> Unit) { rule.setContent { content() }; settle(); snap(name) }
    private fun keys(vararg k: Any) { k.map { it as Key }.forEach { key -> rule.onRoot().performKeyInput { pressKey(key) }; settle() } }

    @Test fun home() { shot("01_home") { RetroRoot() }; keys(Key.DirectionDown); snap("02_home_favourites") }
    @Test fun game() { Nav.go(Route.Game("neon-drift")); shot("03_game") { RetroRoot() } }
    @Test fun systems() { Nav.switch(Tab.SYSTEMS); shot("04_systems") { RetroRoot() } }
    @Test fun system() { Nav.go(Route.System("snes")); shot("05_system") { RetroRoot() } }
    @Test fun collections() { Nav.switch(Tab.COLLECTIONS); shot("06_collections") { RetroRoot() } }
    @Test fun phone() { Nav.go(Route.Phone); shot("08_phone") { RetroRoot() } }
    @Test fun add() { Nav.switch(Tab.ADD); shot("09_add_games") { RetroRoot() } }
    @Test fun profiles() { Nav.go(Route.Profiles); shot("10_profiles") { RetroRoot() } }
    @Test fun screensaver() { rule.mainClock.autoAdvance = false; shot("11_screensaver") { uk.jj.torusretrotv.ui.theme.RetroTheme(Store.settings.value.theme, false) { AttractScreen(start = 2, clock = "21:47") } } }
}
