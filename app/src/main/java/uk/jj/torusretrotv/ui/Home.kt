package uk.jj.torusretrotv.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Saves
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.library.Title
import uk.jj.torusretrotv.ui.theme.LocalLightMotion
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit

/** A row on the home screen. */
data class Shelf(val key: String, val title: String, val games: List<Game>, val wide: Boolean = false, val system: String? = null, val more: Route? = null, val total: Int = games.size)

/**
 * Games listed for more than one player on a system that has more than one controller port. (Handheld link-cable
 * games and the like need two machines, so they aren't offered here; the catalogue's count can include taking turns.)
 */
fun multiplayer(g: Game): Boolean = g.players >= 2 && (g.gameSystem?.maxPlayers ?: 1) >= 2

/** Builds the home screen's rows from the library and the current profile. */
fun shelves(lib: Shown, maxPerRow: Int = 24): List<Shelf> {
    val p = Store.profile
    val byId = lib.byId
    val all = lib.games
    val out = ArrayList<Shelf>()
    // History and favourites only bring back games this profile may see (a profile made Kids later doesn't get old ones back).
    val cont = p.recent.mapNotNull { id -> byId[id] ?: Library.visibleGame(id) }.distinctBy { it.id }.filter { it.system != Scanner.UNSORTED }
    if (cont.isNotEmpty()) out += Shelf("continue", "Continue playing", cont.take(12), wide = true)
    val favs = p.favourites.mapNotNull { byId[it] ?: Library.visibleGame(it) }.distinctBy { it.id }
    if (favs.isNotEmpty()) out += Shelf("favs", "Favourites", favs.take(maxPerRow), more = Route.Collection("favs", "Favourites"))
    val recentAdd = all.filter { it.system != Scanner.UNSORTED }.sortedByDescending { it.added }.take(maxPerRow)
    if (recentAdd.size >= 6 && all.size > 12) out += Shelf("added", "Recently added", recentAdd, more = Route.Collection("added", "Recently added"))
    for (s in Systems.all) {
        val games = lib.bySystem[s.id] ?: emptyList()
        if (games.isNotEmpty()) out += Shelf("sys:${s.id}", s.name, games.take(maxPerRow), system = s.id, more = Route.System(s.id), total = games.size)
    }
    val multi = all.filter(::multiplayer)
    if (multi.size >= 6) out += Shelf("multi", "More than one player", multi.shuffled(java.util.Random(7)).take(maxPerRow), more = Route.Collection("multi", "More than one player"))
    for ((label, test) in listOf("The 1980s" to { y: Int -> y in 1980..1989 }, "The 1990s" to { y: Int -> y in 1990..1999 }, "The 2000s" to { y: Int -> y in 2000..2009 })) {
        val d = all.filter { it.year.toIntOrNull()?.let(test) == true }
        if (d.size >= 8) out += Shelf("decade:$label", label, d.shuffled(java.util.Random(label.hashCode().toLong())).take(maxPerRow), more = Route.Collection("decade:$label", label))
    }
    val unsorted = all.filter { it.system == Scanner.UNSORTED }
    if (unsorted.isNotEmpty()) out += Shelf("unsorted", "Unsorted", unsorted.take(maxPerRow), more = Route.Unsorted)
    return out
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(entry: FocusRequester) {
    val pal = LocalPalette.current
    val profiles by Store.profiles.flow.collectAsState()
    val lib = shown()
    if (lib != null && lib.titles.isEmpty()) { LateFocus(entry); Welcome(entry); return }
    val rows = worked(lib, profiles) { lib?.let { shelves(it) } ?: emptyList() }
    // The first moment after opening, while the rows are put together.
    if (lib == null || rows.isNullOrEmpty()) { Box(Modifier.fillMaxSize().background(pal.bg)); return }
    LateFocus(entry)
    var hero by remember { mutableStateOf(rows.firstOrNull()?.games?.firstOrNull()) }
    var pending by remember { mutableStateOf<Game?>(null) }
    LaunchedEffect(pending) { val p = pending ?: return@LaunchedEffect; delay(160); hero = p }
    LaunchedEffect(rows) { Covers.fetch(rows.flatMap { it.games }.distinctBy { it.id }) }

    BoxWithConstraints(Modifier.fillMaxSize().background(pal.bg)) {
        val heroH = maxHeight * 0.47f
        Backdrop(hero, Modifier.fillMaxSize())
        HeroInfo(hero, Modifier.padding(start = RailWidth + 52.dp, top = 40.dp).width(maxWidth * 0.5f).height(heroH - 40.dp))
        val lead = with(LocalDensity.current) { 52.dp.toPx() }
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivotSpec(lead)) {
            LazyColumn(Modifier.padding(top = heroH).fillMaxSize().focusRestorer().focusGroup(), contentPadding = PaddingValues(top = 8.dp, bottom = 300.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(rows, key = { it.key }) { shelf ->
                    ShelfRow(shelf, if (shelf == rows.first()) entry else null) { pending = it }
                }
            }
        }
    }
}

/** Puts the remote on a page's main button once there is one, for pages that had to wait for their games. */
@Composable
fun LateFocus(entry: FocusRequester) { LaunchedEffect(Unit) { delay(60); runCatching { entry.requestFocus() } } }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShelfRow(shelf: Shelf, entry: FocusRequester?, onHero: (Game) -> Unit) {
    val pal = LocalPalette.current
    val profiles by Store.profiles.flow.collectAsState()
    val start = RailWidth + 52.dp
    Column {
        Row(Modifier.padding(start = start, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            shelf.system?.let { Systems.of(it) }?.let { SystemChip(it, big = true); Spacer(Modifier.width(12.dp)) }
            Text(shelf.title, style = MaterialTheme.typography.headlineSmall, color = pal.text)
            if (shelf.system != null) { Spacer(Modifier.width(10.dp)); Text("${shelf.total}", style = MaterialTheme.typography.titleMedium, color = pal.faint) }
        }
        val lead = with(LocalDensity.current) { start.toPx() }
        val trail = with(LocalDensity.current) { 120.dp.toPx() }
        CompositionLocalProvider(LocalBringIntoViewSpec provides edgeSpec(lead, trail)) {
            LazyRow(Modifier.focusRestorer().focusGroup(), contentPadding = PaddingValues(start = start, end = 80.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                items(shelf.games, key = { it.id }) { g ->
                    val first = g == shelf.games.first()
                    val req = if (first) entry else null
                    if (shelf.wide) {
                        ContinueTile(g, Store.profile.lastPlayed[g.id] ?: 0, { Actions.resumeOrOpen(g) }, requester = req,
                            onFocus = { if (it) onHero(g) }, onLong = { Nav.go(Route.Game(g.id)) })
                    } else {
                        GameTile(g, { Nav.go(Route.Game(g.id)) }, width = 150.dp, requester = req, showSystem = shelf.system == null,
                            onFocus = { if (it) onHero(g) }, onLong = { Actions.toggleFav(g) })
                    }
                }
                if (shelf.more != null && shelf.games.size >= 6) item(key = "more") { MoreTile(shelf) }
            }
        }
    }
}

@Composable
private fun MoreTile(shelf: Shelf) {
    val pal = LocalPalette.current
    val sys = shelf.system?.let { Systems.of(it) }
    TvSurface({ shelf.more?.let { Nav.go(it) } }, Modifier.width(150.dp).height(203.dp), shape = RoundedCornerShape(12.dp), color = pal.card, glowColor = sys?.c1) { f ->
        if (sys != null) SystemArt(sys, Modifier.fillMaxSize(), strength = if (f) 1.2f else 0.6f)
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.ArrowForward, null, tint = Color.White, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(8.dp))
            Text("See all", color = Color.White, fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
    }
}

/** The big picture behind the home screen: a gameplay shot, else the blurred cover, else the system's artwork. Drifts slowly. */
@Composable
fun Backdrop(g: Game?, modifier: Modifier) {
    val pal = LocalPalette.current
    val light = LocalLightMotion.current
    val v by Covers.version.collectAsState()
    val drift = if (light) 0f else rememberInfiniteTransition(label = "kb").animateFloat(0f, 1f, infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Reverse), label = "d").value
    Box(modifier) {
        AnimatedContent(g, transitionSpec = { fadeIn(tween(650)) togetherWith fadeOut(tween(650)) }, label = "bd", contentKey = { it?.id to v }) { game ->
            Box(Modifier.fillMaxSize()) {
                if (game != null) {
                    val snap = remember(game.id, v) { Covers.local(game, Covers.Kind.SNAP) }
                    val box = remember(game.id, v) { Covers.local(game, Covers.Kind.BOX) }
                    val sys = game.gameSystem
                    val tint = Covers.tint(game)
                    val base = tint?.let { Color(it.dark) } ?: sys?.c3 ?: pal.bg2
                    Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(base.copy(alpha = 0.9f), pal.bg))))
                    if (sys != null && tint != null) Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(tint.main).copy(alpha = 0.38f), Color.Transparent), radius = 1400f)))
                    val pic = Modifier.fillMaxWidth(0.72f).fillMaxHeight(0.72f).align(Alignment.TopEnd).graphicsLayer {
                        val s = 1.06f + drift * 0.06f; scaleX = s; scaleY = s; translationX = -drift * 30f
                    }
                    when {
                        snap != null -> AsyncImage(snap, null, pic, contentScale = ContentScale.Crop)
                        box != null -> BlurImage(box, pic, 0.85f)
                        sys != null -> SystemArt(sys, pic, t = drift, strength = 1.2f)
                    }
                    if (snap == null && box != null) AsyncImage(box, null, Modifier.align(Alignment.TopEnd).padding(top = 46.dp, end = 90.dp).height(250.dp).width(250.dp)
                        .graphicsLayer { rotationY = -8f; cameraDistance = 22f }.shadow(30.dp, RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
                } else Box(Modifier.fillMaxSize().background(pal.bg))
            }
        }
        Box(Modifier.fillMaxSize().heroScrim(pal.bg))
    }
}

