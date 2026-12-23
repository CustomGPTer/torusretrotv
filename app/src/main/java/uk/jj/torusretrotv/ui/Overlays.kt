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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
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
    val no = remember(a) { FocusRequester() }
    // For anything that can't be undone, Cancel is chosen to begin with, so a stray press of OK doesn't remove anything.
    LaunchedEffect(a) { delay(60); runCatching { (if (a.danger) no else yes).requestFocus() } }
    androidx.activity.compose.BackHandler { Confirm.ask = null }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)).focusGroup(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(620.dp).clip(RoundedCornerShape(22.dp)).background(pal.cardHi).padding(36.dp)) {
            Text(a.title, style = MaterialTheme.typography.headlineMedium, color = pal.text)
            Spacer(Modifier.height(10.dp))
            Text(a.body, style = MaterialTheme.typography.bodyLarge, color = pal.muted)
            Spacer(Modifier.height(28.dp))
            // Focus stays inside the question: the arrows can't wander onto the screen underneath.
            Row(Modifier.focusProperties { onExit = { cancelFocusChange() } }.focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (a.danger) {
                    PillButton(a.no, null, { Confirm.ask = null }, primary = true, requester = no)
                    PillButton(a.yes, null, { Confirm.ask = null; a.onYes() }, requester = yes)
                } else {
                    PillButton(a.yes, null, { Confirm.ask = null; a.onYes() }, primary = true, requester = yes)
                    PillButton(a.no, null, { Confirm.ask = null }, requester = no)
                }
            }
        }
    }
}

/**
 * The parent PIN. When one is set, a Kids profile can't switch to another profile or change profiles without it.
 * Stored only as a hash.
 */
object Parent {
    var asking by mutableStateOf<PinAsk?>(null)
    data class PinAsk(val title: String, val onPin: (String) -> Boolean)

    fun hash(pin: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(("torusretrotv|" + pin).toByteArray()).joinToString("") { "%02x".format(it) }

    /** Runs [action] straight away, or after the PIN when the current profile is a Kids one and a PIN is set. */
    fun check(action: () -> Unit) {
        val pin = uk.jj.torusretrotv.core.Store.settings.value.parentPin
        if (!uk.jj.torusretrotv.core.Store.profile.kids || pin.isBlank()) { action(); return }
        asking = PinAsk("Enter the parent PIN") { entered -> if (hash(entered) == pin) { action(); true } else false }
    }
}

/** A four-digit PIN pad for the remote. */
@Composable
fun PinHost() {
    val pal = LocalPalette.current
    val a = Parent.asking ?: return
    var digits by remember(a) { mutableStateOf("") }
    var wrong by remember(a) { mutableStateOf(false) }
    val first = remember(a) { FocusRequester() }
    LaunchedEffect(a) { delay(60); runCatching { first.requestFocus() } }
    androidx.activity.compose.BackHandler { Parent.asking = null }
    fun press(d: String) {
        if (digits.length >= 4) return
        digits += d
        if (digits.length == 4) { if (a.onPin(digits)) Parent.asking = null else { wrong = true; digits = "" } }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)).focusGroup(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(460.dp).clip(RoundedCornerShape(22.dp)).background(pal.cardHi).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(a.title, style = MaterialTheme.typography.headlineSmall, color = pal.text)
            Spacer(Modifier.height(12.dp))
            Text(if (wrong) "That wasn't right. Try again." else "●".repeat(digits.length) + "○".repeat(4 - digits.length),
                style = MaterialTheme.typography.headlineMedium, color = if (wrong) pal.warn else pal.text)
            Spacer(Modifier.height(18.dp))
            Column(Modifier.focusProperties { onExit = { cancelFocusChange() } }.focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "⌫")).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { k ->
                            if (k.isEmpty()) Spacer(Modifier.size(72.dp))
                            else TvSurface({ if (k == "⌫") digits = digits.dropLast(1) else { wrong = false; press(k) } }, Modifier.size(72.dp), shape = RoundedCornerShape(14.dp),
                                color = pal.card, focusColor = Color.White, scale = 1.08f, glow = false, requester = if (k == "1") first else null, label = if (k == "⌫") "Delete" else k) { f ->
                                Text(k, color = if (f) Color(0xFF0A0C14) else pal.text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.align(Alignment.Center))
                            }
                        }
                    }
                }
            }
        }
    }
}
