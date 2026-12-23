package uk.jj.torusretrotv

import org.junit.Assert.assertNull
import org.junit.Test
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game

/** The game screen runs in its own process, where covers may never have been set up: looking one up must not crash. */
class CoversNoInitTest {
    @Test fun lookupBeforeSetUpIsSafe() {
        val g = Game(id = "t", system = "nes", title = "Test", fullName = "Test (Europe)", location = "/x/Test.nes", source = "s")
        assertNull(Covers.local(g, Covers.Kind.BOX))
        assertNull(Covers.local(g, Covers.Kind.SNAP))
    }
}
