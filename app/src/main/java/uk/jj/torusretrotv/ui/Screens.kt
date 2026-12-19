package uk.jj.torusretrotv.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material.icons.rounded.Sort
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Scanner
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.library.Titles
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit

private enum class Sort(val label: String) { AZ("A to Z"), YEAR("Year"), RECENT("Recently played"), ADDED("Recently added") }

/** A grid of games with a header, shared by the system and collection pages. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GameGrid(games: List<Game>, entry: FocusRequester, header: @Composable () -> Unit, showSystem: Boolean = true) {
    val pal = LocalPalette.current
    var sort by rememberSaveable { mutableStateOf(Sort.AZ) }
    val prof = Store.profile
    val sorted = remember(games, sort) {
        when (sort) {
            Sort.AZ -> games.sortedBy { it.title.lowercase() }
            Sort.YEAR -> games.sortedWith(compareBy({ it.year.ifBlank { "9999" } }, { it.title }))
            Sort.RECENT -> games.sortedByDescending { prof.lastPlayed[it.id] ?: 0 }
            Sort.ADDED -> games.sortedByDescending { it.added }
        }
    }
    val lead = with(LocalDensity.current) { 90.dp.toPx() }
    val trail = with(LocalDensity.current) { 30.dp.toPx() }
    CompositionLocalProvider(LocalBringIntoViewSpec provides edgeSpec(lead, trail)) {
        LazyVerticalGrid(GridCells.Adaptive(170.dp), Modifier.fillMaxSize().focusRestorer().focusGroup(),
            contentPadding = PaddingValues(start = RailWidth + 52.dp, end = 52.dp, bottom = 80.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    header()
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${games.size} game${if (games.size == 1) "" else "s"}", color = pal.muted, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(20.dp))
                        TvSurface({ sort = Sort.entries[(sort.ordinal + 1) % Sort.entries.size] }, Modifier.height(44.dp), shape = RoundedCornerShape(22.dp),
                            color = Color.White.copy(alpha = 0.1f), focusColor = Color.White, scale = 1.05f) { f ->
                            Row(Modifier.align(Alignment.Center).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Sort, null, tint = if (f) Color(0xFF0A0C14) else pal.text, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Sort: ${sort.label}", color = if (f) Color(0xFF0A0C14) else pal.text, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            items(sorted, key = { it.id }) { g ->
                GameTile(g, { if (g.system == Scanner.UNSORTED) Nav.go(Route.Game(g.id)) else Nav.go(Route.Game(g.id)) }, Modifier.fillMaxWidth(),
                    width = 170.dp, requester = if (g == sorted.firstOrNull()) entry else null, showSystem = showSystem, onLong = { Actions.toggleFav(g) })
            }
        }
    }
}

@Composable
fun SystemScreen(id: String, entry: FocusRequester) {
    val pal = LocalPalette.current
    val sys = Systems.of(id) ?: return
    val lib by Library.data.collectAsState()
    val settings by Store.settings.flow.collectAsState()
    val games = remember(lib, settings.region) { Library.titles(Library.visible(lib.games.filter { it.system == id }), settings.region).map { it.main } }
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        SystemArt(sys, Modifier.fillMaxWidth().height(300.dp), strength = 1.1f)
        Box(Modifier.fillMaxWidth().height(300.dp).background(Brush.verticalGradient(listOf(Color.Transparent, pal.bg))))
        if (games.isEmpty()) {
            Column(Modifier.padding(start = RailWidth + 52.dp, top = 60.dp)) {
                SystemHeader(sys.id)
                Spacer(Modifier.height(28.dp))
                Text("No ${sys.name} games yet. Put them anywhere on your USB stick and add it under Add games.", style = MaterialTheme.typography.bodyLarge, color = pal.muted)
                Spacer(Modifier.height(20.dp))
                PillButton("Add games", null, { Nav.switch(Tab.ADD) }, primary = true, requester = entry)
                Spacer(Modifier.height(16.dp))
                Text("File types: " + sys.extensions.sorted().joinToString("  ") { ".$it" } + "  (and in .zip or .7z)", style = MaterialTheme.typography.bodyMedium, color = pal.faint)
            }
        } else GameGrid(games, entry, header = { Spacer(Modifier.height(40.dp)); SystemHeader(sys.id) }, showSystem = false)
    }
}

@Composable
private fun SystemHeader(id: String) {
    val pal = LocalPalette.current
    val sys = Systems.of(id) ?: return
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SystemChip(sys, big = true); Spacer(Modifier.width(12.dp))
            Text("${sys.maker.uppercase()}  ·  ${sys.year}", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium, fontSize = 13.sp)
        }
        Spacer(Modifier.height(8.dp))
        Text(sys.name, style = MaterialTheme.typography.displayMedium, color = Color.White)
        Text(sys.blurb, style = MaterialTheme.typography.bodyLarge, color = pal.text.copy(alpha = 0.8f))
    }
}

@Composable
fun SystemsScreen(entry: FocusRequester) {
    val pal = LocalPalette.current
    val lib by Library.data.collectAsState()
    val counts = remember(lib) { lib.games.groupBy { it.system }.mapValues { (_, v) -> v.map { it.group }.distinct().size } }
    Column(Modifier.fillMaxSize().background(pal.bg).padding(start = RailWidth + 52.dp, top = 48.dp)) {
        Text("Systems", style = MaterialTheme.typography.displayMedium, color = pal.text)
        Spacer(Modifier.height(6.dp))
        Text("Eleven machines, one library. Pick one to see its games.", style = MaterialTheme.typography.bodyLarge, color = pal.muted)
        Spacer(Modifier.height(30.dp))
        LazyVerticalGrid(GridCells.Adaptive(260.dp), Modifier.fillMaxSize().focusRestorer().focusGroup(), contentPadding = PaddingValues(end = 52.dp, bottom = 60.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            items(Systems.all, key = { it.id }) { s ->
                SystemCard(s.id, counts[s.id] ?: 0, { Nav.go(Route.System(s.id)) }, requester = if (s == Systems.all.first()) entry else null)
            }
        }
    }
}

/** Games for a named collection (built-in ones, or the player's own). */
fun collectionGames(key: String): List<Game> {
    val lib = Library.data.value
    val titles = Library.titles(Library.visible(lib.games), Store.settings.value.region).map { it.main }
    val p = Store.profile
    return when {
        key == "favs" -> p.favourites.mapNotNull { id -> titles.firstOrNull { it.id == id } ?: Library.game(id) }
        key == "added" -> titles.sortedByDescending { it.added }.take(60)
        key == "multi" -> titles.filter { it.players >= 2 }
        key.startsWith("decade:") -> {
            val r = when (key.substringAfter(':')) { "The 1980s" -> 1980..1989; "The 1990s" -> 1990..1999; else -> 2000..2009 }
            titles.filter { it.year.toIntOrNull() in r }
        }
        key.startsWith("genre:") -> titles.filter { it.genre.equals(key.substringAfter(':'), true) }
        key.startsWith("user:") -> p.collections.firstOrNull { it.id == key.substringAfter(':') }?.games?.mapNotNull { Library.game(it) } ?: emptyList()
        else -> emptyList()
    }
}

