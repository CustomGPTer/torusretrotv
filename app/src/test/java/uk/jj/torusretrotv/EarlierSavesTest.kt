package uk.jj.torusretrotv

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jj.torusretrotv.emu.EarlierSaves
import uk.jj.torusretrotv.emu.Saves
import uk.jj.torusretrotv.library.Game
import java.io.File

/** In-game saves set aside by 1.0.5 and 1.0.6 come back, and nothing the player might want is ever written over. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class EarlierSavesTest {
    private val g = Game(id = "g1", system = "md", title = "T", fullName = "T", location = "/x/t.md", source = "s")
    private val a = byteArrayOf(1, 2, 3, 4, 5)
    private val b = byteArrayOf(9, 8, 7)
    private val blank = ByteArray(32768) { -1 }

    @Before fun clean() { Saves.dir(g).mkdirs(); Saves.dir(g).listFiles()?.forEach { it.delete() } }
    private fun aside(bytes: ByteArray, at: Long) = File(Saves.dir(g).apply { mkdirs() }, "game.srm.unreadable-$at").apply { writeBytes(bytes); setLastModified(at) }
    private fun now(bytes: ByteArray, at: Long = 9_000_000_000L) = Saves.sram(g).apply { writeBytes(bytes); setLastModified(at) }
    private fun names() = Saves.dir(g).list()!!.sorted()

    @Test fun nothingSetAsideChangesNothing() {
        now(a); assertEquals(EarlierSaves.Found.Nothing, EarlierSaves.check(g)); assertArrayEquals(a, Saves.sram(g).readBytes())
    }
    @Test fun aLoneSaveComesBack() {
        aside(a, 1_000_000_000L)
        assertEquals(EarlierSaves.Found.PutBack, EarlierSaves.check(g))
        assertArrayEquals(a, Saves.sram(g).readBytes()); assertEquals(listOf("game.srm"), names())
        assertEquals(1_000_000_000L, Saves.sram(g).lastModified())
    }
    @Test fun anEmptyNewerSaveIsReplaced() {
        aside(a, 1_000_000_000L); now(blank)
        assertEquals(EarlierSaves.Found.PutBack, EarlierSaves.check(g)); assertArrayEquals(a, Saves.sram(g).readBytes())
    }
    @Test fun sameAsNowIsNotAskedAbout() {
        aside(a + ByteArray(20) { -1 }, 1_000_000_000L); now(a)
        assertEquals(EarlierSaves.Found.Nothing, EarlierSaves.check(g)); assertEquals(listOf("game.srm"), names())
    }
    @Test fun twoDifferentSavesAreAskedAboutOnce() {
        aside(a, 1_000_000_000L); aside(blank, 2_000_000_000L); now(b)
        val ask = EarlierSaves.check(g) as EarlierSaves.Found.Ask
        assertEquals(listOf(true, false), ask.saves.map { it.current })
        assertTrue(EarlierSaves.use(g, ask.saves[1]))
        assertArrayEquals(a, Saves.sram(g).readBytes())
        assertEquals(EarlierSaves.Found.Nothing, EarlierSaves.check(g))
        // The other one is still there and can be swapped back.
        val all = EarlierSaves.all(g); assertEquals(2, all.size); assertTrue(EarlierSaves.any(g))
        assertTrue(EarlierSaves.use(g, all[1])); assertArrayEquals(b, Saves.sram(g).readBytes())
        assertEquals(2, EarlierSaves.all(g).size)
    }
    @Test fun keepingTheNewerOneKeepsTheOlderToo() {
        aside(a, 1_000_000_000L); now(b)
        val ask = EarlierSaves.check(g) as EarlierSaves.Found.Ask
        assertTrue(EarlierSaves.use(g, ask.saves[0])); assertArrayEquals(b, Saves.sram(g).readBytes())
        assertEquals(EarlierSaves.Found.Nothing, EarlierSaves.check(g)); assertTrue(EarlierSaves.any(g))
    }
    @Test fun aResumePointWithoutTheSaveIsAskedAbout() {
        aside(a, 1_000_000_000L); Saves.resume(g).writeBytes(ByteArray(5000) { 3 })
        assertTrue(EarlierSaves.check(g, resuming = true) is EarlierSaves.Found.Ask)
        assertFalse(Saves.sram(g).exists())
        Saves.resume(g).writeBytes(ByteArray(3000) { 3 } + a + ByteArray(1000))
        assertEquals(EarlierSaves.Found.PutBack, EarlierSaves.check(g, resuming = true))
    }
    @Test fun pickingAnotherSaveStopsTheResumePointPuttingTheOldOneBack() {
        aside(a, 1_000_000_000L); now(b); Saves.resume(g).writeBytes(ByteArray(10) { 1 })
        val ask = EarlierSaves.check(g) as EarlierSaves.Found.Ask
        EarlierSaves.use(g, ask.saves[1]); assertFalse(Saves.freshResume(g)); assertTrue(Saves.hasResume(g))
    }
    @Test fun otherSystemsAreLeftAlone() {
        val n = g.copy(id = "n1", system = "nes"); File(Saves.dir(n).apply { mkdirs() }, "game.srm.unreadable-5").writeBytes(a)
        assertEquals(EarlierSaves.Found.Nothing, EarlierSaves.check(n))
    }
}
