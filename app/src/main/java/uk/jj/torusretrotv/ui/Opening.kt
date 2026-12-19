package uk.jj.torusretrotv.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.jj.torusretrotv.R
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.ui.theme.Outfit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private fun phase(p: Float, a: Float, b: Float) = ((p - a) / (b - a)).coerceIn(0f, 1f)
private fun easeOut(t: Float) = 1f - (1f - t) * (1f - t) * (1f - t)
private fun easeInOut(t: Float) = if (t < 0.5f) 4 * t * t * t else 1 - (-2 * t + 2).let { it * it * it } / 2
private fun back(t: Float): Float { val c1 = 1.7f; val c3 = c1 + 1; return 1 + c3 * (t - 1) * (t - 1) * (t - 1) + c1 * (t - 1) * (t - 1) }

/** The original sound under the opening (Settings > Sound turns it off). */
object Sting {
    fun play(c: Context) {
        runCatching {
            val mp = MediaPlayer.create(c, R.raw.sting, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(), 0) ?: return
            mp.setVolume(0.7f, 0.7f)
            mp.setOnCompletionListener { it.release() }
            mp.start()
        }
    }
}

/**
 * The opening, about three seconds: out of the dark a line of light bends into a spinning ring (the
 * torus), the eleven systems fly in and settle into orbit around it, light floods the ring, and the
 * name rises in front. Any key skips it.
 */
@Composable
fun OpeningScreen(light: Boolean, onDone: () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(if (light) 1200 else 3300, easing = LinearEasing))
        onDone()
    }
    OpeningFrame(progress.value, light)
}

private val ringA = Color(0xFF6E8BFF)
private val ringB = Color(0xFFFF5FD2)
private val ringC = Color(0xFF39E6FF)