@Composable
fun HeroInfo(g: Game?, modifier: Modifier) {
    val pal = LocalPalette.current
    AnimatedContent(g, modifier, transitionSpec = { (fadeIn(tween(420)) togetherWith fadeOut(tween(240))) }, label = "hero", contentKey = { it?.id }) { game ->
        if (game == null) return@AnimatedContent
        val sys = game.gameSystem
        val prof = Store.profile
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (sys != null) { SystemChip(sys, big = true); Spacer(Modifier.width(12.dp)) }
                Text(listOf(sys?.maker ?: "", game.year).filter { it.isNotBlank() }.joinToString("  ·  ").uppercase(),
                    color = pal.muted, style = MaterialTheme.typography.labelMedium, fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text(game.title, style = MaterialTheme.typography.displayMedium, color = pal.text, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 52.sp)
            Spacer(Modifier.height(10.dp))
            val meta = listOf(game.genre, Fmt.players(game.players, game.gameSystem?.maxPlayers), game.publisher.ifBlank { game.developer }, game.region).filter { it.isNotBlank() }
            if (meta.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { meta.take(4).forEach { Tag(it, bg = Color.White.copy(alpha = 0.12f), fg = pal.text) } }
            Spacer(Modifier.height(12.dp))
            val played = prof.playSeconds[game.id] ?: 0
            val line = when {
                Store.settings.value.resume != uk.jj.torusretrotv.core.ResumeMode.OFF && Saves.hasResume(game) -> "Ready to carry on where you left off · ${Fmt.ago(prof.lastPlayed[game.id] ?: 0)}"
                played > 0 -> "Played for ${Fmt.playTime(played)}"
                else -> sys?.blurb ?: ""
            }
            Text(line, style = MaterialTheme.typography.bodyLarge, color = pal.muted, maxLines = 2)
        }
    }
}

/** The first thing a new player sees: where games can come from, and what plays. */
@Composable
fun Welcome(entry: FocusRequester) {
    val pal = LocalPalette.current
    val t = rememberInfiniteTransition(label = "w").animateFloat(0f, 1f, infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Reverse), label = "t").value
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(pal.accent.copy(alpha = 0.22f), Color.Transparent), radius = 1500f)))
        Column(Modifier.padding(start = RailWidth + 60.dp, top = 56.dp, end = 60.dp)) {
            Text("WELCOME", style = MaterialTheme.typography.labelMedium, color = pal.accent, fontSize = 14.sp, letterSpacing = 4.sp)
            Spacer(Modifier.height(6.dp))
            Text("Let's bring your games in", style = MaterialTheme.typography.displayMedium, color = pal.text)
            Spacer(Modifier.height(10.dp))
            Text("Plug in a USB stick with your games on it. Torus Retro TV finds every game, works out which system it's for, names it and lays it all out here. Games are played where they are; zipped and network games are unpacked into the TV's own storage first. If Download covers is on, only a game's catalogue name is sent to fetch its picture (you can switch that off in Settings).",
                style = MaterialTheme.typography.bodyLarge, color = pal.muted, modifier = Modifier.width(760.dp))
            Spacer(Modifier.height(26.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // Kids profiles can't add games: a grown-up does that from their own profile.
                if (!Store.profile.kids) PillButton("Add a USB drive", Icons.Rounded.ArrowForward, { Nav.switch(Tab.ADD) }, primary = true, requester = entry)
                else Text("Ask a grown-up to add games from their profile.", style = MaterialTheme.typography.titleLarge, color = pal.text)
            }
        }
        LazyRow(Modifier.align(Alignment.BottomStart).padding(bottom = 36.dp), contentPadding = PaddingValues(start = RailWidth + 60.dp, end = 60.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            items(Systems.all, key = { it.id }) { s ->
                SystemCard(s.id, 0, { Nav.go(Route.System(s.id)) })
            }
        }
        @Suppress("UNUSED_EXPRESSION") t
    }
}
