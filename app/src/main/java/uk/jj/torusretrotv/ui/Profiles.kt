package uk.jj.torusretrotv.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.animateScrollBy
import uk.jj.torusretrotv.core.Profile
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit
import java.util.UUID

/** "Who's playing?" — big avatars; each profile has its own saves, favourites and history. */
@Composable
fun ProfilesScreen(entry: FocusRequester, startup: Boolean = false, onPicked: () -> Unit = { Nav.back() }) {
    val pal = LocalPalette.current
    val ps by Store.profiles.flow.collectAsState()
    val normal = ps.list.count { !it.kids }
    val hasKids = ps.list.any { it.kids }
    LaunchedEffect(Unit) { delay(50); runCatching { entry.requestFocus() } }
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(pal.accent.copy(alpha = 0.18f), Color.Transparent), radius = 1300f)))
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Who's playing?", style = MaterialTheme.typography.displayMedium, color = pal.text)
            Spacer(Modifier.height(44.dp))
            Row(Modifier.focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(34.dp)) {
                ps.list.forEachIndexed { i, p ->
                    ProfileBubble(p, if ((p.id == Store.profile.id) || (i == 0 && ps.list.none { it.id == Store.profile.id })) entry else null,
                        onClick = { Store.settings.update { it.copy(profile = p.id) }; onPicked() },
                        onLong = { Nav.go(Route.EditProfile(p.id)) })
                }
                if (normal < 4 || !hasKids) AddBubble {
                    val kids = normal >= 4
                    val id = UUID.randomUUID().toString().take(6)
                    Store.profiles.update { it.copy(list = it.list + Profile(id, if (kids) "Kids" else "Player ${normal + 1}", ps.list.size, kids)) }
                    Nav.go(Route.EditProfile(id))
                }
            }
            Spacer(Modifier.height(40.dp))
            Text(if (startup) "Hold OK on a profile to change it" else "Hold OK on a profile to rename it, change its colour, make it a Kids profile or remove it",
                style = MaterialTheme.typography.bodyMedium, color = pal.faint)
        }
    }
}

@Composable
private fun ProfileBubble(p: Profile, req: FocusRequester?, onClick: () -> Unit, onLong: () -> Unit) {
    val pal = LocalPalette.current
    var f by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        TvSurface(onClick, Modifier.size(150.dp), shape = CircleShape, scale = 1.12f, requester = req, onLong = onLong, onFocus = { f = it },
            glowColor = profileColours[p.colour.mod(profileColours.size)]) {
            Avatar(p.name, p.colour, 150.dp, kids = p.kids)
        }
        Spacer(Modifier.height(16.dp))
        Text(p.name, style = MaterialTheme.typography.headlineSmall, color = if (f) pal.text else pal.muted)
        if (p.kids) Text("Kids", style = MaterialTheme.typography.labelMedium, color = pal.accent2)
    }
}

