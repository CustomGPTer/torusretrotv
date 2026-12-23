package uk.jj.torusretrotv.emu

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Tv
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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Look
import uk.jj.torusretrotv.ui.Fmt
import uk.jj.torusretrotv.ui.OptionRow
import uk.jj.torusretrotv.ui.PillButton
import uk.jj.torusretrotv.ui.SystemArt
import uk.jj.torusretrotv.ui.SystemChip
import uk.jj.torusretrotv.ui.Tag
import uk.jj.torusretrotv.ui.TvSurface
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit
import uk.jj.torusretrotv.ui.theme.RetroTheme

fun lookName(l: Look) = when (l) { Look.CRT -> "TV scanlines"; Look.LCD -> "Handheld screen"; Look.SHARP -> "Sharp pixels"; Look.SMOOTH -> "Smooth" }

@Composable
fun GameOverlay(a: GameActivity) {
    val s = Store.settings.value
    RetroTheme(s.theme, s.lightMotion) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            GameActivity.gameView.value?.let { v -> AndroidView({ v }, Modifier.fillMaxSize()) }
            when (a.phase) {
                GameActivity.Phase.LOADING -> Loading(a)
                GameActivity.Phase.FAILED -> Failed(a)
                GameActivity.Phase.PLAYING -> {}
            }
            AnimatedVisibility(a.hint && a.phase == GameActivity.Phase.PLAYING, Modifier.align(Alignment.BottomStart).padding(40.dp), enter = fadeIn(), exit = fadeOut()) { Hint(a) }
            Row(Modifier.align(Alignment.TopEnd).padding(28.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (a.fastForward) Badge(Icons.Rounded.FastForward, "Fast")
                if (a.rewinding) Badge(Icons.Rounded.FastRewind, "Rewind")
            }
            AnimatedVisibility(a.menuOpen, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) { Menu(a) }
            if (a.leaving) Box(Modifier.align(Alignment.Center).clip(RoundedCornerShape(26.dp)).background(Color(0xF0141828)).padding(horizontal = 30.dp, vertical = 16.dp)) {
                Text("Saving…", color = Color.White, style = MaterialTheme.typography.titleLarge)
            }
            a.leaveProblem?.let { LeaveProblem(a, it) }
            AnimatedVisibility(a.toast != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 46.dp), enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.clip(RoundedCornerShape(26.dp)).background(Color(0xE6141828)).padding(horizontal = 26.dp, vertical = 12.dp)) {
                    Text(a.toast ?: "", color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun Badge(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xCC0A0C14)).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(6.dp))
        Text(text, color = Color.White, fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
private fun Loading(a: GameActivity) {
    val t = rememberInfiniteTransition(label = "l").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "t").value
    Box(Modifier.fillMaxSize()) {
        SystemArt(a.sys, Modifier.fillMaxSize(), t = t, strength = 1.2f)
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)), radius = 1600f)))
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
            // The cover if it's already on the TV; never a reason for the game not to start.
            val box = remember { runCatching { Covers.local(a.game, Covers.Kind.BOX) }.getOrNull() }
            if (box != null) { AsyncImage(box, null, Modifier.height(260.dp).width(200.dp), contentScale = ContentScale.Fit); Spacer(Modifier.width(40.dp)) }
            Column {
                SystemChip(a.sys, big = true)
                Spacer(Modifier.height(10.dp))
                Text(a.game.title, color = Color.White, style = MaterialTheme.typography.displayMedium, maxLines = 2)
                Spacer(Modifier.height(16.dp))
                Box(Modifier.width(420.dp).height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f))) {
                    if (a.loadingProgress >= 0f) Box(Modifier.fillMaxWidth(a.loadingProgress.coerceIn(0.02f, 1f)).fillMaxHeight().background(Color.White))
                    // A fixed-size segment that slides across the (clipped) track, so it never shrinks away.
                    else Box(Modifier.width(126.dp).fillMaxHeight().offset(x = (-126 + t * 546).dp).clip(CircleShape).background(Color.White))
                }
                Spacer(Modifier.height(10.dp))
                Text(a.loadingText, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun Failed(a: GameActivity) {
    val req = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { req.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Color(0xF00A0C14)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(720.dp)) {
            Text("This game didn't start", color = Color.White, style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(10.dp))
            Text(a.error ?: "", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(26.dp))
            PillButton("Back to the library", null, { a.finish() }, primary = true, requester = req)
        }
    }
}

