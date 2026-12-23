package uk.jj.torusretrotv

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jj.torusretrotv.emu.Content
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Smb
import uk.jj.torusretrotv.library.Source
import uk.jj.torusretrotv.library.SourceKind
import java.io.File
import java.net.Socket

/**
 * Network folders against a real SMB server on this machine (set SMB_TEST_HOST, default 127.0.0.1).
 * The share "games" allows guests; "private" needs user "tester" / "Secret123". Skipped when no server answers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class NetworkTest {
    private val host = System.getenv("SMB_TEST_HOST") ?: "127.0.0.1"
    private fun up() = runCatching { Socket(host, 445).close(); true }.getOrDefault(false)

    @Test fun addressesAndSignIn() {
        assumeTrue(up())
        assertEquals("smb://192.168.1.20/Games/Retro", Smb.normalise("\\\\192.168.1.20\\Games\\Retro"))
        assertEquals("smb://nas/roms", Smb.normalise("nas/roms/"))
        assertNull(Smb.normalise("justahost"))
        assertNull(Smb.check("smb://$host/games", "", ""))
        assertNull(Smb.check("smb://$host/private", "tester", "Secret123"))
        assertEquals("The name or password wasn't accepted.", Smb.check("smb://$host/private", "tester", "wrong"))
        assertEquals("There's no shared folder with that name.", Smb.check("smb://$host/nothere", "", ""))
        assertTrue(Smb.check("smb://$host/games/Missing", "", "")!!.contains("isn't on"))
    }

    @Test fun scansAndCopiesGames() {
        assumeTrue(up())
        val loc = "smb://$host/private"
        Smb.credentials = { l -> if (l.startsWith(loc)) "tester" to "Secret123" else null }
        val games = runBlocking { Scanner.scan(ApplicationProvider.getApplicationContext(), Source("n", SourceKind.NETWORK, loc, "NAS"), emptyMap()) {}!!.games }
        val by = games.associateBy { it.system }
        assertNotNull(by["nes"]); assertNotNull(by["snes"])
        // A zip read from its index only, named and fingerprinted.
        val md = by["md"]!!
        assertTrue(md.location.endsWith(".zip#Image Demo (World).md"))
        assertTrue(md.crc.length == 8)
        // Disc serials read over the network: PlayStation cue/bin and PSP compressed image.
        assertEquals("SLUS-00067", by["ps1"]!!.serial)
        assertEquals("ULES-00151", by["psp"]!!.serial)

        // Playing: copied to the TV once (with the cue sheet's track), zips unpacked.
        val c = Content(ApplicationProvider.getApplicationContext())
        var progressSeen = false
        c.progress = { _, _ -> progressSeen = true }
        val ps1 = File(c.path(by["ps1"]!!))
        assertTrue(ps1.name.endsWith(".cue") && File(ps1.parentFile, "Night Castle Raw.bin").length() > 0)
        val nes = File(c.path(by["nes"]!!))
        assertEquals(File("/srv/smbtest/games/HelloWorld.nes").takeIf { it.exists() }?.length() ?: nes.length(), nes.length())
        val mdFile = File(c.path(md))
        assertTrue(mdFile.name == "Image Demo (World).md" && mdFile.length() == 131072L)
        assertTrue(progressSeen)
    }

    /** Set SMB_RESTART to a shell command that restarts the test server to check the TV reconnects by itself. */
    @Test fun reconnectsAfterTheServerRestarts() {
        assumeTrue(up())
        val cmd = System.getenv("SMB_RESTART"); assumeTrue(cmd != null)
        val loc = "smb://$host/games"
        Smb.credentials = { null }
        assertTrue(Smb.reachable(loc))
        ProcessBuilder("sh", "-c", cmd).inheritIO().start().waitFor()
        var tries = 0; while (!up() && tries++ < 40) Thread.sleep(250)
        assertTrue(Smb.reachable(loc))
        assertTrue(Smb.size(Smb.parse("$loc/HelloWorld.nes")!!) > 0)
    }
}