@Composable
fun OpeningFrame(p: Float, light: Boolean = false, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val chips = remember { Systems.all }
    BoxWithConstraints(modifier.fillMaxSize().background(Color(0xFF03040A))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            val c = Offset(w * 0.5f, h * 0.405f)
            val unit = minOf(w, h)
            // deep space glow
            drawRect(Brush.radialGradient(listOf(Color(0xFF16204A).copy(alpha = 0.9f * phase(p, 0f, 0.3f)), Color.Transparent), c, unit * 0.95f))
            drawCircle(Brush.radialGradient(listOf(ringB.copy(alpha = 0.12f * phase(p, 0.3f, 0.7f)), Color.Transparent), Offset(w * 0.2f, h * 0.85f), unit * 0.7f), unit * 0.7f, Offset(w * 0.2f, h * 0.85f))
            drawCircle(Brush.radialGradient(listOf(ringC.copy(alpha = 0.10f * phase(p, 0.35f, 0.8f)), Color.Transparent), Offset(w * 0.85f, h * 0.15f), unit * 0.6f), unit * 0.6f, Offset(w * 0.85f, h * 0.15f))
            stars(p, light)
            // 1. a line of light opens out of the dark
            val line = easeOut(phase(p, 0.02f, 0.2f))
            val lineFade = 1f - phase(p, 0.18f, 0.32f)
            if (line > 0f && lineFade > 0f) {
                val half = w * 0.42f * line
                drawLine(Brush.horizontalGradient(listOf(Color.Transparent, ringC, Color.White, ringB, Color.Transparent), c.x - half, c.x + half),
                    Offset(c.x - half, c.y), Offset(c.x + half, c.y), unit * 0.004f + 1f, alpha = lineFade)
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.55f * lineFade), Color.Transparent), c, unit * 0.12f), unit * 0.12f, c)
            }
            // 2. the line bends into a spinning torus
            val form = easeInOut(phase(p, 0.14f, 0.5f))
            if (form > 0f) torus(c, unit * 0.25f, unit * 0.09f, p, form, phase(p, 0.5f, 0.68f), light)
            // 3. the systems fly in and take up orbit
            val orbitIn = phase(p, 0.34f, 0.72f)
            if (orbitIn > 0f) chips.forEachIndexed { i, sys ->
                val delay = i * 0.035f
                val k = easeOut(phase(orbitIn, delay, delay + 0.55f))
                if (k <= 0f) return@forEachIndexed
                val base = (i / chips.size.toFloat()) * 2 * PI.toFloat() + p * 1.6f
                val rx = unit * 0.56f; val ry = unit * 0.17f
                val target = Offset(c.x + cos(base) * rx, c.y + sin(base) * ry)
                val from = Offset(c.x + cos(base + 1.4f) * unit * 1.4f, c.y + sin(base + 1.4f) * unit * 0.9f)
                val pos = Offset(from.x + (target.x - from.x) * k, from.y + (target.y - from.y) * k)
                val depth = (sin(base) + 1f) / 2f // 0 = behind, 1 = in front
                val scale = 0.72f + depth * 0.42f
                val alpha = (0.35f + depth * 0.65f) * k
                val text = measurer.measure(sys.short, TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Black, fontSize = (unit * 0.027f * scale / density).sp, letterSpacing = 1.sp, color = Color.White))
                val pw = text.size.width + unit * 0.03f * scale; val ph = text.size.height + unit * 0.012f * scale
                val tl = Offset(pos.x - pw / 2, pos.y - ph / 2)
                drawRoundRect(sys.c1.copy(alpha = 0.32f * alpha), Offset(tl.x - 6, tl.y - 6), Size(pw + 12, ph + 12), CornerRadius(ph), blendMode = BlendMode.Plus)
                drawRoundRect(Brush.linearGradient(listOf(sys.c1, sys.c1.copy(alpha = 0.6f).compositeOver(Color.Black)), tl, Offset(tl.x + pw, tl.y + ph)), tl, Size(pw, ph), CornerRadius(ph / 2), alpha = alpha)
                drawRoundRect(Color.White.copy(alpha = 0.35f * alpha), tl, Size(pw, ph), CornerRadius(ph / 2), style = Stroke(1.2f))
                drawText(text, topLeft = Offset(pos.x - text.size.width / 2f, pos.y - text.size.height / 2f), alpha = alpha)
            }
            // 4. light floods out from the ring
            val flash = phase(p, 0.52f, 0.78f)
            if (flash > 0f && flash < 1f) {
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = (1 - flash) * 0.32f), Color.Transparent), c, unit * (0.25f + flash * 0.7f)), unit * (0.25f + flash * 0.7f), c)
            }
            val sweep = phase(p, 0.66f, 0.86f)
            if (sweep in 0.001f..0.999f) {
                val x = w * (-0.2f + sweep * 1.4f)
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.10f), Color.Transparent), x - w * 0.08f, x + w * 0.08f), Offset(x - w * 0.08f, 0f), Size(w * 0.16f, h))
            }
            // vignette
            drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)), Offset(w / 2, h / 2), maxOf(w, h) * 0.72f))
        }
        // 5. the name rises in front
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = maxHeight * 0.12f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                "TORUS RETRO".forEachIndexed { i, ch ->
                    val t = easeOut(phase(p, 0.6f + i * 0.018f, 0.8f + i * 0.014f))
                    Text(ch.toString(), color = Color(0xFFF4F6FF), fontFamily = Outfit, fontSize = 72.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp,
                        modifier = Modifier.offset(y = (30 * (1 - t)).dp).alpha(t).graphicsLayer { scaleX = 0.9f + 0.1f * t; scaleY = scaleX })
                }
                Spacer(Modifier.width(18.dp))
                val b = phase(p, 0.78f, 0.95f)
                Box(Modifier.graphicsLayer { val k = if (b <= 0f) 0f else back(b); scaleX = k; scaleY = k; alpha = phase(p, 0.78f, 0.84f) }
                    .clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(ringA, ringB))).padding(horizontal = 14.dp, vertical = 2.dp)) {
                    Text("TV", color = Color.White, fontFamily = Outfit, fontSize = 38.sp, fontWeight = FontWeight.Black)
                }
            }
            Spacer(Modifier.height(10.dp))
            val tag = easeOut(phase(p, 0.82f, 0.98f))
            Text("EVERY CLASSIC  ·  ONE SCREEN  ·  PRIVATE BY DESIGN", color = Color(0xFFA9B2D4), fontFamily = Outfit, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 4.sp, modifier = Modifier.alpha(tag).offset(y = (10 * (1 - tag)).dp))
        }
    }
}

private fun Color.compositeOver(b: Color): Color {
    val a = alpha
    return Color(red * a + b.red * (1 - a), green * a + b.green * (1 - a), blue * a + b.blue * (1 - a), 1f)
}

