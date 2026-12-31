package uk.jj.torusretrotv.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.jj.torusretrotv.core.Sound
import uk.jj.torusretrotv.ui.theme.LocalLightMotion
import uk.jj.torusretrotv.ui.theme.LocalPalette

/** Keeps a focused item at least [leadPx] in from the start and [trailPx] from the end, scrolling as little as possible. */
@OptIn(ExperimentalFoundationApi::class)
fun edgeSpec(leadPx: Float, trailPx: Float) = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = offset + size
        return when {
            offset < leadPx -> offset - leadPx
            end > containerSize - trailPx -> minOf(end - (containerSize - trailPx), offset - leadPx)
            else -> 0f
        }
    }
}

/** Moves the focused item to a fixed line, the way TV home screens glide. */
@OptIn(ExperimentalFoundationApi::class)
fun pivotSpec(leadPx: Float) = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - leadPx
}

/**
 * Everything selectable goes through this: it grows a little, lights its edge and glows when the
 * remote lands on it, with a quiet tick. OK selects; holding OK (or Menu) opens options.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLong: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(14.dp),
    scale: Float = 1.07f,
    color: Color = Color.Transparent,
    focusColor: Color? = null,
    glowColor: Color? = null,
    border: Boolean = true,
    glow: Boolean = true,
    sheen: Boolean = false,
    sound: Boolean = true,
    requester: FocusRequester? = null,
    onFocus: ((Boolean) -> Unit)? = null,
    onKey: ((Key) -> Boolean)? = null,
    canFocus: Boolean = true,
    /** What a screen reader says for it (icon-only buttons need one). */
    label: String? = null,
    /** On/off controls: their current state, for screen readers. */
    toggled: Boolean? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val pal = LocalPalette.current
    val light = LocalLightMotion.current
    var focused by remember { mutableStateOf(false) }
    var longFired by remember { mutableStateOf(false) }
    /** OK only counts when this control saw it go down: a release left over from another screen does nothing. */
    var pressed by remember { mutableStateOf(false) }
    val s by animateFloatAsState(if (focused) scale else 1f, if (light) tween(90) else spring(dampingRatio = 0.6f, stiffness = 420f), label = "scale")
    val sheenPos = remember { Animatable(-1f) }
    val g = glowColor ?: pal.glow
    LaunchedEffect(focused) {
        if (focused && sheen && !light) { sheenPos.snapTo(-0.4f); sheenPos.animateTo(1.4f, tween(800, easing = FastOutSlowInEasing)) }
    }
    Box(
        modifier
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged {
                if (focused != it.isFocused) {
                    focused = it.isFocused
                    if (!it.isFocused) { pressed = false; longFired = false }
                    if (it.isFocused && sound) Sound.play(Sound.Fx.MOVE)
                    onFocus?.invoke(it.isFocused)
                }
            }
            .onKeyEvent { e ->
                if (onKey != null && e.type == KeyEventType.KeyDown && onKey(e.key)) return@onKeyEvent true
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.ButtonA -> {
                        if (e.type == KeyEventType.KeyDown) {
                            if (e.nativeKeyEvent.repeatCount == 0) { pressed = true; longFired = false }
                            else if (pressed && onLong != null && !longFired) { longFired = true; onLong() }
                        } else if (e.type == KeyEventType.KeyUp) {
                            val mine = pressed && !e.nativeKeyEvent.isCanceled
                            pressed = false
                            if (mine && !longFired) { if (sound) Sound.play(Sound.Fx.SELECT); onClick() }
                            longFired = false
                        }
                        true
                    }
                    Key.Menu, Key.ButtonY -> { if (e.type == KeyEventType.KeyUp && onLong != null) onLong(); onLong != null }
                    else -> false
                }
            }
            .focusProperties { this.canFocus = canFocus }
            .semantics(mergeDescendants = true) {
                role = if (toggled != null) Role.Switch else Role.Button
                if (label != null) contentDescription = label
                if (toggled != null) { toggleableState = androidx.compose.ui.state.ToggleableState(toggled); stateDescription = if (toggled) "On" else "Off" }
                onClick(label = label) { onClick(); true }
                if (onLong != null) onLongClick(label = "Options") { onLong(); true }
            }
            .focusable()
            .pointerInput(onClick, onLong) { detectTapGestures(onTap = { onClick() }, onLongPress = { onLong?.invoke() }) }
            .graphicsLayer { scaleX = s; scaleY = s }
            .then(if (focused && glow && !light) Modifier.shadow(26.dp, shape, ambientColor = g, spotColor = g) else Modifier)
            .clip(shape)
            .background(if (focused && focusColor != null) focusColor else color)
            .then(if (border) Modifier.border(BorderStroke(if (focused) 3.dp else 0.dp, if (focused) Color.White.copy(alpha = 0.92f) else Color.Transparent), shape) else Modifier)
            .drawWithContent {
                drawContent()
                val p = sheenPos.value
                if (focused && p > -0.4f && p < 1.4f) {
                    val x = size.width * p
                    drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.24f), Color.Transparent),
                        start = Offset(x - size.width * 0.25f, 0f), end = Offset(x + size.width * 0.25f, size.height)))
                }
            },
    ) { content(focused) }
}

