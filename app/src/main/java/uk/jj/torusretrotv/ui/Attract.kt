package uk.jj.torusretrotv.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import uk.jj.torusretrotv.MainActivity
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.link.Link
import uk.jj.torusretrotv.ui.theme.LocalLightMotion
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The attract-mode screensaver: after a few quiet minutes in the library the TV shows your games
 * like an arcade cabinet does, slowly moving so nothing burns in. Any button brings you straight back.
 */
object Attract {
    var showing by mutableStateOf(false); private set
    @Volatile private var last = SystemClock.uptimeMillis()
    /** The TV may sleep after this long; the screensaver doesn't keep it awake forever. */
    const val AWAKE_MS = 30 * 60_000L

    fun touch() { last = SystemClock.uptimeMillis() }
    fun dismiss() { showing = false; touch() }
    fun show() { showing = true }

    fun due(): Boolean {
        val s = Store.settings.value
        return s.screensaver && Link.playing.value == null && MainActivity.visible && Confirm.ask == null &&
            SystemClock.uptimeMillis() - last > s.screensaverMinutes * 60_000L
    }
}

/** Watches for quiet time; mounted once in the main screens. */
@Composable
fun AttractWatcher() {
    LaunchedEffect(Unit) { Attract.touch(); while (true) { delay(5000); if (!Attract.showing && Attract.due()) Attract.show() } }
    if (Attract.showing) AttractScreen()
}

@Composable
fun AttractScreen(start: Int = 0, clock: String? = null) {
    val pal = LocalPalette.current
    val light = LocalLightMotion.current
    val lib = shown()
    // Two looks at the TV's storage for each game, so it's done in the background: the clock shows meanwhile.
    val ready = worked(lib, on = kotlinx.coroutines.Dispatchers.IO) {
        val all = (lib?.games ?: emptyList()).filter { it.system != "unsorted" }
        val withArt = all.filter { Covers.local(it, Covers.Kind.SNAP) != null || Covers.local(it, Covers.Kind.BOX) != null }
        withArt.ifEmpty { all }.shuffled(java.util.Random(start.toLong() + 7))
    }
    val games = ready ?: emptyList()
    var i by remember { mutableIntStateOf(start) }
    var time by remember { mutableStateOf(clock ?: now()) }
    LaunchedEffect(Unit) { while (true) { delay(9000); i++; if (clock == null) time = now() } }
    DisposableEffect(Unit) {
        MainActivity.current?.keepAwake(true)
        onDispose { MainActivity.current?.keepAwake(false) }
    }
    LaunchedEffect(Unit) { delay(Attract.AWAKE_MS); MainActivity.current?.keepAwake(false) }
    val g = games.getOrNull(if (games.isEmpty()) 0 else i % games.size)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(g, transitionSpec = { fadeIn(tween(1400)) togetherWith fadeOut(tween(1400)) }, label = "attract", contentKey = { it?.id to i }) { game ->
            Slide(game, i, light)
        }
        // A slowly drifting brand mark and clock: moves around so nothing stays in one place.
        val corner = (i / 3) % 4
        val align = when (corner) { 0 -> Alignment.TopEnd; 1 -> Alignment.TopStart; 2 -> Alignment.TopEnd; else -> Alignment.TopStart }
        Column(Modifier.align(align).padding(horizontal = 64.dp, vertical = 48.dp), horizontalAlignment = if (corner % 2 == 0) Alignment.End else Alignment.Start) {
            Text(time, color = Color.White.copy(alpha = 0.9f), fontFamily = Outfit, fontWeight = FontWeight.Light, fontSize = 54.sp)
            Text("TORUS RETRO", color = Color.White.copy(alpha = 0.55f), fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 15.sp, letterSpacing = 4.sp)
        }
        Text("Press any button", Modifier.align(Alignment.BottomEnd).padding(horizontal = 64.dp, vertical = 52.dp), color = Color.White.copy(alpha = 0.45f), style = MaterialTheme.typography.titleSmall)
        if (g == null && ready != null && lib != null) Text("Your games show here once you've added some.", Modifier.align(Alignment.Center), color = pal.muted, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun Slide(g: Game?, n: Int, light: Boolean) {
    if (g == null) { Box(Modifier.fillMaxSize()); return }
    val pal = LocalPalette.current
    val snap = remember(g.id) { Covers.local(g, Covers.Kind.SNAP) }
    val box = remember(g.id) { Covers.local(g, Covers.Kind.BOX) }
    val sys = g.gameSystem
    val move = remember { Animatable(0f) }
    LaunchedEffect(g.id, n) { if (!light) move.animateTo(1f, tween(10_500, easing = LinearEasing)) }
    val dir = if (n % 2 == 0) 1f else -1f
    Box(Modifier.fillMaxSize()) {
        val tint = Covers.tint(g)
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf((tint?.let { Color(it.dark) } ?: sys?.c3 ?: pal.bg2), Color.Black), radius = 1800f)))
        val pic = Modifier.fillMaxSize().graphicsLayer {
            val s = 1.08f + move.value * 0.1f; scaleX = s; scaleY = s
            translationX = dir * (move.value - 0.5f) * 90f; translationY = (move.value - 0.5f) * -30f
        }
        when {
            snap != null -> AsyncImage(snap, null, pic, contentScale = ContentScale.Crop)
            box != null -> BlurImage(box, pic, 0.8f)
            sys != null -> SystemArt(sys, pic, t = move.value, strength = 1.3f)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.92f))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.55f), 0.55f to Color.Transparent)))
        Row(Modifier.align(Alignment.BottomStart).padding(start = 64.dp, bottom = 52.dp, end = 64.dp).fillMaxWidth(0.75f), verticalAlignment = Alignment.Bottom) {
            if (box != null) {
                AsyncImage(box, null, Modifier.size(width = 170.dp, height = 220.dp).graphicsLayer { rotationY = 10f; cameraDistance = 24f }.shadow(24.dp, RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
                Spacer(Modifier.width(30.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sys != null) SystemChip(sys, big = true)
                Text(g.title, color = Color.White, style = MaterialTheme.typography.displaySmall, maxLines = 2)
                val line = listOf(g.year, g.publisher, g.genre).filter { it.isNotBlank() }.joinToString("  ·  ")
                if (line.isNotEmpty()) Text(line, color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

private fun now() = SimpleDateFormat("HH:mm", Locale.UK).format(Date())
