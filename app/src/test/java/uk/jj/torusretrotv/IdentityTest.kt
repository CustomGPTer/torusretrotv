package uk.jj.torusretrotv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jj.torusretrotv.core.Profile
import uk.jj.torusretrotv.core.Profiles
import uk.jj.torusretrotv.core.Settings
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Content
import uk.jj.torusretrotv.emu.PlayLog
import uk.jj.torusretrotv.emu.Saves
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.LibraryData
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Source
import uk.jj.torusretrotv.library.SourceKind
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A game keeps its saves, favourites and history whatever happens to its place in the library, and nothing that isn't a game gets in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class IdentityTest {
    private val c get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var dir: File
    private val src get() = Source("s1", SourceKind.USB, dir.absolutePath, "Stick")

    @Before fun fresh() {
        dir = File(System.getProperty("java.io.tmpdir"), "trtv-id-${System.nanoTime()}").apply { mkdirs() }
        Store.settings.set(Settings()); Store.profiles.set(Profiles(listOf(Profile("p1", "Jon"))))
        Library.store.set(LibraryData(listOf(src)))
        File(c.cacheDir, "scan").deleteRecursively()
    }

    private fun scan(complete: Boolean = true): List<Game> {
        val r = runBlocking { Scanner.scan(c, src, Library.data.value.systemOverrides) {} }!!
        Library.replaceGames("s1", r.games, 1, complete = complete && r.complete)
        return Library.data.value.games
    }
    private fun save(g: Game, what: String = "x") = Saves.resume(g).apply { parentFile!!.mkdirs(); writeText(what) }
    private fun rom(seed: Int, n: Int = 4096) = ByteArray(n) { ((it * 31 + seed) % 251).toByte() }
    private fun zip(name: String, entry: String, data: ByteArray) = ZipOutputStream(File(dir, name).outputStream()).use { z -> z.putNextEntry(ZipEntry(entry)); z.write(data); z.closeEntry() }

    /** TRT-09 */
    @Test fun aGamePlacedByHandKeepsItsSavesAtTheNextScan() {
        File(dir, "odd.bin").writeBytes(rom(1))
        val u = scan().single(); assertEquals(Scanner.UNSORTED, u.system)
        val id = Library.setSystem(u.id, "md")!!
        val g = Library.game(id)!!; save(g); Store.toggleFavourite(id); Store.markPlayed(id, 60)
        val after = scan().single()
        assertEquals("md", after.system); assertEquals(8, after.crc.length)
        assertTrue(Saves.hasResume(after)); assertTrue(after.id in Store.profile.favourites); assertEquals(60L, Store.profile.playSeconds[after.id])
        assertEquals(g.added, after.added)
        // And it stays that way.
        assertEquals(after.id, scan().single().id)
    }

    /** TRT-12: two copies of one unknown game, placed in either order, never share an identity and keep their own saves. */
    @Test fun twoCopiesPlacedByHandStayTwoGames() {
        for (order in listOf(listOf("a.zip", "b.zip"), listOf("b.zip", "a.zip"))) {
            fresh(); zip("a.zip", "odd.bin", rom(2)); zip("b.zip", "odd.bin", rom(2))
            scan()
            for (name in order) { val u = Library.data.value.games.first { name in it.location }; save(Library.game(Library.setSystem(u.id, "md")!!)!!, name) }
            assertEquals(2, Library.data.value.games.map { it.id }.toSet().size)
            for (i in 1..2) {
                for (g in Library.data.value.games) assertEquals(g.location.substringAfterLast('/').substringBefore('#'), Saves.resume(g).readText())
                scan(); assertEquals(2, Library.data.value.games.map { it.id }.toSet().size)
            }
        }
    }

    /** TRT-12: two that turn out to be one game are listed once, with their playing time added up. */
    @Test fun mergedHistoryListsAGameOnce() {
        val p = Profile("p1", "Jon", favourites = listOf("a", "b", "c"), recent = listOf("b", "a"), playSeconds = mapOf("a" to 5, "b" to 7, "c" to 1), lastPlayed = mapOf("a" to 10, "b" to 20), approved = listOf("a", "b"))
        val m = p.reId(mapOf("a" to "b"))
        assertEquals(listOf("b", "c"), m.favourites); assertEquals(listOf("b"), m.recent); assertEquals(listOf("b"), m.approved)
        assertEquals(mapOf("b" to 12L, "c" to 1L), m.playSeconds); assertEquals(20L, m.lastPlayed["b"])
        assertEquals(listOf("x"), p.copy(recent = listOf("x", "x")).tidy().recent)
    }

    /** A replaced file isn't the old game, so it doesn't take over its saves. */
    @Test fun aDifferentGameInTheSameFileStartsClean() {
        val f = File(dir, "Some Game.sfc"); f.writeBytes(rom(3)); f.setLastModified(1_000_000_000_000)
        val a = scan().single(); save(a)
        f.writeBytes(rom(4)); f.setLastModified(1_000_000_100_000)
        val b = scan().single()
        assertNotEquals(a.id, b.id); assertFalse(Saves.hasResume(b)); assertTrue(Saves.hasResume(a))
    }

    /** A partial scan never lists a game twice, even when its identity changed. */
    @Test fun aPartialScanKeepsOneEntryPerFile() {
        File(dir, "odd.bin").writeBytes(rom(5)); Library.setSystem(scan().single().id, "md")
        assertEquals(1, scan(complete = false).size)
    }

    /** TRT-08 and the address change: whatever the folder is called, its games are the same ones. */
    @Test fun aNetworkFolderKeepsItsGames() {
        val old = "smb://nas/Games"; val s = Source("net1", SourceKind.NETWORK, old, "Games on nas", user = "jon", secret = "x")
        val byCrc = Game(id = Scanner.idFor("net1", "snes", "ABCD1234", "$old/a.sfc"), system = "snes", title = "A", fullName = "A", crc = "ABCD1234", location = "$old/a.sfc", source = "net1")
        val byPlace = Game(id = Scanner.idFor("net1", "ps1", "", "$old/PS/b.chd"), system = "ps1", title = "B", fullName = "B", location = "$old/PS/b.chd", discs = listOf("$old/PS/b.chd", "$old/PS/c.chd"), source = "net1")
        val copy = Game(id = Scanner.copyId("net1", "$old/z.sfc"), system = "snes", title = "Z", fullName = "Z", crc = "ABCD1234", location = "$old/z.sfc", source = "net1")
        Library.store.set(LibraryData(listOf(s), listOf(byCrc, byPlace, copy), systemOverrides = mapOf("$old/a.sfc" to "snes"), sourceIds = mapOf(old to "net1")))
        for (g in listOf(byCrc, byPlace, copy)) save(g, g.title)
        Store.toggleFavourite(byPlace.id)

        Library.moveSource("net1", "smb://192.168.1.9/Media/Games", "Games on 192.168.1.9", "amy", "y")
        val now = Library.data.value.games
        assertEquals(listOf("smb://192.168.1.9/Media/Games/a.sfc", "smb://192.168.1.9/Media/Games/PS/b.chd", "smb://192.168.1.9/Media/Games/z.sfc"), now.map { it.location })
        for (g in now) assertEquals(g.title, Saves.resume(g).readText())
        assertEquals(listOf(now[1].id), Store.profile.favourites)
        // The identities are exactly the ones the next scan will work out.
        assertEquals(Scanner.idFor("net1", "ps1", "", now[1].location), now[1].id); assertEquals(byCrc.id, now[0].id); assertEquals(Scanner.copyId("net1", now[2].location), now[2].id)
        assertEquals("snes", Library.data.value.systemOverrides["smb://192.168.1.9/Media/Games/a.sfc"]); assertTrue(now[1].discs.all { it.startsWith("smb://192.168.1.9/") })

        // Taken out and added again, with other capitals: the same folder. The address it used to have is free for another.
        Library.removeSource("net1")
        assertEquals("net1", Library.knownSourceId("smb://192.168.1.9/media/GAMES")); assertNull(Library.knownSourceId(old))
        Library.addSource(Source("net1", SourceKind.NETWORK, "smb://192.168.1.9/media/GAMES", "Games"))
        assertNull("never an identity that's in use", Library.knownSourceId("smb://192.168.1.9/Media/Games"))
    }

    /** TRT-14: a file that hasn't changed isn't read again. */
    @Test fun unchangedFilesAreNotReadAgain() {
        val f = File(dir, "Some Game.sfc"); f.writeBytes(rom(6)); f.setLastModified(1_000_000_000_000)
        val crc = scan().single().crc
        f.writeBytes(rom(7)); f.setLastModified(1_000_000_000_000)   // same size and date: taken as the same file, so it can't have been read
        assertEquals(crc, scan().single().crc)
        f.setLastModified(1_000_000_005_000)
        assertNotEquals(crc, scan().single().crc)
    }

    /** TRT-21 */
    @Test fun ordinaryFilesAreNotGames() {
        File(dir, "README.md").writeText("# Read me\n\nThis is a page of notes, with accents: café.\n")
        File(dir, "notes.MD").writeText("x"); File(dir, "setup.exe").writeBytes("MZ".toByteArray() + rom(1)); File(dir, "photos.img").writeBytes(rom(2, 200_000))
        File(dir, "Empty Game (USA).sfc").writeBytes(ByteArray(0)); File(dir, "music.m3u").writeText("#EXTM3U\nsong one.mp3\nsong two.mp3\n")
        assertEquals(emptyList<String>(), scan().map { it.fileName })
        // The real things still are.
        File(dir, "homebrew.md").writeBytes(rom(8)); File(dir, "demo.exe").writeBytes("PS-X EXE".toByteArray() + ByteArray(2048))
        zip("pack.zip", "readme.md", "Thanks for playing\n".toByteArray())
        ZipOutputStream(File(dir, "both.zip").outputStream()).use { z ->
            z.putNextEntry(ZipEntry("README.md")); z.write("Notes\n".toByteArray()); z.closeEntry(); z.putNextEntry(ZipEntry("Inside (USA).sfc")); z.write(rom(9)); z.closeEntry() }
        assertEquals(setOf("homebrew.md" to "md", "demo.exe" to "ps1", "Inside (USA).sfc" to "snes"), scan().map { it.fileName to it.system }.toSet())
    }

    /** TRT-27, TRT-05, TRT-28 */
    @Test fun zippedGamesUnpackWhateverTheyAreCalled() {
        assertEquals("/d/a.zip", Scanner.fileOf("/d/a.zip#x #1.sfc")); assertEquals("/d/b #2.zip", Scanner.fileOf("/d/b #2.zip#x.sfc"))
        assertEquals("/d/c.7Z", Scanner.fileOf("/d/c.7Z#x#y.nes")); assertEquals("/d/d #1.sfc", Scanner.fileOf("/d/d #1.sfc"))
        zip("Pack.zip", "Game #1.sfc", rom(10))
        val one = scan().single(); val out = File(Content(c).path(one))
        assertEquals("Game #1.sfc", out.name); assertTrue(out.readBytes().contentEquals(rom(10)))

        for (i in 1..3) zip("Tale (Disk $i).zip", "Tale (Disk $i).adf", rom(20 + i, 901_120))
        val tale = scan().first { it.system == "amiga" }; assertEquals(3, tale.discs.size)
        val list = File(Content(c).path(tale)).readLines()
        assertEquals(3, list.size)
        list.forEachIndexed { i, p -> assertTrue("$p is there", File(p).isFile); assertTrue(File(p).readBytes().contentEquals(rom(21 + i, 901_120))) }
        // Playing it counts as using it, so it's not the first to be cleared.
        val top = File(c.cacheDir, "run/${tale.id}"); top.setLastModified(1_000_000_000_000); Content(c).path(tale)
        assertTrue(top.lastModified() > 1_000_000_000_000)
    }

    /** TRT-13, TRT-20 and deleting one game's saves. */
    @Test fun savesAreTidiedAndDeletedOnlyWhereAsked() {
        val g = Game(id = "g1", system = "psp", title = "T", fullName = "T", location = "/x", source = "s1"); val other = g.copy(id = "g2")
        assertFalse(Saves.hasResume(g)); assertFalse("asking about a game leaves nothing behind", Saves.dir(g).exists())
        save(g); save(other)
        val d = Saves.dir(g)
        for (n in listOf("recover.state", "recover.state.prev", "game.srm", "game.srm.unreadable-1", "game.srm.earlier-2", "slot1.state", "resume.state.prev") + (1..5).map { "resume.state.unreadable-$it" }) File(d, n).writeText("x")
        Saves.tidy(g)
        assertEquals(setOf("resume.state", "resume.state.prev", "game.srm", "game.srm.unreadable-1", "game.srm.earlier-2", "slot1.state", "resume.state.unreadable-4", "resume.state.unreadable-5"), d.list()!!.toSet())
        assertTrue(Saves.any(g)); assertTrue(Saves.deleteGame(g)); assertFalse(Saves.any(g)); assertTrue(Saves.hasResume(other))
    }

    /** TRT-03: what was played reaches the library however the game ended, once. */
    @Test fun playingIsCountedOnce() {
        PlayLog.add(c, PlayLog.Play("p1", "g1", 30, 1000)); PlayLog.add(c, PlayLog.Play("p1", "g1", 12, 2000)); PlayLog.add(c, PlayLog.Play("p2", "g2", 0, 3000))
        val plays = PlayLog.take(c); assertEquals(3, plays.size); assertEquals(emptyList<PlayLog.Play>(), PlayLog.take(c))
        plays.forEach { Store.markPlayed(it.game, it.seconds, it.profile, it.at) }
        assertEquals(42L, Store.profile.playSeconds["g1"]); assertEquals(listOf("g1"), Store.profile.recent); assertEquals(2000L, Store.profile.lastPlayed["g1"])
    }
}