/** A rounded button with an icon, used for Play, Resume and friends. [primary] buttons are filled. */
@Composable
fun PillButton(
    text: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    requester: FocusRequester? = null,
    onFocus: ((Boolean) -> Unit)? = null,
    enabled: Boolean = true,
) {
    val pal = LocalPalette.current
    TvSurface(onClick = { if (enabled) onClick() }, modifier = modifier.height(52.dp), shape = RoundedCornerShape(26.dp), scale = 1.06f, label = text,
        color = if (primary) Color.White.copy(alpha = 0.95f) else Color.White.copy(alpha = 0.12f),
        focusColor = if (primary) Color.White else Color.White.copy(alpha = 0.95f), requester = requester, onFocus = onFocus, glowColor = Color.White.copy(alpha = 0.5f)) { f ->
        val fg = if (primary || f) Color(0xFF0A0C14) else pal.text.copy(alpha = if (enabled) 1f else 0.4f)
        Row(Modifier.fillMaxHeight().padding(horizontal = 28.dp).align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(24.dp)); Spacer(Modifier.width(10.dp)) }
            Text(text, color = fg, style = MaterialTheme.typography.labelLarge, fontSize = 17.sp, maxLines = 1)
        }
    }
}

/** A round icon-only button. */
@Composable
fun RoundButton(icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, active: Boolean = false, requester: FocusRequester? = null, size: Dp = 52.dp, label: String? = null) {
    val pal = LocalPalette.current
    TvSurface(onClick, modifier.size(size), shape = CircleShape, scale = 1.1f, color = Color.White.copy(alpha = 0.12f), focusColor = Color.White,
        requester = requester, glowColor = Color.White.copy(alpha = 0.5f), label = label) { f ->
        Icon(icon, null, tint = if (f) Color(0xFF0A0C14) else if (active) pal.accent2 else pal.text, modifier = Modifier.align(Alignment.Center).size(size * 0.46f))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, extra: String = "", trailing: @Composable RowScope.() -> Unit = {}) {
    val pal = LocalPalette.current
    Row(modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.headlineSmall, color = pal.text)
        if (extra.isNotBlank()) { Spacer(Modifier.width(10.dp)); Text(extra, style = MaterialTheme.typography.bodyMedium, color = pal.muted, modifier = Modifier.padding(bottom = 2.dp)) }
        trailing()
    }
}

@Composable
fun Tag(text: String, modifier: Modifier = Modifier, bg: Color = Color.White.copy(alpha = 0.14f), fg: Color = Color.White) {
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
    }
}

/** A settings-style row: label on the left, value (or switch) on the right. */
@Composable
fun OptionRow(
    title: String,
    value: String = "",
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    toggle: Boolean? = null,
    icon: ImageVector? = null,
    requester: FocusRequester? = null,
    compact: Boolean = false,
) {
    val pal = LocalPalette.current
    val h = when { compact && subtitle.isBlank() -> 50.dp; compact -> 62.dp; subtitle.isBlank() -> 64.dp; else -> 78.dp }
    TvSurface(onClick, modifier.fillMaxWidth().height(h), shape = RoundedCornerShape(if (compact) 12.dp else 14.dp), scale = 1.02f,
        color = pal.card, focusColor = pal.cardTop, requester = requester, glow = false,
        label = listOf(title, value, subtitle).filter { it.isNotBlank() }.joinToString(". "), toggled = toggle) { f ->
        Row(Modifier.fillMaxSize().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = if (f) pal.accent else pal.muted, modifier = Modifier.size(if (compact) 22.dp else 26.dp)); Spacer(Modifier.width(if (compact) 14.dp else 16.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, color = pal.text, maxLines = 1)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = pal.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (toggle != null) Switch(toggle)
            else if (value.isNotBlank()) Text(value, style = MaterialTheme.typography.titleMedium, color = if (f) pal.text else pal.muted)
        }
    }
}

@Composable
fun Switch(on: Boolean) {
    val pal = LocalPalette.current
    val x by animateFloatAsState(if (on) 1f else 0f, spring(stiffness = 600f), label = "sw")
    Box(Modifier.width(54.dp).height(30.dp).clip(CircleShape).background(if (on) pal.accent else Color.White.copy(alpha = 0.18f))) {
        Box(Modifier.padding(start = (3 + 24 * x).dp, top = 3.dp).size(24.dp).clip(CircleShape).background(Color.White))
    }
}

/** A scrim from the left and bottom so text reads over pictures. */
fun Modifier.heroScrim(bg: Color): Modifier = drawWithContent {
    drawContent()
    drawRect(Brush.horizontalGradient(0f to bg, 0.38f to bg.copy(alpha = 0.82f), 0.72f to bg.copy(alpha = 0.15f), 1f to Color.Transparent))
    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 1f to bg))
}

object Fmt {
    fun ago(at: Long): String {
        if (at <= 0) return ""
        val d = (System.currentTimeMillis() - at) / 1000
        return when {
            d < 90 -> "just now"
            d < 3600 -> "${d / 60} min ago"
            d < 86400 -> "${d / 3600} hr ago"
            d < 86400 * 2 -> "yesterday"
            d < 86400 * 7 -> "${d / 86400} days ago"
            d < 86400 * 30 -> "${d / (86400 * 7)} wk ago"
            else -> "${d / (86400 * 30)} mo ago"
        }
    }
    fun playTime(sec: Long): String = when {
        sec < 60 -> "under a minute"
        sec < 3600 -> "${sec / 60} min"
        else -> "%d hr %02d min".format(java.util.Locale.UK, sec / 3600, (sec % 3600) / 60)
    }
    fun bytes(b: Long): String = when {
        b <= 0 -> "0 MB"
        b < 1024 * 1024 -> "${b / 1024} KB"
        b < 1024L * 1024 * 1024 -> "%.1f MB".format(java.util.Locale.UK, b / 1048576.0)
        else -> "%.2f GB".format(java.util.Locale.UK, b / 1073741824.0)
    }
    /** Players, capped at what the system can plug in (a handheld's link-cable count isn't players on one TV). */
    fun players(n: Int, ports: Int? = null): String { val m = if (ports != null && ports > 0) minOf(n, ports) else n; return when { m <= 0 -> ""; m == 1 -> "1 player"; else -> "1–$m players" } }
}