@Composable
fun CollectionScreen(key: String, title: String, entry: FocusRequester) {
    val pal = LocalPalette.current
    val lib by Library.data.collectAsState()
    val profiles by Store.profiles.flow.collectAsState()
    val games = remember(lib, profiles, key) { collectionGames(key) }
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        Box(Modifier.fillMaxWidth().height(300.dp).background(Brush.verticalGradient(listOf(pal.accent.copy(alpha = 0.25f), Color.Transparent))))
        if (games.isEmpty()) EmptyState(title, "Nothing here yet.", Modifier.align(Alignment.Center))
        else GameGrid(games, entry, header = {
            Spacer(Modifier.height(48.dp))
            Text("COLLECTION", style = MaterialTheme.typography.labelMedium, color = pal.accent, fontSize = 13.sp)
            Text(title, style = MaterialTheme.typography.displayMedium, color = pal.text)
        })
    }
}

@Composable
fun CollectionsScreen(entry: FocusRequester) {
    val pal = LocalPalette.current
    val lib by Library.data.collectAsState()
    val profiles by Store.profiles.flow.collectAsState()
    val items = remember(lib, profiles) {
        val titles = Library.titles(Library.visible(lib.games), Store.settings.value.region).map { it.main }
        val out = ArrayList<Triple<String, String, List<Game>>>()
        out += Triple("favs", "Favourites", collectionGames("favs"))
        out += Triple("added", "Recently added", collectionGames("added"))
        out += Triple("multi", "Play together", collectionGames("multi"))
        for (d in listOf("The 1980s", "The 1990s", "The 2000s")) out += Triple("decade:$d", d, collectionGames("decade:$d"))
        titles.map { it.genre }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(10).forEach { (genre, _) ->
            out += Triple("genre:$genre", genre, titles.filter { it.genre == genre })
        }
        Store.profile.collections.forEach { c -> out += Triple("user:${c.id}", c.name, c.games.mapNotNull { Library.game(it) }) }
        out.filter { it.third.isNotEmpty() }
    }
    Column(Modifier.fillMaxSize().background(pal.bg).padding(start = RailWidth + 52.dp, top = 48.dp)) {
        Text("Collections", style = MaterialTheme.typography.displayMedium, color = pal.text)
        Spacer(Modifier.height(6.dp))
        Text("Made for you from your library: by decade, by genre and games for more than one player.", style = MaterialTheme.typography.bodyLarge, color = pal.muted)
        Spacer(Modifier.height(30.dp))
        if (items.isEmpty()) { Text("Add some games and collections appear here.", color = pal.muted, style = MaterialTheme.typography.bodyLarge); return }
        LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.fillMaxSize().focusRestorer().focusGroup(), contentPadding = PaddingValues(end = 52.dp, bottom = 60.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            items(items, key = { it.first }) { (k, t, games) ->
                CollectionCard(t, games, { Nav.go(Route.Collection(k, t)) }, if (k == items.first().first) entry else null)
            }
        }
    }
}

