package uk.jj.torusretrotv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.UsbOff
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit
import java.io.File

val TileWidth = 176.dp

/** A tiny, upscaled copy of a picture: a free blur that works on every Android version. */
@Composable
fun BlurImage(file: File, modifier: Modifier, alpha: Float = 1f) {
    val ctx = LocalContext.current
    AsyncImage(ImageRequest.Builder(ctx).data(file).size(28, 28).build(), null, modifier.alpha(alpha), contentScale = ContentScale.Crop)
}

/**
 * A picture of a saved moment. It keeps its name when it changes (each time a game is left, or a slot is saved over), so the
 * file's time is what says it's a new one; without it the old picture stayed until the app was restarted.
 */
@Composable
fun Moment(file: File, modifier: Modifier) {
    val ctx = LocalContext.current; val v by Covers.version.collectAsState()
    val at = remember(file, v) { file.lastModified() }
    val ask = remember(file, at) { ImageRequest.Builder(ctx).data(file).memoryCacheKey("${file.path}:$at").build() }
    AsyncImage(ask, null, modifier, contentScale = ContentScale.Crop)
}

/**
 * A game's cover: the box art, fitted, over a blurred copy of itself so every shape of box looks
 * right; or the system's own artwork with the title when there's no picture.
 */
@Composable
fun Cover(g: Game, modifier: Modifier = Modifier, focused: Boolean = false, showTitleIfNoArt: Boolean = true) {
    val v by Covers.version.collectAsState()
    val box = remember(g.id, g.fullName, v) { Covers.local(g, Covers.Kind.BOX) }
    val sys = g.gameSystem
    Box(modifier) {
        if (box != null) {
            BlurImage(box, Modifier.fillMaxSize(), 0.9f)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)))
            AsyncImage(box, null, Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit)
        } else {
            if (sys != null) SystemArt(sys, Modifier.fillMaxSize(), strength = if (focused) 1.2f else 0.9f)
            else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF2A2F45), Color(0xFF12141F)))))
            if (showTitleIfNoArt) Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Bottom) {
                Text(g.title, color = Color.White, fontFamily = Outfit, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, lineHeight = 21.sp,
                    maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (g.year.isNotBlank()) Text(g.year, color = Color.White.copy(alpha = 0.7f), fontFamily = Outfit, fontSize = 13.sp)
            }
        }
    }
}

/** A portrait game tile for the rows. The title shows underneath; the hero above follows focus. */
@Composable
fun GameTile(
    g: Game,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = TileWidth,
    onLong: (() -> Unit)? = null,
    onFocus: ((Boolean) -> Unit)? = null,
    requester: FocusRequester? = null,
    showSystem: Boolean = true,
) {
    val pal = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val prof by Store.profiles.flow.collectAsState()
    val fav = remember(prof, g.id) { g.id in Store.profile.favourites }
    val offline by Library.offline.collectAsState()
    val gone = g.source in offline
    val sys = g.gameSystem
    Column(modifier.width(width)) {
        TvSurface(onClick, Modifier.fillMaxWidth().aspectRatio(0.74f), onLong = onLong, sheen = true, requester = requester, scale = 1.09f,
            onFocus = { focused = it; onFocus?.invoke(it) }, color = pal.cardHi, glowColor = sys?.c1?.copy(alpha = 0.8f), shape = RoundedCornerShape(12.dp)) { f ->
            Cover(g, Modifier.fillMaxSize().then(if (gone) Modifier.alpha(0.35f) else Modifier), f)
            Row(Modifier.align(Alignment.TopStart).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (showSystem && sys != null) SystemChip(sys)
            }
            if (fav) Icon(Icons.Rounded.Favorite, null, tint = Color(0xFFFF5F8A), modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(18.dp))
            if (gone) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                // What to do depends on where the game lives.
                val kind = remember(g.source) { Library.data.value.sources.firstOrNull { it.id == g.source }?.kind }
                Icon(if (kind == uk.jj.torusretrotv.library.SourceKind.NETWORK) Icons.Rounded.CloudOff else Icons.Rounded.UsbOff, null, tint = Color.White, modifier = Modifier.size(30.dp))
                Text(when (kind) { uk.jj.torusretrotv.library.SourceKind.NETWORK -> "Network folder off"; uk.jj.torusretrotv.library.SourceKind.FOLDER -> "Folder unavailable"; else -> "Insert USB" },
                    color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = Outfit)
            }
            if (f && !gone) Box(Modifier.align(Alignment.BottomEnd).padding(10.dp).size(38.dp).clip(CircleShape).background(Color.White)) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color(0xFF0A0C14), modifier = Modifier.align(Alignment.Center).size(26.dp))
            }
        }
        Spacer(Modifier.height(9.dp))
        Text(g.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (focused) pal.text else pal.text.copy(alpha = 0.72f), modifier = Modifier.padding(horizontal = 2.dp))
        Text(listOfNotNull(sys?.name, g.year.ifBlank { null }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = pal.faint,
            maxLines = 1, modifier = Modifier.padding(horizontal = 2.dp))
    }
}

