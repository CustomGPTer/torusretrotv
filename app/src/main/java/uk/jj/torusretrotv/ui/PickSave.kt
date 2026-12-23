package uk.jj.torusretrotv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import uk.jj.torusretrotv.emu.EarlierSaves
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.ui.theme.LocalPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The question "which in-game save do you want?", asked over the screen. */
object PickSave {
    data class Ask(val game: Game, val saves: List<EarlierSaves.Save>, val starting: Boolean, val onPicked: (EarlierSaves.Save) -> Unit)
    var ask by mutableStateOf<Ask?>(null)

    fun date(at: Long): String = SimpleDateFormat("EEEE d MMMM, HH:mm", Locale.UK).format(Date(at))
}

@Composable
fun PickSaveHost() {
    val pal = LocalPalette.current
    val a = PickSave.ask ?: return
    val first = remember(a) { FocusRequester() }
    LaunchedEffect(a) { delay(60); runCatching { first.requestFocus() } }
    androidx.activity.compose.BackHandler { PickSave.ask = null }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)).focusGroup(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(720.dp).clip(RoundedCornerShape(22.dp)).background(pal.cardHi).padding(36.dp)) {
            Text("Which in-game save do you want?", style = MaterialTheme.typography.headlineMedium, color = pal.text)
            Spacer(Modifier.height(10.dp))
            Text((if (a.starting) "An earlier version set some of this game's saves aside by mistake. They're back. " else "") +
                "Pick the one to play. The others are kept, and you can swap any time from the game's page.",
                style = MaterialTheme.typography.bodyLarge, color = pal.muted)
            Spacer(Modifier.height(22.dp))
            // Focus stays inside the question. The newest few are offered; more than that can't be told apart by date anyway.
            Column(Modifier.focusProperties { onExit = { cancelFocusChange() } }.focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                a.saves.take(5).forEachIndexed { i, s ->
                    OptionRow(PickSave.date(s.at), if (s.current) "In use now" else Fmt.ago(s.at), { PickSave.ask = null; a.onPicked(s) },
                        requester = if (i == 0) first else null, compact = true)
                }
            }
        }
    }
}
