package uk.jj.torusretrotv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import uk.jj.torusretrotv.ui.theme.LocalPalette

/** A short message that slides up from the bottom and goes by itself. */
object Toast {
    data class Msg(val text: String, val id: Long = System.nanoTime())
    val current = MutableStateFlow<Msg?>(null)
    fun show(text: String) { current.value = Msg(text) }
}

/** A yes/no question over the screen. */
object Confirm {
    data class Ask(val title: String, val body: String, val yes: String, val no: String = "Cancel", val danger: Boolean = false, val onYes: () -> Unit)
    var ask by mutableStateOf<Ask?>(null)
    fun show(a: Ask) { ask = a }
}

@Composable
fun BoxScope.ToastHost() {
    val pal = LocalPalette.current
    val msg by Toast.current.collectAsState()
    var shown by remember { mutableStateOf<Toast.Msg?>(null) }
    LaunchedEffect(msg) { val m = msg ?: return@LaunchedEffect; shown = m; delay(2600); if (shown == m) shown = null }
    AnimatedVisibility(shown != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp),
        enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
        Box(Modifier.shadow(24.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp)).background(pal.cardTop).padding(horizontal = 28.dp, vertical = 14.dp)) {
            Text(shown?.text ?: "", color = pal.text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 720.dp))
        }
    }
}

@Composable
fun ConfirmHost() {
    val pal = LocalPalette.current
    val a = Confirm.ask ?: return
    val yes = remember(a) { FocusRequester() }
    LaunchedEffect(a) { delay(60); runCatching { yes.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(620.dp).clip(RoundedCornerShape(22.dp)).background(pal.cardHi).padding(36.dp)) {
            Text(a.title, style = MaterialTheme.typography.headlineMedium, color = pal.text)
            Spacer(Modifier.height(10.dp))
            Text(a.body, style = MaterialTheme.typography.bodyLarge, color = pal.muted)
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PillButton(a.yes, null, { Confirm.ask = null; a.onYes() }, primary = true, requester = yes)
                PillButton(a.no, null, { Confirm.ask = null })
            }
        }
    }
}
