package uk.jj.torusretrotv

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jj.torusretrotv.emu.Content
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Source
import uk.jj.torusretrotv.library.SourceKind
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A PlayStation disc zipped as tracks plus cue sheet: listed as a PlayStation game and unpacked whole. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class ZipDiscTest {
    @Test fun zippedCueSheetBringsItsTracks() {
        val dir = File(System.getProperty("java.io.tmpdir"), "trtv-zipdisc-${System.nanoTime()}").apply { mkdirs() }
        val res = javaClass.classLoader!!
        val bin = res.getResourceAsStream("discs/Night Castle Raw.bin")!!.readBytes()
        val cue = res.getResourceAsStream("discs/Night Castle Raw.cue")!!.readBytes()
        ZipOutputStream(File(dir, "Night Castle Zipped.zip").outputStream()).use { z ->
            // Track first, as many zips have it: the cue sheet must still be the one chosen.
            z.putNextEntry(ZipEntry("Night Castle Raw.bin")); z.write(bin); z.closeEntry()
            z.putNextEntry(ZipEntry("Night Castle Raw.cue")); z.write(cue); z.closeEntry()
        }
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        val games = runBlocking { Scanner.scan(c, Source("z", SourceKind.USB, dir.absolutePath, "Zip"), emptyMap()) {}!!.games }
        val g = games.single()
        assertEquals("ps1", g.system)
        assertTrue(g.location.endsWith("#Night Castle Raw.cue"))
        val path = File(Content(c).path(g))
        assertEquals("Night Castle Raw.cue", path.name)
        val track = File(path.parentFile, "Night Castle Raw.bin")
        assertTrue(track.isFile && track.length() == bin.size.toLong())
    }

    @Test fun sevenZipGamesAreListedAndUnpacked() {
        val dir = File(System.getProperty("java.io.tmpdir"), "trtv-7z-${System.nanoTime()}").apply { mkdirs() }
        val rom = javaClass.classLoader!!.getResourceAsStream("discs/Sonic The Hedgehog 2 (World).bin")!!.readBytes()
        org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(File(dir, "Blue Hedgehog.7z")).use { z ->
            val e = z.createArchiveEntry(File("x"), "Blue Hedgehog (World).md"); e.size = rom.size.toLong()
            z.putArchiveEntry(e); z.write(rom); z.closeArchiveEntry()
        }
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        val g = runBlocking { Scanner.scan(c, Source("s", SourceKind.USB, dir.absolutePath, "7z"), emptyMap()) {}!!.games }.single()
        assertEquals("md", g.system)
        assertEquals(8, g.crc.length)
        val out = File(Content(c).path(g))
        assertEquals("Blue Hedgehog (World).md", out.name)
        assertTrue(out.readBytes().contentEquals(rom))
    }
}
