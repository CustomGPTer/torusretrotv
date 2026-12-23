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
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.LibraryData
import uk.jj.torusretrotv.library.Source
import uk.jj.torusretrotv.library.SourceKind
import uk.jj.torusretrotv.ui.Nav
import uk.jj.torusretrotv.ui.OpeningFrame
import uk.jj.torusretrotv.ui.RetroRoot
import uk.jj.torusretrotv.ui.Route
import uk.jj.torusretrotv.ui.Tab
import java.io.File

/** Renders the main screens at 1920 x 1080 (a 1080p TV) so the look can be checked. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
@OptIn(ExperimentalTestApi::class)
class ShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("build/shots").apply { mkdirs() }

    private val names = listOf(
        "nes" to listOf("Super Mario Bros. 3 (USA)" to "1990", "The Legend of Zelda (Europe)" to "1987", "Mega Man 2 (USA)" to "1989", "Kirby's Adventure (Europe)" to "1993", "Castlevania (USA)" to "1987", "Duck Tales (Europe)" to "1990", "Contra (USA)" to "1988"),
        "snes" to listOf("Super Mario World (USA)" to "1991", "Super Metroid (Japan, USA)" to "1994", "Chrono Trigger (USA)" to "1995", "Donkey Kong Country (Europe)" to "1994", "F-Zero (Europe)" to "1992", "Street Fighter II Turbo (USA)" to "1993", "Super Mario Kart (Europe)" to "1992"),
        "md" to listOf("Sonic the Hedgehog 2 (World)" to "1992", "Streets of Rage 2 (Europe)" to "1992", "Gunstar Heroes (Europe)" to "1993", "Shinobi III (Europe)" to "1993", "Ecco the Dolphin (Europe)" to "1992", "Earthworm Jim (Europe)" to "1994"),
        "gba" to listOf("Advance Wars (Europe)" to "2002", "Metroid Fusion (Europe)" to "2002", "Golden Sun (Europe)" to "2001"),
        "ps1" to listOf("Crash Bandicoot (Europe)" to "1996", "Spyro the Dragon (Europe)" to "1998", "Final Fantasy VII (Europe) (Disc 1)" to "1997", "Tekken 3 (Europe)" to "1998"),
        "n64" to listOf("Super Mario 64 (Europe)" to "1997", "Mario Kart 64 (Europe)" to "1997", "GoldenEye 007 (Europe)" to "1997"),
        "zx" to listOf("Manic Miner" to "1983", "Jet Set Willy" to "1984", "Knight Lore" to "1984"),
        "amiga" to listOf("Lemmings" to "1991", "Sensible Soccer" to "1992", "Turrican II" to "1991"),
    )

    private fun seed() {
        Store.settings.set(Settings(firstRunDone = true, introOnStart = false, askProfile = false))
        var n = 0
        val games = names.flatMap { (sys, list) -> list.map { (name, year) ->
            n++
            Game(id = "g$n", system = sys, title = uk.jj.torusretrotv.library.Titles.clean(name), fullName = name, region = uk.jj.torusretrotv.library.Titles.region(name),
                year = year, publisher = listOf("Nintendo", "Sega", "Capcom", "Konami", "Ocean")[n % 5], genre = listOf("Platform", "Action", "Racing", "Puzzle")[n % 4],
                players = if (n % 3 == 0) 2 else 1, location = "/x/$n", source = "s1", fileName = "$name.bin", known = true, added = System.currentTimeMillis() - n * 3_600_000L)
        } }
        Library.offline.value = emptySet()
        Library.store.set(LibraryData(listOf(Source("s1", SourceKind.USB, "/x", "SanDisk 64GB", games = games.size)), games))
        Store.profiles.set(Profiles(listOf(Profile("p1", "Jon", 0, favourites = listOf("g2", "g9", "g15"), recent = listOf("g9", "g16", "g3"),
            lastPlayed = mapOf("g9" to System.currentTimeMillis() - 7_200_000, "g16" to System.currentTimeMillis() - 90_000_000, "g3" to System.currentTimeMillis() - 300_000_000)),
            Profile("p2", "Amy", 1), Profile("p3", "Kids", 2, kids = true))))
    }

    @Before fun reset() { Nav.stack.clear(); Nav.tab = Tab.HOME }

    // Lists are worked out on their own thread, which the test clock doesn't wait for.
    private fun settle() { repeat(3) { rule.mainClock.advanceTimeBy(500); rule.waitForIdle(); Thread.sleep(120) }; rule.waitForIdle() }
    private fun shot(name: String, content: @Composable () -> Unit) { rule.setContent { content() }; settle(); snap(name) }
    private fun keys(vararg k: Any) { k.map { it as Key }.forEach { key -> rule.onRoot().performKeyInput { pressKey(key) }; settle() } }
    private fun snap(name: String) {
        rule.mainClock.advanceTimeBy(300); rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun opening() {
        val prog = androidx.compose.runtime.mutableFloatStateOf(0.2f)
        rule.mainClock.autoAdvance = false
        rule.setContent { OpeningFrame(prog.floatValue) }
        for (p in listOf(0.2f, 0.35f, 0.5f, 0.62f, 0.75f, 0.9f, 1f)) { prog.floatValue = p; rule.mainClock.advanceTimeBy(50); rule.waitForIdle(); snap("01_opening_${(p * 100).toInt()}") }
    }

    @Test fun welcome() { Store.settings.set(Settings(introOnStart = false, askProfile = false)); Library.store.set(LibraryData()); shot("02_welcome") { RetroRoot() } }

    @Test fun home() { seed(); shot("03_home") { RetroRoot() }; keys(Key.DirectionDown); snap("04_home_row2"); keys(Key.DirectionDown, Key.DirectionRight, Key.DirectionRight); snap("05_home_row3"); keys(Key.DirectionLeft, Key.DirectionLeft, Key.DirectionLeft); snap("06_rail_open") }

    @Test fun game() { seed(); Nav.go(Route.Game("g9")); shot("07_game") { RetroRoot() } }

    @Test fun systems() { seed(); Nav.switch(Tab.SYSTEMS); shot("08_systems") { RetroRoot() } }

    @Test fun system() { seed(); Nav.go(Route.System("snes")); shot("09_system_snes") { RetroRoot() } }

    @Test fun search() { seed(); Nav.switch(Tab.SEARCH); shot("10_search") { RetroRoot() }; keys(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter); keys(Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter); snap("11_search_typed") }

    @Test fun addGames() { seed(); Nav.switch(Tab.ADD); shot("12_add") { RetroRoot() } }

    @Test fun settings() { seed(); Nav.switch(Tab.SETTINGS); shot("13_settings") { RetroRoot() } }

    @Test fun profiles() { seed(); Nav.go(Route.Profiles); shot("14_profiles") { RetroRoot() } }

    @Test fun collections() { seed(); Nav.switch(Tab.COLLECTIONS); shot("15_collections") { RetroRoot() } }
}