@Composable
private fun Hint(a: GameActivity) {
    val parts = buildList {
        add("Back, or Select + Start  Menu")
        if (Engines.triggersFree(a.sys)) { add("Hold R2  Fast-forward"); if (Engines.canRewind(a.sys) && Store.settings.value.rewind) add("Hold L2  Rewind") }
        else add("Right stick click  Fast-forward")
    }
    Row(Modifier.clip(RoundedCornerShape(24.dp)).background(Color(0xCC0A0C14)).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Gamepad, null, tint = Color.White, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(12.dp))
        Text(parts.joinToString("   ·   "), color = Color.White, style = MaterialTheme.typography.titleSmall)
    }
}

private enum class Panel { MAIN, SAVE, LOAD, LOOK, DISC, CONTROLS, RESTART, OVERWRITE }

/** The in-game menu: the game pauses behind it; Back returns to it. */
@Composable
private fun Menu(a: GameActivity) {
    val pal = LocalPalette.current
    var panel by remember { mutableStateOf(Panel.MAIN) }
    val first = remember(panel) { FocusRequester() }
    LaunchedEffect(panel, a.menuOpen) { delay(60); runCatching { first.requestFocus() } }
    var overwrite by remember { mutableStateOf(0) }
    LaunchedEffect(a.menuOpen) { if (!a.menuOpen) panel = Panel.MAIN }
    // Back on a sub-page goes back a step (a question back to its page, a page to the main list); on the main list it closes the menu.
    androidx.compose.runtime.DisposableEffect(Unit) {
        a.menuBack = { when (panel) { Panel.MAIN -> false; Panel.OVERWRITE -> { panel = Panel.SAVE; true }; else -> { panel = Panel.MAIN; true } } }
        onDispose { a.menuBack = null }
    }
    val slots = panel == Panel.SAVE || panel == Panel.LOAD
    val listWidth by animateDpAsState(if (slots) 320.dp else 420.dp, tween(220), label = "menuWidth")
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xF7070912), Color(0xEB070912), Color(0xCC070912))))) {
        Row(Modifier.fillMaxSize().padding(start = 64.dp, top = 44.dp, end = 64.dp, bottom = 40.dp)) {
            Column(Modifier.width(listWidth).fillMaxHeight().focusRestorer().focusGroup().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (panel) {
                    Panel.MAIN -> {
                        OptionRow("Carry on", "", { a.closeMenu() }, icon = Icons.Rounded.PlayArrow, requester = first, compact = true)
                        OptionRow("Save game", "9 slots", { panel = Panel.SAVE }, icon = Icons.Rounded.Save, compact = true)
                        OptionRow("Load game", "", { panel = Panel.LOAD }, icon = Icons.Rounded.Download, compact = true)
                        OptionRow("Picture", lookName(a.look), { panel = Panel.LOOK }, icon = Icons.Rounded.Tv, compact = true)
                        if (a.discs > 1) OptionRow("Change disc", "Disc ${a.disc + 1} of ${a.discs}", { panel = Panel.DISC }, icon = Icons.Rounded.Album, compact = true)
                        OptionRow("Controls", "", { panel = Panel.CONTROLS }, icon = Icons.Rounded.Gamepad, compact = true)
                        OptionRow("Restart", "", { panel = Panel.RESTART }, icon = Icons.Rounded.RestartAlt, compact = true)
                        OptionRow("Back to the library", "", { a.quit() }, icon = Icons.AutoMirrored.Rounded.ExitToApp, compact = true,
                            subtitle = a.leaveNote)
                    }
                    // Restarting loses everything since the last save: asked first, with Cancel chosen to begin with.
                    Panel.RESTART -> {
                        OptionRow("Cancel", "", { panel = Panel.MAIN }, requester = first, compact = true, subtitle = "Keep playing from here")
                        OptionRow("Restart the game", "", { panel = Panel.MAIN; a.restart() }, icon = Icons.Rounded.RestartAlt, compact = true,
                            subtitle = "Anything since your last save is lost")
                    }
                    Panel.OVERWRITE -> {
                        OptionRow("Cancel", "", { panel = Panel.SAVE }, requester = first, compact = true, subtitle = "Keep what's in slot $overwrite")
                        OptionRow("Save over slot $overwrite", "", { val n = overwrite; panel = Panel.SAVE; a.saveSlot(n) }, icon = Icons.Rounded.Save, compact = true,
                            subtitle = "The save from ${Fmt.ago(Saves.slot(a.game, overwrite).lastModified())} is replaced")
                    }
                    Panel.LOOK -> Look.entries.forEachIndexed { i, l ->
                        OptionRow(lookName(l), if (l == a.look) "On" else "", { a.chooseLook(l) }, icon = Icons.Rounded.Tv, requester = if (i == 0) first else null, compact = true,
                            subtitle = when (l) { Look.CRT -> "Scanlines and glow, like a CRT television"; Look.LCD -> "The fine grid of a handheld's screen"; Look.SHARP -> "Crisp, square pixels"; Look.SMOOTH -> "Softened, best for 3D games" })
                    }
                    Panel.DISC -> (0 until a.discs).forEach { i ->
                        // The list stays up if the swap fails, so another try is one press away.
                        OptionRow("Disc ${i + 1}", if (i == a.disc) "In the tray" else "", { a.changeDisc(i) { ok -> if (ok) panel = Panel.MAIN } }, icon = Icons.Rounded.Album,
                            requester = if (i == 0) first else null, compact = true)
                    }
                    Panel.CONTROLS -> {
                        OptionRow("Done", "", { panel = Panel.MAIN }, requester = first, compact = true)
                        if (Players.offered(a.game)) OptionRow("Players 3 and 4", onClick = { a.chooseMultitap(!a.multitap) }, toggle = a.multitap, icon = Icons.Rounded.Gamepad, compact = true,
                            subtitle = "Plugs in a multitap the next time you start the game. Switch off if controls misbehave.")
                        Controls(a)
                    }
                    Panel.SAVE, Panel.LOAD -> OptionRow("Back", "", { panel = Panel.MAIN }, requester = first, compact = true,
                        subtitle = if (panel == Panel.SAVE) "Pick a slot to save into" else "Pick a slot to load")
                }
            }
            Spacer(Modifier.width(48.dp))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SystemChip(a.sys, big = true); Spacer(Modifier.width(12.dp))
                    Text(when (panel) { Panel.SAVE, Panel.OVERWRITE -> "SAVE GAME"; Panel.LOAD -> "LOAD GAME"; Panel.LOOK -> "PICTURE"; Panel.RESTART -> "RESTART"; else -> "PAUSED" }, color = pal.muted, style = MaterialTheme.typography.labelMedium, fontSize = 13.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text(a.game.title, color = Color.White, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(18.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (slots) Slots(a, save = panel == Panel.SAVE) { n -> overwrite = n; panel = Panel.OVERWRITE }
                    else if (panel == Panel.OVERWRITE) SlotPreview(a, overwrite)
                    else if (panel == Panel.CONTROLS && a.linkUrl != null) PhoneJoin(a.linkUrl!!)
                    else a.menuShot?.let { b ->
                        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                            // As big as fits, in the system's own shape, without spilling past the edge.
                            val w = minOf(maxWidth, maxHeight * a.sys.aspect)
                            Image(b.asImageBitmap(), null, Modifier.size(w, w / a.sys.aspect).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.FillBounds)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Slots(a: GameActivity, save: Boolean, askOverwrite: (Int) -> Unit) {
    val pal = LocalPalette.current
    val v = a.slotsVersion
    val numbers = remember(v) { Saves.slotNumbers(a.game) }
    LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        items(numbers, key = { it }) { n ->
            val f = remember(n, v) { Saves.slot(a.game, n) }
            val shot = remember(n, v) { Saves.slotShot(a.game, n).takeIf { it.exists() } }
            val used = f.exists()
            // Saving into a slot that's in use asks first.
            TvSurface({ if (save) { if (used) askOverwrite(n) else a.saveSlot(n) } else a.loadSlot(n) }, Modifier.fillMaxWidth().aspectRatio(4f / 3f), shape = RoundedCornerShape(12.dp), color = pal.card, sheen = true,
                label = "Slot $n, " + (if (used) "saved ${Fmt.ago(f.lastModified())}" else "empty")) {
                if (shot != null) AsyncImage(
                    // Keyed by time so a slot saved over shows its new picture.
                    coil3.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(shot)
                        .memoryCacheKey("${shot.path}:${shot.lastModified()}").diskCachePolicy(coil3.request.CachePolicy.DISABLED).build(),
                    null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(if (shot != null) Color.Black.copy(alpha = 0.72f) else Color.Transparent).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Slot $n", color = Color.White, fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.weight(1f))
                    Text(if (used) Fmt.ago(f.lastModified()) else if (save) "Empty" else "Nothing saved", color = Color.White.copy(alpha = 0.7f), fontFamily = Outfit, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Controls(a: GameActivity) {
    val pal = LocalPalette.current
    val rows = buildList {
        add("Back, the pad's Home button, or Select + Start" to "This menu")
        if (Engines.triggersFree(a.sys)) {
            add("Hold R2" to "Fast-forward")
            add("Hold L2" to when { !Engines.canRewind(a.sys) -> "Rewind isn't available for ${a.sys.name}"; !Store.settings.value.rewind -> "Rewind (switched off in Settings)"; else -> "Rewind" })
        } else add("Right stick click" to "Fast-forward on/off")
        add("Bottom face button" to "B on Nintendo, A on Sega, Cross on PlayStation")
        add("Remote" to "D-pad moves, OK is the main button, Menu is Start")
        when (a.sys.id) {
            "n64" -> add("Left stick" to "Analogue stick · L2 is Z · right stick is the C buttons")
            "psp" -> add("Left stick" to "Analogue nub")
            "zx", "amiga" -> { add("Select" to "Keyboard on screen"); add("Typing keyboard" to "Works as the computer's keyboard") }
        }
    }
    Column(Modifier.clip(RoundedCornerShape(14.dp)).background(pal.card).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (k, v) ->
            Row { Tag(k, bg = Color.White.copy(alpha = 0.14f)); Spacer(Modifier.width(12.dp)); Text(v, color = pal.text, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** The save about to be replaced: its picture and when it was made. */
@Composable
private fun SlotPreview(a: GameActivity, n: Int) {
    val pal = LocalPalette.current
    val shot = remember(n, a.slotsVersion) { Saves.slotShot(a.game, n).takeIf { it.exists() } }
    Column {
        if (shot != null) AsyncImage(coil3.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(shot)
            .memoryCacheKey("${shot.path}:${shot.lastModified()}").diskCachePolicy(coil3.request.CachePolicy.DISABLED).build(),
            null, Modifier.width(420.dp).aspectRatio(4f / 3f).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
        Spacer(Modifier.height(10.dp))
        Text("Slot $n · saved ${Fmt.ago(Saves.slot(a.game, n).lastModified())}", color = pal.text, style = MaterialTheme.typography.titleMedium)
    }
}

/** Leaving found something unsaved: try again, go back to the game, or leave anyway. Back to the game is chosen to begin with. */
@Composable
private fun LeaveProblem(a: GameActivity, problem: String) {
    val req = remember { FocusRequester() }
    LaunchedEffect(problem) { delay(80); runCatching { req.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Color(0xF00A0C14)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(720.dp)) {
            Text("Not everything is saved yet", color = Color.White, style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(10.dp))
            Text("$problem Your earlier save is still there.", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(26.dp))
            Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PillButton("Return to game", null, { a.stayInGame() }, primary = true, requester = req)
                PillButton("Try again", null, { a.leaveProblem = null; a.quit() })
                PillButton("Leave without saving", null, { a.leaveProblem = null; a.quit(force = true) })
            }
        }
    }
}

@Composable
private fun PhoneJoin(url: String) {
    val pal = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        uk.jj.torusretrotv.ui.QrCode(url, Modifier.size(220.dp))
        Spacer(Modifier.width(28.dp))
        Column(Modifier.width(220.dp)) {
            Text("Play with your phone", color = Color.White, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text("Scan the code, then tap Use as controller. Each phone is the next player.", color = pal.muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Suppress("unused") private val anim = slideInHorizontally() to slideOutHorizontally()
