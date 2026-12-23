package uk.jj.torusretrotv

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jj.torusretrotv.core.RegionPref
import uk.jj.torusretrotv.library.BiosFiles
import uk.jj.torusretrotv.library.GameDb
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Source
import uk.jj.torusretrotv.library.SourceKind
import uk.jj.torusretrotv.library.Titles
import java.io.File

/** The scanner against small original files: system detection, disc serials, zips, playlists, multi-disc and firmware. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class ScannerTest {
    private lateinit var dir: File

    @Before fun copy() {
        dir = File(System.getProperty("java.io.tmpdir"), "trtv-scan-${System.nanoTime()}").apply { mkdirs() }
        val names = listOf("Long Story (Europe) (Disc 1).iso", "Long Story (Europe) (Disc 2).iso", "Night Castle Raw.bin", "Night Castle Raw.cue",
            "Night Castle.iso", "Pocket City.cso", "Pocket City.iso", "Sonic The Hedgehog 2 (World).bin", "mystery.iso", "smb3.zip", "scph5501.bin")
        val sub = File(dir, "Games/Mixed").apply { mkdirs() }
        for (n in names) javaClass.classLoader!!.getResourceAsStream("discs/$n")!!.use { i -> File(sub, n).outputStream().use { i.copyTo(it) } }
        // Firmware is only accepted at its real size (512 KB for PlayStation); a cut-off copy is set aside.
        java.io.RandomAccessFile(File(sub, "scph5501.bin"), "rw").use { it.setLength(524288) }
        File(sub, "scph1001.bin").writeBytes(ByteArray(1000))
    }

    private fun scan() = runBlocking {
        Scanner.scan(ApplicationProvider.getApplicationContext(), Source("t", SourceKind.USB, dir.absolutePath, "Test"), emptyMap()) {}!!.games
    }

    @Test fun findsEverySystemAndNamesGames() {
        val games = scan()
        val by = games.groupBy { it.system }
        // PlayStation: plain ISO and the cue sheet (its .bin is not a game of its own) both read the serial SLUS-00067.
        val ps1 = by["ps1"]!!
        assertEquals(2 + 1, ps1.size) // Night Castle x2, Long Story (merged)
        assertTrue(ps1.count { it.serial == "SLUS-00067" } == 2)
        assertTrue(ps1.all { it.serial != "SLUS-00067" || it.title.startsWith("Castlevania") })
        assertFalse(games.any { it.fileName == "Night Castle Raw.bin" })
        // Multi-disc games become one entry, discs in order.
        val story = ps1.first { it.title.startsWith("Long Story") }
        assertEquals(2, story.discs.size)
        assertTrue(story.discs[0].contains("Disc 1") && story.discs[1].contains("Disc 2"))
        // PSP: ISO and compressed CSO both read the disc ID.
        val psp = by["psp"]!!
        assertEquals(2, psp.size)
        assertTrue(psp.all { it.serial == "ULES-00151" && it.title.startsWith("Grand Theft Auto") })
        // A .bin with the Sega header is a Mega Drive game, named from the catalogue by its file name.
        val md = by["md"]!!.single()
        assertEquals("Sonic The Hedgehog 2", md.title)
        assertEquals("1992", md.year)
        // Zipped NES game found inside the zip.
        val nes = by["nes"]!!.single()
        assertTrue(nes.location.endsWith("#Super Mario Bros. 3 (USA).nes"))
        assertEquals("Super Mario Bros. 3", nes.title)
        // An ISO that is neither PlayStation nor PSP waits in Unsorted.
        assertEquals("mystery.iso", by[Scanner.UNSORTED]!!.single().fileName)
        // Firmware is collected, not listed.
        assertFalse(games.any { it.fileName.startsWith("scph") })
        assertTrue(File(BiosFiles.systemDir(), "scph5501.bin").exists())
        assertFalse(File(BiosFiles.systemDir(), "scph1001.bin").exists())
    }

    @Test fun versionsGroupByRegionPreference() {
        val a = scan().first { it.system == "md" }
        val eu = a.copy(id = "eu", fullName = "Sonic The Hedgehog 2 (Europe)", region = "Europe")
        val us = a.copy(id = "us", fullName = "Sonic The Hedgehog 2 (USA)", region = "USA")
        val t = Library.titles(listOf(us, eu, a), RegionPref.EUROPE).single()
        assertEquals("eu", t.main.id)
        assertEquals(3, t.versions.size)
        assertEquals("us", Library.titles(listOf(us, eu), RegionPref.USA).single().main.id)
    }

    @Test fun titleClean() {
        assertEquals("The Legend of Zelda", Titles.clean("Legend of Zelda, The (Europe) (Rev 1)"))
        assertEquals("Super Mario World", Titles.clean("Super Mario World (USA).sfc"))
        assertEquals("Europe", Titles.region("Mega Man 2 (Europe)"))
        assertEquals("SLUS-00594", GameDb.normSerial("SLUS_005.94"))
        assertNotNull(GameDb.bySerial("ps1", "SLUS-00067"))
    }
}