/** Slowly drifting stars. */
private fun DrawScope.stars(p: Float, light: Boolean) {
    val n = if (light) 40 else 110
    val a = phase(p, 0f, 0.25f)
    for (i in 0 until n) {
        val sx = ((i * 7919) % 1000) / 1000f; val sy = ((i * 104729) % 1000) / 1000f
        val z = 0.3f + ((i * 31) % 70) / 100f
        val x = ((sx + p * 0.04f * z) % 1f) * size.width
        val y = sy * size.height
        val tw = 0.5f + 0.5f * sin(p * 18f + i)
        drawCircle(Color.White.copy(alpha = a * z * 0.55f * tw), 0.6f + z * 1.4f, Offset(x, y))
    }
}

/**
 * A glowing wire-frame torus seen at an angle and spinning. [form] grows it out of a flat line;
 * [fill] floods its body with light.
 */
private fun DrawScope.torus(c: Offset, big: Float, tube: Float, p: Float, form: Float, fill: Float, light: Boolean) {
    val tilt = (1.2f - 0.08f * form)                 // how far it leans back (radians)
    val spin = p * 2.4f
    val flat = 0.12f + 0.88f * form                   // starts as a squashed line
    val st = sin(tilt); val ct = cos(tilt)
    fun proj(theta: Float, phi: Float): Triple<Float, Float, Float> {
        val rr = big + tube * cos(phi) * form
        val x = rr * cos(theta + spin)
        val y = rr * sin(theta + spin)
        val z = tube * sin(phi) * form
        val y2 = y * ct + z * st
        val z2 = -y * st + z * ct
        return Triple(c.x + x * (0.4f + 0.6f * form), c.y + y2 * flat, z2)
    }
    // the body: a soft glowing band behind the wires
    if (fill > 0f) {
        val rx = big * (0.4f + 0.6f * form); val ry = big * ct * flat
        drawOval(Brush.radialGradient(listOf(Color.Transparent, ringA.copy(alpha = 0.35f * fill), ringB.copy(alpha = 0.18f * fill), Color.Transparent), c, rx * 1.35f),
            Offset(c.x - rx * 1.25f, c.y - ry * 1.6f), Size(rx * 2.5f, ry * 3.2f))
    }
    val rings = if (light) 18 else 30
    val segs = if (light) 16 else 26
    val lines = if (light) 8 else 14
    val lsegs = if (light) 40 else 72
    // rings around the tube
    for (i in 0 until rings) {
        val theta = i / rings.toFloat() * 2 * PI.toFloat()
        var prev = proj(theta, 0f)
        for (j in 1..segs) {
            val cur = proj(theta, j / segs.toFloat() * 2 * PI.toFloat())
            val depth = ((prev.third + cur.third) / 2f / big + 1f) / 2f
            val front = (1f - depth).coerceIn(0f, 1f)
            val col = lerp(ringA, ringB, (sin(theta + spin) + 1f) / 2f)
            drawLine(col, Offset(prev.first, prev.second), Offset(cur.first, cur.second), 1.4f + front * 2.4f, StrokeCap.Butt,
                alpha = (0.14f + 0.7f * front) * form, blendMode = BlendMode.Screen)
            prev = cur
        }
    }
    // lines running round the ring
    for (k in 0 until lines) {
        val phi = k / lines.toFloat() * 2 * PI.toFloat()
        var prev = proj(0f, phi)
        for (j in 1..lsegs) {
            val theta = j / lsegs.toFloat() * 2 * PI.toFloat()
            val cur = proj(theta, phi)
            val depth = ((prev.third + cur.third) / 2f / big + 1f) / 2f
            val front = (1f - depth).coerceIn(0f, 1f)
            drawLine(lerp(ringC, ringA, front), Offset(prev.first, prev.second), Offset(cur.first, cur.second), 1.3f + front * 2.8f, StrokeCap.Butt,
                alpha = (0.1f + 0.7f * front) * form * (0.6f + 0.4f * fill), blendMode = BlendMode.Screen)
            prev = cur
        }
    }
    // a bright highlight travelling round the front edge
    val hl = proj(PI.toFloat() / 2 - spin, PI.toFloat() * 0.5f)
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.45f * form * fill), Color.Transparent), Offset(hl.first, hl.second), tube * 1.6f), tube * 1.6f, Offset(hl.first, hl.second), blendMode = BlendMode.Screen)
}

private fun lerp(a: Color, b: Color, t: Float) = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)

@Suppress("unused") private fun dist(a: Offset, b: Offset) = sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y))
