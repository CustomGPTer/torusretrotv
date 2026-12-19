package uk.jj.torusretrotv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.jj.torusretrotv.library.GameSystem
import uk.jj.torusretrotv.library.Media
import uk.jj.torusretrotv.ui.theme.Outfit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Original artwork for each system, drawn in code (no logos or hardware pictures): the system's
 * colours plus a pattern that suggests its era — a perspective floor for the Super NES, speed
 * lines for the Mega Drive, an LCD grid for the Game Boy, and so on.
 */
@Composable
fun SystemArt(sys: GameSystem, modifier: Modifier = Modifier, t: Float = 0f, strength: Float = 1f) {
    Canvas(modifier) { drawSystemArt(sys, t, strength) }
}

fun DrawScope.drawSystemArt(sys: GameSystem, t: Float, strength: Float = 1f) {
    val w = size.width; val h = size.height
    drawRect(Brush.linearGradient(listOf(sys.c3, Color.Black.copy(alpha = 0.92f).compositeOn(sys.c3)), Offset(0f, 0f), Offset(w, h)))
    drawCircle(Brush.radialGradient(listOf(sys.c1.copy(alpha = 0.55f * strength), Color.Transparent), Offset(w * 0.82f, h * 0.18f), maxOf(w, h) * 0.75f),
        maxOf(w, h) * 0.75f, Offset(w * 0.82f, h * 0.18f))
    drawCircle(Brush.radialGradient(listOf(sys.c2.copy(alpha = 0.28f * strength), Color.Transparent), Offset(w * 0.1f, h * 0.95f), maxOf(w, h) * 0.6f),
        maxOf(w, h) * 0.6f, Offset(w * 0.1f, h * 0.95f))
    val a = 0.22f * strength
    when (sys.id) {
        "nes" -> { // pinstripes, like a grey box's grille
            var y = h * 0.55f; var i = 0
            while (y < h) { drawRect(sys.c1.copy(alpha = if (i % 4 == 0) a * 1.6f else a * 0.5f), Offset(0f, y), Size(w, h * 0.012f)); y += h * 0.045f; i++ }
        }
        "snes" -> { // Mode-7 style perspective floor
            val horizon = h * 0.52f
            for (i in 0..16) {
                val k = i / 16f
                val y = horizon + (h - horizon) * (k * k)
                drawLine(sys.c2.copy(alpha = a * (0.3f + k)), Offset(0f, y), Offset(w, y), 1.2f + k * 2f)
            }
            for (i in -12..12) {
                val x0 = w / 2 + i * w * 0.02f + t * 30f % (w * 0.02f)
                drawLine(sys.c1.copy(alpha = a * 0.9f), Offset(x0, horizon), Offset(w / 2 + i * w * 0.16f, h), 1.4f)
            }
        }
        "md" -> { // speed lines
            for (i in 0 until 14) {
                val y = h * (0.1f + i * 0.065f)
                val len = w * (0.3f + (i * 37 % 10) / 20f)
                val x = ((i * 191 % 100) / 100f * w + t * w * 0.4f) % (w * 1.3f) - w * 0.3f
                drawLine(Brush.horizontalGradient(listOf(Color.Transparent, (if (i % 3 == 0) sys.c2 else sys.c1).copy(alpha = a * 2f)), x, x + len),
                    Offset(x, y), Offset(x + len, y), h * 0.012f, cap = StrokeCap.Round)
            }
        }
        "gb", "gbc" -> { // an LCD's dot matrix
            val step = minOf(w, h) / 22f
            var y = step / 2; var r = 0
            while (y < h) {
                var x = step / 2; var c = 0
                while (x < w) {
                    val wave = (sin((x / w * 6 + y / h * 3 + t * 2) * PI.toFloat()) + 1f) / 2f
                    val col = if (sys.id == "gb") sys.c1 else listOf(sys.c1, sys.c2, Color(0xFFFFD23F))[(r + c) % 3]
                    drawRect(col.copy(alpha = a * (0.25f + wave * 0.9f)), Offset(x - step * 0.38f, y - step * 0.38f), Size(step * 0.76f, step * 0.76f))
                    x += step; c++
                }
                y += step; r++
            }
        }
        "gba" -> { // wide bands of light
            rotate(-24f) {
                for (i in 0 until 6) drawRect(sys.c2.copy(alpha = a * (0.25f + (i % 2) * 0.4f)), Offset(-w * 0.5f + i * w * 0.32f, -h), Size(w * 0.12f, h * 3f))
            }
        }
        "n64" -> { // low-poly facets in four colours
            val cols = listOf(sys.c1, sys.c2, sys.c3, Color(0xFFE11D48))
            val n = 7
            for (i in 0 until n) for (j in 0 until 4) {
                val x = w * (i / (n - 1f)); val y = h * (0.35f + j * 0.22f)
                val p = Path().apply { moveTo(x, y); lineTo(x + w / n, y + h * 0.11f); lineTo(x, y + h * 0.22f); close() }
                drawPath(p, cols[(i + j) % 4].copy(alpha = a * (0.6f + ((i * 7 + j * 3) % 5) / 8f)))
            }
        }
        "ps1" -> { // disc rings
            val c = Offset(w * 0.78f, h * 0.62f)
            for (i in 1..9) drawCircle(sys.c2.copy(alpha = a * (1.2f - i / 9f)), minOf(w, h) * 0.07f * i, c, style = Stroke(1.6f))
            drawCircle(Brush.sweepGradient(listOf(sys.c1.copy(alpha = 0f), sys.c2.copy(alpha = a * 1.4f), sys.c1.copy(alpha = 0f)), c), minOf(w, h) * 0.6f, c, style = Stroke(minOf(w, h) * 0.08f))
        }
        "psp" -> { // flowing ribbons of light
            for (k in 0 until 4) {
                val p = Path()
                for (i in 0..40) {
                    val x = w * i / 40f
                    val y = h * (0.6f + 0.12f * sin((i / 40f * 2.2f + k * 0.35f + t) * PI.toFloat()) + k * 0.03f)
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                drawPath(p, sys.c2.copy(alpha = a * (1.3f - k * 0.25f)), style = Stroke(2f + k))
            }
        }
        "zx" -> { // four bright stripes across a corner
            val cols = listOf(Color(0xFFFF3B30), Color(0xFFFFCC00), Color(0xFF34C759), Color(0xFF00A3FF))
            val s = minOf(w, h) * 0.075f
            clipRect {
                for ((i, c) in cols.withIndex()) {
                    val off = w * 0.62f + i * s * 1.05f
                    val p = Path().apply { moveTo(off, h); lineTo(off + s, h); lineTo(off + s + h * 0.9f, 0f); lineTo(off + h * 0.9f, 0f); close() }
                    drawPath(p, c.copy(alpha = minOf(1f, a * 3.2f)))
                }
            }
        }
        "amiga" -> { // a checked floor running to the horizon
            val horizon = h * 0.55f
            for (row in 0 until 8) for (col in -8..8) {
                if ((row + col) % 2 != 0) continue
                val k0 = row / 8f; val k1 = (row + 1) / 8f
                val y0 = horizon + (h - horizon) * k0 * k0; val y1 = horizon + (h - horizon) * k1 * k1
                val p = Path().apply {
                    moveTo(w / 2 + col * w * 0.02f * (1 + k0 * 9), y0); lineTo(w / 2 + (col + 1) * w * 0.02f * (1 + k0 * 9), y0)
                    lineTo(w / 2 + (col + 1) * w * 0.02f * (1 + k1 * 9), y1); lineTo(w / 2 + col * w * 0.02f * (1 + k1 * 9), y1); close()
                }
                drawPath(p, sys.c1.copy(alpha = a * 1.5f))
            }
        }
    }
    // soft vignette so text on top always reads
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f))))
}

