package uk.jj.torusretrotv

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.torusretrotv.core.Profile
import uk.jj.torusretrotv.core.Profiles
import uk.jj.torusretrotv.core.RegionPref
import uk.jj.torusretrotv.core.Settings
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Players
import uk.jj.torusretrotv.library.Access
import uk.jj.torusretrotv.library.Access.Step
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.LibraryData
import uk.jj.torusretrotv.library.Source
import uk.jj.torusretrotv.library.SourceKind
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.link.Link
import uk.jj.torusretrotv.ui.Confirm
import uk.jj.torusretrotv.ui.Nav
import uk.jj.torusretrotv.ui.RetroRoot
import uk.jj.torusretrotv.ui.Route
import uk.jj.torusretrotv.ui.Shown
import uk.jj.torusretrotv.ui.Tab
import java.io.File

/** The steps to a USB drive, multi-player adapters, the phone link, and what each kind of profile is offered. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class RulesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val c get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun fresh() {
        Nav.stack.clear(); Nav.tab = Tab.HOME; Confirm.ask = null
        Store.settings.set(Settings(firstRunDone = true, introOnStart = false, askProfile = false)); Store.profiles.set(Profiles(listOf(Profile("p1", "Jon"))))
    }

    /** TRT-02, TRT-18 */
    @Test fun theDriveIsReachedByWhateverTheTvHas() {
        fun s(reads: Boolean = false, granted: Boolean = false, refused: Boolean = false, all: Boolean = false, pick: Boolean = false, tried: Set<Step> = emptySet()) = Access.step(reads, granted, refused, all, pick, tried)
        assertEquals(Step.READY, s(reads = true, granted = true)); assertEquals("the Allow box always comes first", Step.ALLOW, s(all = true, pick = true))
        assertEquals("allowed, but the drive still can't be listed", Step.ALL_FILES, s(granted = true, all = true, pick = true))
        assertEquals(Step.PICKER, s(granted = true, all = true, pick = true, tried = setOf(Step.ALL_FILES))); assertEquals(Step.PICKER, s(granted = true, pick = true))
        assertEquals("said plainly, never silence", Step.BLOCKED, s(granted = true)); assertEquals(Step.BLOCKED, s(refused = true)); assertEquals(Step.ALL_FILES, s(refused = true, all = true))
        assertTrue(Access.standIn("com.android.tv.frameworkpackagestubs", "com.android.tv.frameworkpackagestubs.Stubs\$DocumentsStub")); assertFalse(Access.standIn("com.android.documentsui", "com.android.documentsui.picker.PickActivity"))
    }

    private fun game(sys: String, name: String, players: Int, maker: String = "", genre: String = "Sports", file: String = "$name.bin") =
        Game(id = name, system = sys, title = name, fullName = name, players = players, publisher = maker, genre = genre, location = "/x", source = "s", fileName = file)

    /** TRT-15 */
    @Test fun adaptersArePluggedInOnlyWhereTheyreUsed() {
        fun rom(support: String, smd: Boolean = false): String {
            val b = ByteArray(65536); "SEGA MEGA DRIVE ".toByteArray().copyInto(b, 0x100); support.padEnd(16).toByteArray().copyInto(b, 0x190)
            val f = File.createTempFile("trtv", ".md")
            if (!smd) f.writeBytes(b) else f.writeBytes(ByteArray(512) + ByteArray(65536).also { o -> for (k in 0 until 4) for (i in 0 until 8192) { o[k * 16384 + i] = b[k * 16384 + i * 2 + 1]; o[k * 16384 + 8192 + i] = b[k * 16384 + i * 2] } })
            return f.path
        }
        val md = Systems.MD; val snes = Systems.SNES; val ps1 = Systems.PS1
        val bomber = game("snes", "Super Bomberman", 4)
        assertTrue(Players.adapter(bomber, null)); assertEquals(listOf("", "multitap"), Players.devices(snes, bomber, true, null)); assertEquals(4, Players.limit(snes, bomber, true)); assertEquals(2, Players.limit(snes, bomber, false))
        assertFalse(Players.adapter(game("snes", "Super Mario World", 2), null))
        // Sega's adapter: only when the cartridge itself says it knows it (either file layout).
        val mega = game("md", "Mega Bomberman", 4, "Sega")
        assertTrue(Players.adapter(mega, rom("J4"))); assertTrue(Players.adapter(mega, rom("J46", smd = true))); assertFalse(Players.adapter(mega, rom("J6"))); assertFalse(Players.adapter(mega, null))
        assertEquals(listOf("md joypad 3 button + teamplayer"), Players.devices(md, mega, true, rom("J4"))); assertEquals(listOf("md joypad 6 button + teamplayer"), Players.devices(md, mega, true, rom("J46")))
        // Electronic Arts had its own; its take-turns games don't use one.
        val nhl = game("md", "NHL 95 (USA, Europe)", 4, "Electronic Arts")
        assertTrue(Players.adapter(nhl, rom("J"))); assertEquals(listOf("md joypad 3 button + 4-wayplay"), Players.devices(md, nhl, true, rom("J")))
        assertFalse(Players.adapter(game("md", "PGA Tour Golf II (USA, Europe)", 4, "Electronic Arts"), rom("J"))); assertFalse(Players.adapter(game("md", "Virtual Pinball (USA, Europe)", 4, "Electronic Arts", "Simulation"), rom("J")))
        // Cartridges with sockets of their own, and Master System games in the same folder.
        val mm = game("md", "Micro Machines 2 - Turbo Tournament (Europe)", 8, "Codemasters", "Racing")
        assertFalse(Players.offered(mm)); assertEquals(4, Players.limit(md, mm, false)); assertFalse(Players.offered(game("md", "Gauntlet", 2, file = "Gauntlet.sms")))
        assertTrue(Players.adapter(game("ps1", "Crash Bash (Europe)", 0), null)); assertFalse(Players.adapter(game("ps1", "Tekken 3 (Europe)", 0), null)); assertEquals(4, Players.devices(ps1, bomber, false, null).size)
        // The player's own choice always wins, and is remembered for that game.
        Store.settings.update { it.copy(multitap = mapOf(bomber.id to false, "Tekken 3 (Europe)" to true)) }
        assertFalse(Players.adapter(bomber, null)); assertTrue(Players.adapter(game("ps1", "Tekken 3 (Europe)", 0), null))
        assertEquals(4, Players.limit(Systems.N64, bomber, false)); assertEquals(1, Players.limit(Systems.GB, bomber, false)); assertEquals(2, Players.limit(Systems.ZX, bomber, false))
        assertEquals("port 1", uk.jj.torusretrotv.emu.Engines.options(ps1, true)["pcsx_rearmed_multitap"])
    }

    /** TRT-41 */
    @Test fun theLinkIsNeverLeftListening() {
        repeat(60) { Link.start(c); Link.stop() }
        assertFalse(Link.listening()); assertEquals(null, Link.url.value)
        repeat(20) { Link.stop(); Link.start(c) }
        assertTrue(Link.listening()); Link.stop(); assertFalse(Link.listening())
    }

    private fun seed(kids: Boolean, vararg games: Game) {
        Library.offline.value = emptySet()
        Library.store.set(LibraryData(listOf(Source("s", SourceKind.USB, "/x", "Stick")), games.toList()))
        Store.profiles.set(Profiles(listOf(Profile("p1", "Jon", kids = kids, kidsUnrated = true, recent = games.map { it.id }, favourites = games.map { it.id }))))
    }
    private fun show() { rule.setContent { RetroRoot() }; repeat(3) { rule.mainClock.advanceTimeBy(800); rule.waitForIdle(); Thread.sleep(150) }; rule.waitForIdle() }

    /** TRT-25 */
    @Test fun aKidsProfileCantMoveAGame() {
        seed(true, game("snes", "Kirby", 1)); Nav.go(Route.Game("Kirby")); show()
        rule.onNodeWithText("Play").assertExists(); rule.onNodeWithContentDescription("Change which system this game is for").assertDoesNotExist()
    }
    @Test fun aGrownUpCan() {
        seed(false, game("snes", "Kirby", 1)); Nav.go(Route.Game("Kirby")); show()
        rule.onNodeWithContentDescription("Change which system this game is for").assertExists()
    }

    /** TRT-12: whatever is in the lists, Home opens. */
    @Test fun homeOpensWithAGameListedTwice() {
        val g = game("snes", "Kirby", 1); seed(false, g, g.copy(location = "/y"))
        Store.profiles.set(Profiles(listOf(Profile("p1", "Jon", recent = listOf("Kirby", "Kirby"), favourites = listOf("Kirby", "Kirby")))))
        show(); assertTrue(rule.onAllNodesWithText("Kirby").fetchSemanticsNodes().isNotEmpty())
    }

    /** After a question is answered with Cancel, the remote is back where it was. */
    @Test fun aQuestionGivesTheRemoteBack() {
        seed(false, game("snes", "Kirby", 1)); Nav.go(Route.Game("Kirby")); show()
        rule.onNodeWithText("Play").assertExists()
        Confirm.show(Confirm.Ask("Sure?", "Really", "Yes") {}); rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        rule.onNodeWithText("Sure?").assertExists(); Confirm.ask = null; rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        rule.onNode(hasText("Play") and androidx.compose.ui.test.isFocused(), useUnmergedTree = false).assertExists()
    }

    /** Play becomes Resume once there's a saved place, and back again when the saves are deleted: the remote stays on it. */
    @Test fun theMainButtonKeepsTheRemote() {
        val g = game("snes", "Kirby", 1); seed(false, g); uk.jj.torusretrotv.emu.Saves.deleteGame(g); Nav.go(Route.Game("Kirby")); show()
        fun focused(t: String) { repeat(3) { rule.mainClock.advanceTimeBy(300); rule.waitForIdle(); Thread.sleep(80) }; rule.onNode(hasText(t) and androidx.compose.ui.test.isFocused()).assertExists() }
        focused("Play"); rule.onNodeWithText("Delete saves").assertDoesNotExist()
        uk.jj.torusretrotv.emu.Saves.resume(g).apply { parentFile!!.mkdirs(); writeText("x") }; uk.jj.torusretrotv.library.Covers.version.value++
        focused("Resume"); rule.onNodeWithText("Delete saves").assertExists()
        rule.runOnUiThread { uk.jj.torusretrotv.ui.Actions.deleteSaves(g) { uk.jj.torusretrotv.library.Covers.version.value++ } }; rule.mainClock.advanceTimeBy(300); rule.waitForIdle()
        focused("Cancel"); rule.runOnUiThread { val a = Confirm.ask!!; Confirm.ask = null; a.onYes() }; Thread.sleep(200)
        focused("Play"); assertFalse(uk.jj.torusretrotv.emu.Saves.hasResume(g))
    }

    @Test fun searchFindsTitlesFirst() {
        val s = Shown.of(listOf(game("snes", "Mario Paint", 1), game("snes", "Super Mario World", 1), game("snes", "Zoo", 1, "Mario Makers"), game("md", "Sonic (Europe)", 1), game("md", "Sonic (Japan)", 1)), RegionPref.EUROPE, Store.profile)
        assertEquals(listOf("Mario Paint", "Super Mario World", "Zoo"), s.search("mario").map { it.title }); assertEquals(emptyList<Game>(), s.search("  "))
        assertEquals(1, s.bySystem["md"]!!.size); assertEquals(2, s.versions("Sonic (Japan)").size); assertEquals("Sonic (Europe)", s.versions("Sonic (Japan)").first().fullName)
    }
}
