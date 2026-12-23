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
import androidx.compose.foundation.horizontalScroll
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
    val settings by Store.settings.flow.collectAsState()
    val normal = ps.list.count { !it.kids }
    val hasKids = ps.list.any { it.kids }
    /** At start-up the editor opens right here (the main screens aren't there yet). Null when not editing; "new" for a new profile. */
    var editing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(editing) { delay(50); runCatching { entry.requestFocus() } }
    if (startup && editing != null) {
        val draft = remember(editing) { if (editing == "new") newProfile(ps) else ps.list.firstOrNull { it.id == editing } }
        if (draft != null) { EditProfile(draft, editing == "new", entry) { editing = null }; return }
    }
    /** Leaving a Kids profile (to another profile, or to change one) needs the parent PIN, if one is set. */
    fun guarded(action: () -> Unit) = Parent.check(action)
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(pal.accent.copy(alpha = 0.18f), Color.Transparent), radius = 1300f)))
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Who's playing?", style = MaterialTheme.typography.displayMedium, color = pal.text)
            Spacer(Modifier.height(44.dp))
            // Scrolls sideways if names or profiles don't all fit.
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 20.dp).focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(34.dp)) {
                ps.list.forEachIndexed { i, p ->
                    ProfileBubble(p, if ((p.id == Store.profile.id) || (i == 0 && ps.list.none { it.id == Store.profile.id })) entry else null,
                        onClick = {
                            val pick = { Store.settings.update { it.copy(profile = p.id) }; Nav.switch(Tab.HOME); onPicked() }
                            if (p.id == Store.profile.id) pick() else guarded(pick)
                        },
                        onLong = { guarded { if (startup) editing = p.id else Nav.go(Route.EditProfile(p.id)) } })
                }
                if ((normal < 4 || !hasKids) && !Store.profile.kids) AddBubble {
                    if (startup) editing = "new" else Nav.go(Route.EditProfile("new"))
                }
            }
            if (!startup && ps.removed.isNotEmpty() && !Store.profile.kids) {
                Spacer(Modifier.height(24.dp))
                Text("Removed players · their saves are kept. OK brings one back; hold OK to delete their saves for good.", style = MaterialTheme.typography.bodyMedium, color = pal.faint)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).focusGroup(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    ps.removed.forEach { p ->
                        TvSurface({
                            if (ps.list.size >= 5) Toast.show("There are already five profiles. Remove one first.")
                            else { Store.profiles.update { it.copy(list = it.list + p, removed = it.removed.filter { r -> r.id != p.id }) }; Toast.show("${p.name} is back, with their saves") }
                        }, Modifier.height(52.dp), shape = RoundedCornerShape(26.dp), color = Color.White.copy(alpha = 0.1f), focusColor = Color.White, label = "Restore ${p.name}",
                            onLong = {
                                Confirm.show(Confirm.Ask("Delete ${p.name}'s saves for good?", "Their in-game saves, saved places and slots on this TV are deleted. This can't be undone.", "Delete", danger = true) {
                                    uk.jj.torusretrotv.emu.Saves.deleteProfile(p.id)
                                    Store.profiles.update { it.copy(removed = it.removed.filter { r -> r.id != p.id }) }
                                })
                            }) { f ->
                            Text("Restore ${p.name}", color = if (f) Color(0xFF0A0C14) else pal.text, style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.align(Alignment.Center).padding(horizontal = 22.dp), maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
            Text(if (startup) "Hold OK on a profile to change it" else "Hold OK on a profile to rename it, change its colour, make it a Kids profile or remove it",
                style = MaterialTheme.typography.bodyMedium, color = pal.faint)
            if (settings.parentPin.isBlank() && hasKids) Text("Tip: set a parent PIN in Settings so Kids profiles can't switch to other profiles.", style = MaterialTheme.typography.bodySmall, color = pal.faint)
        }
    }
}

private fun newProfile(ps: uk.jj.torusretrotv.core.Profiles): Profile {
    val normal = ps.list.count { !it.kids }
    val kids = normal >= 4
    // Never reuse a removed profile's identity: their saves stay theirs.
    var id: String
    do { id = UUID.randomUUID().toString().take(6) } while (ps.list.any { it.id == id } || ps.removed.any { it.id == id })
    return Profile(id, if (kids) "Kids" else "Player ${normal + 1}", ps.list.size, kids)
}

@Composable
private fun ProfileBubble(p: Profile, req: FocusRequester?, onClick: () -> Unit, onLong: () -> Unit) {
    val pal = LocalPalette.current
    var f by remember { mutableStateOf(false) }
    Column(Modifier.width(150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        TvSurface(onClick, Modifier.size(150.dp), shape = CircleShape, scale = 1.12f, requester = req, onLong = onLong, onFocus = { f = it },
            glowColor = profileColours[p.colour.mod(profileColours.size)], label = p.name + if (p.kids) ", Kids profile" else "") {
            Avatar(p.name, p.colour, 150.dp, kids = p.kids)
        }
        Spacer(Modifier.height(16.dp))
        // Kept to the width of the avatar so long names can't push the row apart.
        Text(p.name, style = MaterialTheme.typography.headlineSmall, color = if (f) pal.text else pal.muted, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
        if (p.kids) Text("Kids", style = MaterialTheme.typography.labelMedium, color = pal.accent2)
    }
}

@Composable
private fun AddBubble(onClick: () -> Unit) {
    val pal = LocalPalette.current
    Column(Modifier.width(150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        TvSurface(onClick, Modifier.size(150.dp), shape = CircleShape, scale = 1.12f, color = Color.White.copy(alpha = 0.08f), focusColor = Color.White.copy(alpha = 0.2f), label = "Add profile") {
            Icon(Icons.Rounded.Add, null, tint = pal.text, modifier = Modifier.align(Alignment.Center).size(56.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("Add profile", style = MaterialTheme.typography.headlineSmall, color = pal.muted, maxLines = 1)
    }
}

/** The editor reached from the main screens: an existing profile, or "new" for one that's only added when Done is pressed. */
@Composable
fun EditProfileScreen(id: String, entry: FocusRequester) {
    val ps by Store.profiles.flow.collectAsState()
    val p = remember(id) { if (id == "new") newProfile(ps) else ps.list.firstOrNull { it.id == id } } ?: run { LaunchedEffect(Unit) { Nav.back() }; return }
    EditProfile(p, id == "new", entry) { Nav.back() }
}

/** Changes are made to a copy and saved with Done; a new profile only exists once Done is pressed. */
@Composable
fun EditProfile(start: Profile, isNew: Boolean, entry: FocusRequester, close: () -> Unit) {
    val pal = LocalPalette.current
    val ps by Store.profiles.flow.collectAsState()
    var p by remember(start.id) { mutableStateOf(start) }
    var renaming by remember { mutableStateOf(false) }
    val kb = remember { FocusRequester() }
    LaunchedEffect(renaming) { delay(60); runCatching { (if (renaming) kb else entry).requestFocus() } }
    fun done() {
        if (isNew) Store.profiles.update { it.copy(list = it.list + p) } else Store.updateProfile(p.id) { p }
        close()
    }
    androidx.activity.compose.BackHandler { if (renaming) renaming = false else close() }
    Row(Modifier.fillMaxSize().background(pal.bg).padding(start = RailWidth + 52.dp, top = 56.dp, end = 64.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(260.dp)) {
            Avatar(p.name, p.colour, 180.dp, kids = p.kids)
            Spacer(Modifier.height(16.dp))
            Text(p.name, style = MaterialTheme.typography.headlineMedium, color = pal.text, maxLines = 2)
            if (isNew) Text("New profile · added when you press Done", style = MaterialTheme.typography.bodySmall, color = pal.faint)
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
                Keyboard(p.name, { t -> p = p.copy(name = t.take(16).replaceFirstChar { c -> c.uppercase() }) }, entry = kb)
                Spacer(Modifier.height(16.dp))
                PillButton("Done", null, { renaming = false }, primary = true)
            } else Column(Modifier.focusRestorer().focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OptionRow("Name", p.name, { renaming = true }, icon = Icons.Rounded.Edit, requester = entry)
                OptionRow("Colour", "", { p = p.copy(colour = (p.colour + 1) % profileColours.size) }, icon = Icons.Rounded.Palette)
                OptionRow("Kids profile", onClick = { p = p.copy(kids = !p.kids) }, toggle = p.kids, icon = Icons.Rounded.ChildCare,
                    subtitle = "Shows only games suitable for the ages below and keeps Settings and Add games out of reach")
                if (p.kids) {
                    OptionRow("Age ratings shown", when (p.kidsLevel) { "E" -> "Everyone"; "T" -> "Up to Teen"; else -> "Up to Everyone 10+" },
                        { p = p.copy(kidsLevel = when (p.kidsLevel) { "E" -> "E10+"; "E10+" -> "T"; else -> "E" }) }, icon = Icons.Rounded.ChildCare)
                    OptionRow("Games with no age rating", onClick = { p = p.copy(kidsUnrated = !p.kidsUnrated) }, toggle = p.kidsUnrated, icon = Icons.Rounded.ChildCare,
                        subtitle = "Most games in the catalogue have no rating, so they're hidden unless you allow them. Single games can be allowed from their page on a grown-up's profile.")
                    Text("Ratings come from the built-in catalogue and cover only some games. Kids is a helpful filter, not a guarantee: check games yourself.",
                        style = MaterialTheme.typography.bodySmall, color = pal.faint, modifier = Modifier.padding(horizontal = 6.dp))
                }
                if (!isNew && ps.list.size > 1) OptionRow("Remove profile", "", {
                    Confirm.show(Confirm.Ask("Remove ${p.name}?", "Their favourites and history go with them. Their saved games are kept on the TV, and they can be brought back with their saves from the Who's playing screen.", "Remove", danger = true) {
                        Store.profiles.update { it.copy(list = it.list.filter { x -> x.id != p.id }, removed = (it.removed.filter { r -> r.id != p.id } + p.copy(favourites = emptyList(), recent = emptyList()))) }
                        if (Store.settings.value.profile == p.id) Store.settings.update { it.copy(profile = Store.profiles.value.list.first().id) }
                        close()
                    })
                }, icon = Icons.Rounded.Delete)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    PillButton("Done", null, { done() }, primary = true)
                    PillButton("Cancel", null, { close() })
                }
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