private fun Color.compositeOn(under: Color): Color {
    val a = alpha
    return Color(red * a + under.red * (1 - a), green * a + under.green * (1 - a), blue * a + under.blue * (1 - a), 1f)
}

/** A small original mark for how a system's games came: cartridge, disc, handheld or computer. */
fun DrawScope.drawGlyph(media: Media, c: Color, center: Offset, s: Float) {
    val stroke = Stroke(s * 0.09f, cap = StrokeCap.Round)
    when (media) {
        Media.CARTRIDGE -> {
            drawRoundRect(c, Offset(center.x - s * 0.42f, center.y - s * 0.5f), Size(s * 0.84f, s), CornerRadius(s * 0.1f), style = stroke)
            for (i in 0 until 4) drawLine(c, Offset(center.x - s * 0.25f + i * s * 0.165f, center.y + s * 0.28f), Offset(center.x - s * 0.25f + i * s * 0.165f, center.y + s * 0.42f), s * 0.06f, StrokeCap.Round)
            drawRoundRect(c.copy(alpha = 0.6f), Offset(center.x - s * 0.26f, center.y - s * 0.32f), Size(s * 0.52f, s * 0.42f), CornerRadius(s * 0.05f))
        }
        Media.DISC -> {
            drawCircle(c, s * 0.48f, center, style = stroke)
            drawCircle(c, s * 0.12f, center, style = stroke)
            drawArc(c.copy(alpha = 0.6f), -60f, 70f, false, Offset(center.x - s * 0.32f, center.y - s * 0.32f), Size(s * 0.64f, s * 0.64f), style = Stroke(s * 0.06f, cap = StrokeCap.Round))
        }
        Media.HANDHELD -> {
            drawRoundRect(c, Offset(center.x - s * 0.34f, center.y - s * 0.5f), Size(s * 0.68f, s), CornerRadius(s * 0.12f), style = stroke)
            drawRoundRect(c.copy(alpha = 0.6f), Offset(center.x - s * 0.22f, center.y - s * 0.36f), Size(s * 0.44f, s * 0.36f), CornerRadius(s * 0.04f))
            drawCircle(c, s * 0.06f, Offset(center.x + s * 0.14f, center.y + s * 0.2f))
            drawLine(c, Offset(center.x - s * 0.2f, center.y + s * 0.2f), Offset(center.x - s * 0.06f, center.y + s * 0.2f), s * 0.06f, StrokeCap.Round)
            drawLine(c, Offset(center.x - s * 0.13f, center.y + s * 0.13f), Offset(center.x - s * 0.13f, center.y + s * 0.27f), s * 0.06f, StrokeCap.Round)
        }
        Media.COMPUTER -> {
            drawRoundRect(c, Offset(center.x - s * 0.5f, center.y - s * 0.22f), Size(s, s * 0.5f), CornerRadius(s * 0.08f), style = stroke)
            for (r in 0 until 2) for (k in 0 until 6) drawRect(c.copy(alpha = 0.7f), Offset(center.x - s * 0.38f + k * s * 0.13f, center.y - s * 0.1f + r * s * 0.14f), Size(s * 0.09f, s * 0.08f))
            drawLine(c, Offset(center.x - s * 0.22f, center.y + s * 0.18f), Offset(center.x + s * 0.22f, center.y + s * 0.18f), s * 0.06f, StrokeCap.Round)
        }
    }
}

@Composable
fun SystemGlyph(media: Media, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier) { drawGlyph(media, color, Offset(this.size.width / 2, this.size.height / 2), minOf(this.size.width, this.size.height) * 0.8f) }
}

/** The system's short name on a coloured chip, e.g. on tiles and the game page. */
@Composable
fun SystemChip(sys: GameSystem, modifier: Modifier = Modifier, big: Boolean = false) {
    Box(modifier.clip(RoundedCornerShape(if (big) 9.dp else 6.dp))
        .background(Brush.linearGradient(listOf(sys.c1, sys.c1.copy(alpha = 0.75f))))
        .padding(horizontal = if (big) 10.dp else 6.dp, vertical = if (big) 3.dp else 1.5.dp)) {
        Text(sys.short, color = if (sys.c1.luminanceApprox() > 0.6f) Color(0xFF0A0A0A) else Color.White,
            fontFamily = Outfit, fontWeight = FontWeight.Black, fontSize = if (big) 13.sp else 9.5.sp, letterSpacing = 0.8.sp)
    }
}

fun Color.luminanceApprox(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** A point on a circle (used by the opening's orbit). */
fun orbit(c: Offset, r: Float, angle: Float) = Offset(c.x + cos(angle) * r, c.y + sin(angle) * r)
