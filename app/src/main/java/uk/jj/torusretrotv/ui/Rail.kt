package uk.jj.torusretrotv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit

val RailWidth = 84.dp

val profileColours = listOf(Color(0xFF6E8BFF), Color(0xFFFF5FD2), Color(0xFF39E6A0), Color(0xFFFFB547), Color(0xFF39C6FF), Color(0xFFFF6B5B))

@Composable
fun Avatar(name: String, colour: Int, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, kids: Boolean = false) {
    val c = profileColours[colour.mod(profileColours.size)]
    Box(modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(c, c.copy(alpha = 0.55f)))), contentAlignment = Alignment.Center) {
        Text(if (kids) "★" else name.take(1).uppercase(), color = Color.White, fontFamily = Outfit, fontWeight = FontWeight.Black, fontSize = (size.value * 0.44f).sp)
    }
}

/**
 * The navigation rail. It sits as a slim column of icons and opens out with labels when the remote
 * moves onto it, over a dark panel, then tucks away again.
 */
@Composable
fun Rail(contentFocus: FocusRequester, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val w by animateDpAsState(if (open) 280.dp else RailWidth, spring(stiffness = 500f, dampingRatio = 0.85f), label = "rail")
    val profiles by Store.profiles.flow.collectAsState()
    val settings by Store.settings.flow.collectAsState()
    val me = remember(profiles, settings.profile) { Store.profile }
    Box(modifier.fillMaxHeight().width(w).onFocusChanged { open = it.hasFocus }
        .background(Brush.horizontalGradient(if (open) listOf(pal.bg, pal.bg.copy(alpha = 0.97f), pal.bg.copy(alpha = 0.85f)) else listOf(pal.bg.copy(alpha = 0.92f), pal.bg.copy(alpha = 0.6f), Color.Transparent)))) {
        Column(Modifier.fillMaxHeight().padding(vertical = 26.dp, horizontal = 14.dp).focusRestorer().focusGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RailItem(null, me.name, open, { Nav.go(Route.Profiles) }) { Avatar(me.name, me.colour, 36.dp, kids = me.kids) }
            Spacer(Modifier.height(18.dp))
            val icons: Map<Tab, ImageVector> = mapOf(Tab.SEARCH to Icons.Rounded.Search, Tab.HOME to Icons.Rounded.Home, Tab.SYSTEMS to Icons.Rounded.Apps,
                Tab.COLLECTIONS to Icons.Rounded.CollectionsBookmark, Tab.ADD to Icons.Rounded.Add, Tab.SETTINGS to Icons.Rounded.Settings)
            for (t in Tab.entries.filter { !(me.kids && (it == Tab.SETTINGS || it == Tab.ADD)) }) {
                val selected = Nav.tab == t && Nav.stack.isEmpty()
                RailItem(icons[t], t.label, open, { Nav.switch(t); runCatching { contentFocus.requestFocus() } }, selected = selected)
            }
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
                Column(Modifier.padding(start = 8.dp)) {
                    Text("TORUS RETRO TV", color = pal.muted, fontFamily = Outfit, fontWeight = FontWeight.Black, fontSize = 12.sp, letterSpacing = 3.sp)
                    Text("Private by design", color = pal.faint, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun RailItem(icon: ImageVector?, label: String, open: Boolean, onClick: () -> Unit, selected: Boolean = false, lead: (@Composable () -> Unit)? = null) {
    val pal = LocalPalette.current
    TvSurface(onClick, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp), scale = 1.03f, glow = false, border = false,
        color = if (selected) Color.White.copy(alpha = 0.10f) else Color.Transparent, focusColor = Color.White) { f ->
        Row(Modifier.padding(horizontal = 14.dp).align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
            if (lead != null) Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { lead() }
            else if (icon != null) Icon(icon, null, tint = if (f) Color(0xFF0A0C14) else if (selected) pal.text else pal.muted, modifier = Modifier.size(28.dp))
            if (open) {
                Spacer(Modifier.width(16.dp))
                Text(label, color = if (f) Color(0xFF0A0C14) else pal.text, style = MaterialTheme.typography.titleLarge, maxLines = 1)
            }
        }
        if (selected && !f && !open) Box(Modifier.align(Alignment.CenterStart).padding(start = 1.dp).size(4.dp, 20.dp).clip(RoundedCornerShape(2.dp)).background(pal.accent))
    }
}