@Composable
private fun CollectionCard(title: String, games: List<Game>, onClick: () -> Unit, req: FocusRequester?) {
    val pal = LocalPalette.current
    TvSurface(onClick, Modifier.fillMaxWidth().height(170.dp), shape = RoundedCornerShape(16.dp), color = pal.card, sheen = true, requester = req) { f ->
        Row(Modifier.fillMaxSize()) {
            games.take(4).forEachIndexed { i, g -> Cover(g, Modifier.weight(1f).fillMaxSize(), showTitleIfNoArt = false) }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.1f), Color.Black.copy(alpha = 0.85f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
            Text(title, color = Color.White, fontFamily = Outfit, fontWeight = FontWeight.Black, fontSize = 24.sp)
            Text("${games.size} game${if (games.size == 1) "" else "s"}", color = Color.White.copy(alpha = 0.75f), fontFamily = Outfit, fontSize = 14.sp)
        }
    }
}

@Composable
fun UnsortedScreen(entry: FocusRequester) {
    val pal = LocalPalette.current
    val lib by Library.data.collectAsState()
    val games = remember(lib) { lib.games.filter { it.system == Scanner.UNSORTED } }
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        if (games.isEmpty()) EmptyState("All sorted", "Every game has found its system.", Modifier.align(Alignment.Center))
        else GameGrid(games, entry, header = {
            Spacer(Modifier.height(48.dp))
            Text("Unsorted", style = MaterialTheme.typography.displayMedium, color = pal.text)
            Text("These files could belong to more than one system. Open one and pick its system.", style = MaterialTheme.typography.bodyLarge, color = pal.muted)
        }, showSystem = false)
    }
}

// ---------------------------------------------------------------- search

