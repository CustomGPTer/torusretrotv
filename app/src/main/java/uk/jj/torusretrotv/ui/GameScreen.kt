package uk.jj.torusretrotv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Saves
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit

/** What OK and the hero buttons do with a game. */
object Actions {
    fun play(g: Game, slot: Int = 0, fresh: Boolean = false) {
        if (!Library.isOnline(g)) { Toast.show("Plug the USB drive back in to play ${g.title}."); return }
        if (g.system == Scanner.UNSORTED) { Nav.go(Route.Game(g.id)); return }
        uk.jj.torusretrotv.core.Sound.play(uk.jj.torusretrotv.core.Sound.Fx.LAUNCH)
        uk.jj.torusretrotv.MainActivity.current?.launchGame(g, slot, fresh)
    }
    fun resumeOrOpen(g: Game) = if (Saves.hasResume(g)) play(g) else Nav.go(Route.Game(g.id))
    fun toggleFav(g: Game) {
        val had = g.id in Store.profile.favourites
        Store.toggleFavourite(g.id)
        Toast.show(if (had) "Removed from Favourites" else "Added to Favourites")
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GameScreen(id: String, entry: FocusRequester) {
    val pal = LocalPalette.current
    val lib by Library.data.collectAsState()
    val profiles by Store.profiles.flow.collectAsState()
    val settings by Store.settings.flow.collectAsState()
    val g = remember(lib, id) { Library.game(id) } ?: run { EmptyState("Game not found", "It may have been removed from the library."); return }
    if (g.system == Scanner.UNSORTED) { ChooseSystem(g, entry); return }
    val sys = g.gameSystem!!
    val versions = remember(lib, settings.region) { Library.titles(lib.games.filter { it.group == g.group }, settings.region).firstOrNull()?.versions ?: listOf(g) }
    val fav = remember(profiles, id) { id in Store.profile.favourites }
    val hasResume = remember(id, profiles) { Saves.hasResume(g) }
    val v by Covers.version.collectAsState()
    val box = remember(g.id, v) { Covers.local(g, Covers.Kind.BOX) }
    LaunchedEffect(g.id) { Covers.fetch(listOf(g), listOf(Covers.Kind.BOX, Covers.Kind.SNAP, Covers.Kind.TITLE)); runCatching { entry.requestFocus() } }

    BoxWithConstraints(Modifier.fillMaxSize().background(pal.bg)) {
        val artW = maxWidth * 0.26f
        Backdrop(g, Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().padding(start = RailWidth + 52.dp, end = 64.dp, top = 52.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SystemChip(sys, big = true); Spacer(Modifier.width(12.dp))
                    Text("${sys.maker} ${sys.name}".uppercase(), color = pal.muted, style = MaterialTheme.typography.labelMedium, fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
                Text(g.title, style = MaterialTheme.typography.displayLarge, color = pal.text, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 66.sp)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(g.year, g.genre, Fmt.players(g.players), g.region).filter { it.isNotBlank() }.forEach { Tag(it, fg = pal.text) }
                    if (!g.known) Tag("Not in the catalogue", bg = pal.warn.copy(alpha = 0.25f), fg = pal.warn)
                }
                Spacer(Modifier.height(26.dp))
                Row(Modifier.focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (hasResume && settings.resume != uk.jj.torusretrotv.core.ResumeMode.OFF) {
                        PillButton("Resume", Icons.Rounded.PlayArrow, { Actions.play(g) }, primary = true, requester = entry)
                        PillButton("Start again", Icons.Rounded.Replay, { Actions.play(g, fresh = true) })
                    } else PillButton("Play", Icons.Rounded.PlayArrow, { Actions.play(g, fresh = true) }, primary = true, requester = entry)
                    RoundButton(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, { Actions.toggleFav(g) }, active = fav)
                    RoundButton(Icons.Rounded.Tune, { Toast.show("Picture, controls and engine settings open from the in-game menu.") })
                }
                Spacer(Modifier.height(30.dp))
                Details(g)
                val slots = remember(id, profiles) { Saves.slots(g) }
                if (slots.isNotEmpty()) {
                    Spacer(Modifier.height(26.dp))
                    SectionTitle("Saved games", extra = "${slots.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(end = 40.dp)) {
                        items(slots, key = { it.first }) { (n, at) -> SlotTile(g, n, at) }
                    }
                }
                if (versions.size > 1) {
                    Spacer(Modifier.height(26.dp))
                    SectionTitle("Other versions", extra = "${versions.size - 1}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(end = 40.dp)) {
                        items(versions.filter { it.id != g.id }, key = { it.id }) { o ->
                            TvSurface({ Nav.replace(Route.Game(o.id)) }, Modifier.height(56.dp), shape = RoundedCornerShape(28.dp), color = Color.White.copy(alpha = 0.1f), focusColor = Color.White) { f ->
                                Text(o.fullName.removePrefix(g.title).trim().ifBlank { o.fullName }, color = if (f) Color(0xFF0A0C14) else pal.text,
                                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.Center).padding(horizontal = 22.dp), maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(60.dp))
            }
            Spacer(Modifier.width(40.dp))
            Box(Modifier.width(artW).padding(top = 10.dp)) {
                if (box != null) AsyncImage(box, null, Modifier.fillMaxWidth().aspectRatio(0.74f).graphicsLayer { rotationY = -10f; cameraDistance = 20f }
                    .shadow(40.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit)
                else Cover(g, Modifier.fillMaxWidth().aspectRatio(0.74f).graphicsLayer { rotationY = -10f; cameraDistance = 20f }.shadow(40.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)))
            }
        }
    }
}

@Composable
private fun Details(g: Game) {
    val pal = LocalPalette.current
    val prof = Store.profile
    val rows = listOf(
        "Publisher" to g.publisher, "Developer" to g.developer, "Released" to g.year,
        "Played" to (prof.playSeconds[g.id]?.let { Fmt.playTime(it) } ?: ""), "Last played" to Fmt.ago(prof.lastPlayed[g.id] ?: 0),
        "Engine" to (g.gameSystem?.engineName ?: ""), "File" to g.fileName, "Size" to (if (g.size > 0) Fmt.bytes(g.size) else ""),
        "Discs" to (if (g.discs.size > 1) "${g.discs.size}" else ""), "Serial" to g.serial,
    ).filter { it.second.isNotBlank() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { (k, v) ->
                    Row(Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(k, color = pal.faint, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(104.dp), maxLines = 1)
                        Text(v, color = pal.text.copy(alpha = 0.86f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun SlotTile(g: Game, n: Int, at: Long) {
    val pal = LocalPalette.current
    val shot = remember(g.id, n, at) { Saves.slotShot(g, n).takeIf { it.exists() } }
    Column(Modifier.width(220.dp)) {
        TvSurface({ Actions.play(g, slot = n) }, Modifier.fillMaxWidth().aspectRatio(4f / 3f), shape = RoundedCornerShape(10.dp), color = pal.cardHi, sheen = true) {
            if (shot != null) AsyncImage(shot, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Tag("Slot $n", Modifier.align(Alignment.TopStart).padding(8.dp), bg = Color.Black.copy(alpha = 0.6f))
        }
        Spacer(Modifier.height(6.dp))
        Text(Fmt.ago(at), color = pal.muted, style = MaterialTheme.typography.bodySmall)
    }
}

/** For a game the scanner couldn't place: the player picks the system once. */
@Composable
private fun ChooseSystem(g: Game, entry: FocusRequester) {
    val pal = LocalPalette.current
    LaunchedEffect(g.id) { runCatching { entry.requestFocus() } }
    Column(Modifier.fillMaxSize().background(pal.bg).padding(start = RailWidth + 52.dp, top = 52.dp, end = 52.dp)) {
        Text("WHICH SYSTEM IS THIS FOR?", style = MaterialTheme.typography.labelMedium, color = pal.accent, fontSize = 14.sp, letterSpacing = 3.sp)
        Spacer(Modifier.height(8.dp))
        Text(g.fileName, style = MaterialTheme.typography.headlineLarge, color = pal.text, maxLines = 2)
        Spacer(Modifier.height(8.dp))
        Text("The file type didn't say, so pick the system once and the game moves to its row. You can change it later from here.",
            style = MaterialTheme.typography.bodyLarge, color = pal.muted, modifier = Modifier.width(820.dp))
        Spacer(Modifier.height(30.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(end = 60.dp)) {
            items(Systems.all, key = { it.id }) { s ->
                SystemCard(s.id, 0, { Library.setSystem(g.id, s.id); Toast.show("Moved to ${s.name}"); Nav.back() },
                    requester = if (s == Systems.all.first()) entry else null)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Location: ${g.location.substringAfterLast('/')}", style = MaterialTheme.typography.bodySmall, color = pal.faint, fontFamily = Outfit, fontWeight = FontWeight.Normal)
    }
}
