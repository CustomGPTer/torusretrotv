package uk.jj.torusretrotv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jj.torusretrotv.core.AppTheme
import uk.jj.torusretrotv.ui.theme.RetroTheme

/** A TV set to a language that's written from the right: the pages are laid out by hand from the left, so they stay that way round. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class, qualifiers = "ar-rEG-ldrtl-w960dp-h540dp-land-television-xhdpi")
class RightToLeftTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun thePagesStayTheRightWayRound() {
        val seen = mutableStateOf<LayoutDirection?>(null); val tv = mutableStateOf<LayoutDirection?>(null)
        rule.setContent { tv.value = LocalLayoutDirection.current; RetroTheme(AppTheme.MIDNIGHT, false) { seen.value = LocalLayoutDirection.current } }
        rule.waitForIdle(); assertEquals("the TV itself runs from the right", LayoutDirection.Rtl, tv.value); assertEquals("the game doesn't", LayoutDirection.Ltr, seen.value)
    }
}
