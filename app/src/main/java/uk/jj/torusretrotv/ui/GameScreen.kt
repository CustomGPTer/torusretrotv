package uk.jj.torusretrotv.ui

import androidx.compose.material.icons.rounded.Delete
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
import androidx.compose.material.icons.rounded.ChildCare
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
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
import uk.jj.torusretrotv.emu.EarlierSaves
import uk.jj.torusretrotv.emu.Saves
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit

/** What OK and the hero buttons do with a game. */
object Actions {
    /**
     * Starts a game. One decision for every way in (game page, Continue, phone): the resume point is used when resume
     * is Automatic and it's current, or when the player chose Resume ([chosen]); never when it's Off or [fresh].
     */
    fun play(g: Game, slot: Int = 0, fresh: Boolean = false, chosen: Boolean = false) {
        if (!Library.allowed(g)) { Toast.show("That game isn't available on this profile."); return }
        if (!Library.isOnline(g)) { Toast.show(offlineAdvice(g)); return }
        if (g.system == Scanner.UNSORTED) { Nav.go(Route.Game(g.id)); return }
        missingFirmware(g)?.let { Toast.show(it); return }
        // A slot, or Resume itself, brings its own in-game save with it. Otherwise saves set aside by 1.0.5 and 1.0.6 are sorted out first.
        if (slot > 0 || chosen) { launch(g, slot, fresh, chosen); return }
        scope.launch {
            when (val found = withContext(Dispatchers.IO) { EarlierSaves.check(g, resuming = useResume(g, slot, fresh, chosen)) }) {
                EarlierSaves.Found.Nothing -> launch(g, slot, fresh, chosen)
                EarlierSaves.Found.PutBack -> { Toast.show("Your earlier in-game save is back"); launch(g, slot, fresh, chosen) }
                is EarlierSaves.Found.Ask -> PickSave.ask = PickSave.Ask(g, found.saves, starting = true) { s ->
                    if (!EarlierSaves.use(g, s)) Toast.show("That save couldn't be put in place, so nothing was changed.")
                    launch(g, slot, fresh, chosen)
                }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun launch(g: Game, slot: Int, fresh: Boolean, chosen: Boolean) {
        uk.jj.torusretrotv.core.Sound.play(uk.jj.torusretrotv.core.Sound.Fx.LAUNCH)
        uk.jj.torusretrotv.MainActivity.current?.launchGame(g, slot, resume = useResume(g, slot, fresh, chosen))
    }

    /** From the game's page: swap which in-game save the game uses. */
    fun pickSave(g: Game, done: () -> Unit) {
        PickSave.ask = PickSave.Ask(g, EarlierSaves.all(g), starting = false) { s ->
            if (s.current) return@Ask
            Toast.show(if (EarlierSaves.use(g, s)) "That save is in place. Choose Start again to play it." else "That save couldn't be put in place, so nothing was changed.")
            done()
        }
    }

    /** From the game's page: deletes everything the profile in use has saved for it, after asking. */
    fun deleteSaves(g: Game, done: () -> Unit) {
        val who = Store.profile.name
        Confirm.show(Confirm.Ask("Delete $who's saves for ${g.title}?", "The place to resume from, every slot and the in-game save go from this TV for good. The game stays, and so do other profiles' saves.", "Delete saves", danger = true) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { Saves.deleteGame(g) }
                Toast.show(if (ok) "Saves deleted" else "Some saves couldn't be deleted. Try again.")
                done()
            }
        })
    }

    fun useResume(g: Game, slot: Int = 0, fresh: Boolean = false, chosen: Boolean = false): Boolean {
        val mode = Store.settings.value.resume
        if (fresh || slot > 0 || mode == uk.jj.torusretrotv.core.ResumeMode.OFF || !Saves.hasResume(g)) return false
        return chosen || (mode == uk.jj.torusretrotv.core.ResumeMode.AUTO && Saves.freshResume(g))
    }

    /** Continue playing: straight back in when resume is Automatic; otherwise the game page, where Resume or Start again is chosen. */
    fun resumeOrOpen(g: Game) = if (Store.settings.value.resume == uk.jj.torusretrotv.core.ResumeMode.AUTO && Saves.freshResume(g)) play(g) else Nav.go(Route.Game(g.id))

    /** What to do when a game's source can't be reached, by the kind of source it is. */
    fun offlineAdvice(g: Game): String = when (Library.data.value.sources.firstOrNull { it.id == g.source }?.kind) {
        uk.jj.torusretrotv.library.SourceKind.NETWORK -> "The network folder for ${g.title} can't be reached. Check the computer or NAS is on, then try again."
        uk.jj.torusretrotv.library.SourceKind.FOLDER -> "The folder for ${g.title} can't be opened. Add it again under Add games to renew access."
        else -> "Plug the USB drive back in to play ${g.title}."
    }

    /** A disk format that needs firmware the TV hasn't got yet: what to do, before the engine fails without saying why. */
    fun missingFirmware(g: Game): String? {
        val ext = g.fileName.substringAfterLast('.', "").lowercase()
        val need = when { g.system == "nes" && ext == "fds" -> "disksys.rom"; g.system == "n64" && ext == "ndd" -> "IPL.n64"; else -> return null }
        val sys = g.gameSystem ?: return null
        val bios = sys.bios.firstOrNull { it.file == need } ?: return null
        return if (uk.jj.torusretrotv.library.BiosFiles.present(bios)) null else "This disk game needs the ${bios.label.substringBefore(" (")} file ($need). Put it on your USB drive and look for new games, then try again."
    }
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
    // Only games this profile may see open here, however they were reached (history, favourites, a phone).
    val g = remember(lib, id, profiles) { Library.visibleGame(id) } ?: run { EmptyState("Game not found", "It may have been removed from the library, or isn't available on this profile."); return }
    var choosing by remember(id) { mutableStateOf(false) }
    BackHandler(enabled = choosing) { choosing = false }
    val kids = Store.profile.kids
    if (g.system == Scanner.UNSORTED && kids) { EmptyState(g.title, "A grown-up needs to pick this game's system first, from their own profile."); return }
    if (g.system == Scanner.UNSORTED || choosing) { ChooseSystem(g, entry, change = g.system != Scanner.UNSORTED) { choosing = false }; return }
    val sys = g.gameSystem!!
    val versions = shown()?.versions(id)?.ifEmpty { null } ?: listOf(g)
    val fav = remember(profiles, id) { id in Store.profile.favourites }
    // Goes up when a game ends, so what's offered below is always from after the last time it was played.
    val v by Covers.version.collectAsState()
    /** Goes up when saves are swapped or deleted here. */
    var swaps by remember(id) { mutableStateOf(0) }
    val hasResume = remember(id, profiles, settings.resume, v, swaps) { settings.resume != uk.jj.torusretrotv.core.ResumeMode.OFF && Saves.hasResume(g) }
    val box = remember(g.id, v) { Covers.local(g, Covers.Kind.BOX) }
    LaunchedEffect(g.id) { Covers.fetch(listOf(g), listOf(Covers.Kind.BOX, Covers.Kind.SNAP, Covers.Kind.TITLE)) }
    val saved = remember(id, profiles, v, swaps) { Saves.any(g) }
    // Buttons come and go with the saves (Play becomes Resume after a game, Delete saves goes once used): the remote stays on the main one.
    LaunchedEffect(g.id, hasResume, saved) { kotlinx.coroutines.delay(60); runCatching { entry.requestFocus() } }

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
                    listOf(g.year, g.genre, Fmt.players(g.players, g.gameSystem?.maxPlayers), g.region).filter { it.isNotBlank() }.forEach { Tag(it, fg = pal.text) }
                    if (!g.known) Tag("Not in the catalogue", bg = pal.warn.copy(alpha = 0.25f), fg = pal.warn)
                }
                Spacer(Modifier.height(26.dp))
                // Wraps onto a second line on narrow screens or with large text, rather than clipping a button.
                androidx.compose.foundation.layout.FlowRow(Modifier.focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (hasResume) {
                        PillButton("Resume", Icons.Rounded.PlayArrow, { Actions.play(g, chosen = true) }, primary = true, requester = entry)
                        PillButton("Start again", Icons.Rounded.Replay, { Actions.play(g, fresh = true) })
                    } else PillButton("Play", Icons.Rounded.PlayArrow, { Actions.play(g) }, primary = true, requester = entry)
                    RoundButton(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, { Actions.toggleFav(g) }, active = fav,
                        label = if (fav) "Remove from favourites" else "Add to favourites")
                    // Game options: the wrong system can be put right here, for any game (by a grown-up: it changes the game for everyone).
                    if (!kids) RoundButton(Icons.Rounded.Tune, { choosing = true }, label = "Change which system this game is for")
                    // A grown-up can let one game through on Kids profiles whatever its rating.
                    if (!Store.profile.kids && Store.profiles.value.list.any { it.kids }) {
                        val allowed = Store.profiles.value.list.filter { it.kids }.all { g.id in it.approved }
                        RoundButton(Icons.Rounded.ChildCare, {
                            Store.profiles.update { ps -> ps.copy(list = ps.list.map { p -> if (!p.kids) p else p.copy(approved = if (allowed) p.approved - g.id else (p.approved + g.id).distinct()) }) }
                            Toast.show(if (allowed) "${g.title} is no longer allowed on Kids profiles" else "${g.title} is allowed on Kids profiles")
                        }, active = allowed, label = if (allowed) "Stop allowing on Kids profiles" else "Allow on Kids profiles")
                    }
                }
                Spacer(Modifier.height(30.dp))
                Details(g)
                val slots = remember(id, profiles, v, swaps) { Saves.slots(g) }
                if (slots.isNotEmpty()) {
                    Spacer(Modifier.height(26.dp))
                    SectionTitle("Saved games", extra = "${slots.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(end = 40.dp)) {
                        items(slots, key = { it.first }) { (n, at) -> SlotTile(g, n, at) }
                    }
                }
                val swappable = remember(id, profiles, v, swaps) { EarlierSaves.any(g) }
                if (saved) {
                    Spacer(Modifier.height(26.dp))
                    SectionTitle("Your saves for this game")
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (swappable) PillButton("Swap in-game save", Icons.Rounded.Replay, { Actions.pickSave(g) { swaps++ } })
                        PillButton("Delete saves", Icons.Rounded.Delete, { Actions.deleteSaves(g) { swaps++ } })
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
private fun ChooseSystem(g: Game, entry: FocusRequester, change: Boolean = false, done: () -> Unit = {}) {
    val pal = LocalPalette.current
    LaunchedEffect(g.id) { runCatching { entry.requestFocus() } }
    Column(Modifier.fillMaxSize().background(pal.bg).padding(start = RailWidth + 52.dp, top = 52.dp, end = 52.dp)) {
        Text("WHICH SYSTEM IS THIS FOR?", style = MaterialTheme.typography.labelMedium, color = pal.accent, fontSize = 14.sp, letterSpacing = 3.sp)
        Spacer(Modifier.height(8.dp))
        Text(g.fileName, style = MaterialTheme.typography.headlineLarge, color = pal.text, maxLines = 2)
        Spacer(Modifier.height(8.dp))
        Text(if (change) "If this game went to the wrong system, pick the right one. Its saves, favourites and history move with it. Back keeps it where it is."
            else "The file type didn't say, so pick the system once and the game moves to its row. You can change it later from the game's page.",
            style = MaterialTheme.typography.bodyLarge, color = pal.muted, modifier = Modifier.width(820.dp))
        Spacer(Modifier.height(30.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(end = 60.dp)) {
            items(Systems.all, key = { it.id }) { s ->
                SystemCard(s.id, 0, { val nid = Library.setSystem(g.id, s.id); Toast.show("Moved to ${s.name}"); if (change && nid != null) { done(); Nav.replace(Route.Game(nid)) } else Nav.back() },
                    requester = if (s == Systems.all.first()) entry else null)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Location: ${g.location.substringAfterLast('/')}", style = MaterialTheme.typography.bodySmall, color = pal.faint, fontFamily = Outfit, fontWeight = FontWeight.Normal)
    }
}