/** A remote-friendly keyboard: a grid of letters and digits, with space, delete and voice. */
@Composable
fun Keyboard(text: String, onText: (String) -> Unit, modifier: Modifier = Modifier, entry: FocusRequester? = null, onVoice: (() -> Unit)? = null) {
    val pal = LocalPalette.current
    val keys = listOf("ABCDEF", "GHIJKL", "MNOPQR", "STUVWX", "YZ1234", "567890")
    Column(modifier.focusRestorer().focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { c, ch ->
                    TvSurface({ onText(text + ch.lowercase()) }, Modifier.size(52.dp), shape = RoundedCornerShape(12.dp), color = pal.card, focusColor = Color.White,
                        scale = 1.12f, requester = if (r == 0 && c == 0) entry else null, glow = false) { f ->
                        Text(ch.toString(), color = if (f) Color(0xFF0A0C14) else pal.text, fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.align(Alignment.Center))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyWide(Icons.Rounded.SpaceBar, 112.dp) { onText("$text ") }
            KeyWide(Icons.AutoMirrored.Rounded.Backspace, 112.dp) { onText(text.dropLast(1)) }
            if (onVoice != null) KeyWide(Icons.Rounded.Mic, 112.dp, onVoice)
        }
    }
}

@Composable
private fun KeyWide(icon: androidx.compose.ui.graphics.vector.ImageVector, w: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val pal = LocalPalette.current
    TvSurface(onClick, Modifier.width(w).height(52.dp), shape = RoundedCornerShape(12.dp), color = pal.card, focusColor = Color.White, scale = 1.08f, glow = false) { f ->
        Icon(icon, null, tint = if (f) Color(0xFF0A0C14) else pal.text, modifier = Modifier.align(Alignment.Center).size(24.dp))
    }
}

object VoiceSearch { var result by mutableStateOf<String?>(null); const val REQ = 4201 }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(entry: FocusRequester) {
    val pal = LocalPalette.current
    val ctx = LocalContext.current
    var q by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(VoiceSearch.result) { VoiceSearch.result?.let { q = it.lowercase(); VoiceSearch.result = null } }
    val lib by Library.data.collectAsState()
    val settings by Store.settings.flow.collectAsState()
    val titles = remember(lib, settings.region) { Library.titles(Library.visible(lib.games), settings.region).map { it.main } }
    val results = remember(q, titles) {
        val k = Titles.key(q)
        if (k.isBlank()) emptyList() else titles.map { g ->
            val t = Titles.key(g.title)
            val score = when { t.startsWith(k) -> 0; t.contains(k) -> 1; Titles.key(g.publisher + g.genre + (g.gameSystem?.name ?: "")).contains(k) -> 2; else -> 9 }
            g to score
        }.filter { it.second < 9 }.sortedWith(compareBy({ it.second }, { it.first.title })).map { it.first }.take(60)
    }
    val voice = remember { Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a game") }
    val canVoice = remember { voice.resolveActivity(ctx.packageManager) != null }
    Row(Modifier.fillMaxSize().background(pal.bg).padding(start = RailWidth + 52.dp, top = 48.dp)) {
        Column(Modifier.width(420.dp)) {
            Text("Search", style = MaterialTheme.typography.displayMedium, color = pal.text)
            Spacer(Modifier.height(16.dp))
            Box(Modifier.width(400.dp).height(58.dp).background(pal.card, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp), contentAlignment = Alignment.CenterStart) {
                Text(q.ifBlank { "Type a title, system or genre" }, color = if (q.isBlank()) pal.faint else pal.text, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
            }
            Spacer(Modifier.height(18.dp))
            Keyboard(q, { q = it }, entry = entry, onVoice = if (canVoice) ({ (ctx as? Activity)?.startActivityForResult(voice, VoiceSearch.REQ) }) else null)
        }
        Spacer(Modifier.width(36.dp))
        Column(Modifier.weight(1f)) {
            if (q.isBlank()) {
                Spacer(Modifier.height(80.dp))
                Text("Start typing and matching games appear here.", color = pal.muted, style = MaterialTheme.typography.bodyLarge)
            } else if (results.isEmpty()) {
                Spacer(Modifier.height(80.dp))
                Text("Nothing matches \"$q\".", color = pal.muted, style = MaterialTheme.typography.bodyLarge)
            } else {
                Spacer(Modifier.height(90.dp))
                LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.fillMaxSize().focusRestorer().focusGroup(), contentPadding = PaddingValues(end = 52.dp, bottom = 80.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    items(results, key = { it.id }) { g -> GameTile(g, { Nav.go(Route.Game(g.id)) }, Modifier.fillMaxWidth(), width = 160.dp) }
                }
            }
        }
    }
}

@Suppress("unused") @Composable private fun RowOf(games: List<Game>) { LazyRow { items(games) { GameTile(it, {}) } } }