/** A wide tile for Continue Playing: the last moment you saw (or a gameplay shot), with when you played. */
@Composable
fun ContinueTile(g: Game, lastPlayed: Long, onClick: () -> Unit, modifier: Modifier = Modifier, onFocus: ((Boolean) -> Unit)? = null, onLong: (() -> Unit)? = null, requester: FocusRequester? = null) {
    val pal = LocalPalette.current
    val v by Covers.version.collectAsState()
    // With resume switched off, or nothing saved, the tile opens the game's page instead of carrying on.
    val resumes = remember(g.id, v) { uk.jj.torusretrotv.core.Store.settings.value.resume != uk.jj.torusretrotv.core.ResumeMode.OFF && uk.jj.torusretrotv.emu.Saves.hasResume(g) }
    val shot = remember(g.id, v) { (if (resumes) uk.jj.torusretrotv.emu.Saves.resumeShot(g) else null) ?: Covers.local(g, Covers.Kind.SNAP) }
    val sys = g.gameSystem
    var focused by remember { mutableStateOf(false) }
    Column(modifier.width(262.dp)) {
        TvSurface(onClick, Modifier.fillMaxWidth().aspectRatio(16f / 9f), sheen = true, scale = 1.08f, onLong = onLong, requester = requester,
            onFocus = { focused = it; onFocus?.invoke(it) }, color = pal.cardHi, glowColor = sys?.c1?.copy(alpha = 0.8f), shape = RoundedCornerShape(12.dp)) { f ->
            if (shot != null) Moment(shot, Modifier.fillMaxSize())
            else if (sys != null) SystemArt(sys, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))))
            Row(Modifier.align(Alignment.BottomStart).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(if (f) Color.White else Color.White.copy(alpha = 0.22f))) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = if (f) Color(0xFF0A0C14) else Color.White, modifier = Modifier.align(Alignment.Center).size(24.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(if (resumes) "Resume" else "Play again", color = Color.White, fontWeight = FontWeight.Bold, fontFamily = Outfit, fontSize = 14.sp)
                    Text(Fmt.ago(lastPlayed), color = Color.White.copy(alpha = 0.7f), fontFamily = Outfit, fontSize = 12.sp)
                }
            }
            if (sys != null) SystemChip(sys, Modifier.align(Alignment.TopStart).padding(10.dp))
        }
        Spacer(Modifier.height(9.dp))
        Text(g.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (focused) pal.text else pal.text.copy(alpha = 0.72f), modifier = Modifier.padding(horizontal = 2.dp))
    }
}

/** A big card for a system (Systems screen and the empty-library welcome). */
@Composable
fun SystemCard(sysId: String, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier, onFocus: ((Boolean) -> Unit)? = null, requester: FocusRequester? = null) {
    val sys = Systems.of(sysId) ?: return
    TvSurface(onClick, modifier.width(260.dp).height(150.dp), scale = 1.07f, sheen = true, glowColor = sys.c1, onFocus = onFocus, requester = requester, shape = RoundedCornerShape(16.dp)) { f ->
        SystemArt(sys, Modifier.fillMaxSize(), strength = if (f) 1.3f else 1f)
        Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SystemGlyph(sys.media, Color.White.copy(alpha = 0.9f), 26.dp, Modifier.size(28.dp))
                Spacer(Modifier.width(8.dp))
                Text(sys.maker.uppercase(), color = Color.White.copy(alpha = 0.75f), fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 2.sp)
            }
            Column {
                Text(sys.name, color = Color.White, fontFamily = Outfit, fontWeight = FontWeight.Black, fontSize = 25.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (count > 0) "$count game${if (count == 1) "" else "s"}" else "${sys.year}", color = Color.White.copy(alpha = 0.8f), fontFamily = Outfit, fontSize = 14.sp)
            }
        }
    }
}

/** Centred message with an icon, for empty states. */
@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    Column(modifier.padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.headlineMedium, color = pal.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = pal.muted, textAlign = TextAlign.Center)
    }
}

@Suppress("unused") private val grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