@Composable
private fun AddBubble(onClick: () -> Unit) {
    val pal = LocalPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        TvSurface(onClick, Modifier.size(150.dp), shape = CircleShape, scale = 1.12f, color = Color.White.copy(alpha = 0.08f), focusColor = Color.White.copy(alpha = 0.2f)) {
            Icon(Icons.Rounded.Add, null, tint = pal.text, modifier = Modifier.align(Alignment.Center).size(56.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("Add profile", style = MaterialTheme.typography.headlineSmall, color = pal.muted)
    }
}

@Composable
fun EditProfileScreen(id: String, entry: FocusRequester) {
    val pal = LocalPalette.current
    val ps by Store.profiles.flow.collectAsState()
    val p = ps.list.firstOrNull { it.id == id } ?: run { LaunchedEffect(Unit) { Nav.back() }; return }
    var renaming by remember { mutableStateOf(false) }
    val kb = remember { FocusRequester() }
    LaunchedEffect(renaming) { delay(60); runCatching { (if (renaming) kb else entry).requestFocus() } }
    Row(Modifier.fillMaxSize().background(pal.bg).padding(start = RailWidth + 52.dp, top = 56.dp, end = 64.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(260.dp)) {
            Avatar(p.name, p.colour, 180.dp, kids = p.kids)
            Spacer(Modifier.height(16.dp))
            Text(p.name, style = MaterialTheme.typography.headlineMedium, color = pal.text)
        }
        Spacer(Modifier.width(50.dp))
        Column(Modifier.width(620.dp).verticalScroll(rememberScrollState())) {
            if (renaming) {
                Text("Name", style = MaterialTheme.typography.labelMedium, color = pal.accent)
                Spacer(Modifier.height(10.dp))
                Box(Modifier.width(400.dp).height(58.dp).background(pal.card, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp), contentAlignment = Alignment.CenterStart) {
                    Text(p.name, color = pal.text, style = MaterialTheme.typography.headlineSmall)
                }
                Spacer(Modifier.height(16.dp))
                Keyboard(p.name, { t -> Store.updateProfile(id) { it.copy(name = t.take(16).replaceFirstChar { c -> c.uppercase() }) } }, entry = kb)
                Spacer(Modifier.height(16.dp))
                PillButton("Done", null, { renaming = false }, primary = true)
            } else Column(Modifier.focusRestorer().focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OptionRow("Name", p.name, { renaming = true }, icon = Icons.Rounded.Edit, requester = entry)
                OptionRow("Colour", "", { Store.updateProfile(id) { it.copy(colour = (it.colour + 1) % profileColours.size) } }, icon = Icons.Rounded.Palette)
                OptionRow("Kids profile", onClick = { Store.updateProfile(id) { it.copy(kids = !it.kids) } }, toggle = p.kids, icon = Icons.Rounded.ChildCare,
                    subtitle = "Hides games rated for older players and keeps Settings out of reach")
                if (ps.list.size > 1) OptionRow("Remove profile", "", {
                    Confirm.show(Confirm.Ask("Remove ${p.name}?", "Their favourites and history go. Saved games stay on the TV in case you add them back.", "Remove", danger = true) {
                        Store.profiles.update { it.copy(list = it.list.filter { x -> x.id != id }) }
                        if (Store.settings.value.profile == id) Store.settings.update { it.copy(profile = Store.profiles.value.list.first().id) }
                        Nav.back()
                    })
                }, icon = Icons.Rounded.Delete)
                Spacer(Modifier.height(10.dp))
                PillButton("Done", null, { Nav.back() }, primary = true)
            }
        }
    }
}

@Composable
fun LicencesScreen(entry: FocusRequester) {
    val pal = LocalPalette.current
    val ctx = LocalContext.current
    val text = remember { runCatching { ctx.assets.open("licences.txt").bufferedReader().readText() }.getOrDefault("") }
    LaunchedEffect(Unit) { delay(50); runCatching { entry.requestFocus() } }
    Column(Modifier.fillMaxSize().background(pal.bg).padding(start = RailWidth + 52.dp, top = 48.dp, end = 64.dp)) {
        Text("Licences", style = MaterialTheme.typography.displayMedium, color = pal.text)
        Spacer(Modifier.height(16.dp))
        val scroll = rememberScrollState()
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        TvSurface({}, Modifier.fillMaxWidth().weight(1f), color = pal.card, scale = 1f, glow = false, requester = entry, sound = false, onKey = { k ->
            when (k) {
                androidx.compose.ui.input.key.Key.DirectionDown -> { scope.launch { scroll.animateScrollBy(220f) }; true }
                androidx.compose.ui.input.key.Key.DirectionUp -> { scope.launch { scroll.animateScrollBy(-220f) }; true }
                else -> false
            }
        }) {
            Text(text, color = pal.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.verticalScroll(scroll).padding(26.dp))
        }
        Spacer(Modifier.height(30.dp))
    }
}

@Suppress("unused") private val f = Outfit to FontWeight.Bold to 1.sp
