package uk.jj.torusretrotv.ui

import uk.jj.torusretrotv.library.Access
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.rounded.Edit
import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.UsbOff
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import uk.jj.torusretrotv.library.BiosFiles
import uk.jj.torusretrotv.library.Drive
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.Source
import uk.jj.torusretrotv.library.SourceKind
import uk.jj.torusretrotv.library.Sources
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.ui.theme.LocalPalette
import uk.jj.torusretrotv.ui.theme.Outfit

/** Plugged-in drives, refreshed when a stick goes in or comes out. */
object DriveWatch { var tick by mutableStateOf(0) }

@Composable
fun AddGamesScreen(entry: FocusRequester) {
    val pal = LocalPalette.current
    val ctx = LocalContext.current
    val lib by Library.data.collectAsState()
    val scan by Library.scan.collectAsState()
    val offline by Library.offline.collectAsState()
    val bios by BiosFiles.changed.collectAsState()
    val drives = remember(DriveWatch.tick) { Sources.drives(ctx) }
    LaunchedEffect(Unit) { Sources.refreshOnline(ctx) }
    Column(Modifier.fillMaxSize().background(pal.bg).verticalScroll(rememberScrollState()).padding(start = RailWidth + 52.dp, top = 48.dp, end = 64.dp, bottom = 80.dp)) {
        Text("Add games", style = MaterialTheme.typography.displayMedium, color = pal.text)
        Spacer(Modifier.height(6.dp))
        Text("Games stay where they are, in any folders you like. Zipped games (.zip and .7z) are fine. Firmware files (PlayStation, Amiga, Famicom Disk System, 64DD) are picked up automatically too.",
            style = MaterialTheme.typography.bodyLarge, color = pal.muted, modifier = Modifier.width(900.dp))
        Spacer(Modifier.height(26.dp))
        AnimatedVisibility(scan.running) { ScanCard(scan.source, scan.folder, scan.checked) }
        if (scan.running) Spacer(Modifier.height(20.dp))

        SectionTitle("USB drives")
        Row(Modifier.focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            if (drives.isEmpty()) InfoCard(Icons.Rounded.UsbOff, "No USB drive found", "Plug a USB stick or drive into the TV. It shows up here straight away.", entry)
            drives.forEachIndexed { i, d ->
                // A whole drive that's been added is checked again; a drive with only some folders added offers another folder.
                val whole = remember(lib, d.uuid) { Sources.wholeDriveAdded(d) }
                val folders = remember(lib, d.uuid) { Sources.foldersOn(d) }
                DriveCard(d, whole, folders.size, if (i == 0) entry else null) {
                    // One that's been added but can't be read any more goes through the same steps as a new one.
                    if (whole != null && (whole.location.startsWith("content://") || Access.reads(ctx, d.path))) Sources.scanAll(ctx, only = whole.id)
                    else (ctx as? Activity)?.let { Access.start(it, d) }
                }
            }
        }
        if (Access.blocked) {
            Spacer(Modifier.height(14.dp))
            Text("This TV wouldn't let Torus Retro TV read the drive. You can try again, or use Send from phone or a network folder below: neither needs file access.",
                color = pal.warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(900.dp))
        }
        Spacer(Modifier.height(34.dp))
        SectionTitle("More ways")
        Row(Modifier.focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            WayCard(Icons.Rounded.Dns, "Network folder", "Games on a NAS or a computer's shared folder") { Nav.go(Route.AddNetwork) }
            WayCard(Icons.Rounded.Smartphone, "Send from phone", "Pick game files on your phone or computer") { Nav.go(Route.Phone) }
        }
        Spacer(Modifier.height(34.dp))
        val inbox = worked(lib, on = Dispatchers.IO) { Sources.inboxUsed(ctx) } ?: false
        val sources = lib.sources.filter { it.kind != SourceKind.PHONE || it.games > 0 || inbox }
        if (sources.isNotEmpty()) {
            SectionTitle("Your sources", extra = "${lib.games.size} files")
            Column(Modifier.focusRestorer().focusGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                sources.forEach { s -> SourceRow(s, s.id in offline, plugged = s.volume.isNotEmpty() && drives.any { it.uuid == s.volume }) }
            }
            Spacer(Modifier.height(34.dp))
        }
        SectionTitle("Firmware")
        Text("PlayStation and Amiga games run without it using built-in replacements, but the real files give the best compatibility. Famicom Disk System (.fds) and 64DD (.ndd) games need theirs. Put them anywhere on your USB stick.",
            style = MaterialTheme.typography.bodyMedium, color = pal.muted, modifier = Modifier.width(900.dp))
        Spacer(Modifier.height(14.dp))
        val odd by BiosFiles.unrecognised.collectAsState()
        if (odd.isNotEmpty()) {
            Text("Found but not used (empty, cut short or the wrong size): ${odd.joinToString(", ")}. Look for a good copy.", color = pal.warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(900.dp))
            Spacer(Modifier.height(10.dp))
        }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            for (s in Systems.all.filter { it.bios.isNotEmpty() }) {
                // Every file is read in full to check it, so not on the screen's thread: they're listed at once and ticked when known.
                val st = worked(bios, s.id, on = Dispatchers.IO) { BiosFiles.status(s) } ?: s.bios.map { BiosFiles.Status(it, present = false, verified = false) }
                Column(Modifier.width(430.dp).clip(RoundedCornerShape(16.dp)).background(pal.card).padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { SystemChip(s, big = true); Spacer(Modifier.width(10.dp)); Text(s.name, style = MaterialTheme.typography.titleLarge, color = pal.text) }
                    Spacer(Modifier.height(10.dp))
                    st.forEach { x ->
                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (x.verified) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (x.verified) pal.ok else pal.faint, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(x.bios.file, color = if (x.present) pal.text else pal.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(150.dp))
                            Text(x.bios.label, color = pal.faint, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanCard(source: String, folder: String, checked: Int) {
    val pal = LocalPalette.current
    val x = rememberInfiniteTransition(label = "s").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "x").value
    Column(Modifier.width(900.dp).clip(RoundedCornerShape(16.dp)).background(pal.cardHi).padding(22.dp)) {
        Text("Looking for games on $source", style = MaterialTheme.typography.titleLarge, color = pal.text)
        Spacer(Modifier.height(4.dp))
        Text("$folder  ·  $checked file${if (checked == 1) "" else "s"} checked", style = MaterialTheme.typography.bodyMedium, color = pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f))) {
            // Slid across, not padded across, so it keeps its size all the way.
            Box(Modifier.fillMaxWidth(0.3f).fillMaxHeight().graphicsLayer { translationX = (x * 1.3f - 0.3f) * size.width / 0.3f }.clip(CircleShape).background(Brush.horizontalGradient(listOf(pal.accent, pal.accent2))))
        }
    }
}

@Composable
private fun DriveCard(d: Drive, added: Source?, folders: Int, req: FocusRequester?, onClick: () -> Unit) {
    val pal = LocalPalette.current
    TvSurface(onClick, Modifier.width(380.dp).height(150.dp), shape = RoundedCornerShape(18.dp), color = pal.card, focusColor = pal.cardTop, requester = req, sheen = true) { f ->
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(pal.accent.copy(alpha = if (f) 0.35f else 0.18f), Color.Transparent))))
        Row(Modifier.fillMaxSize().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Usb, null, tint = pal.text, modifier = Modifier.size(34.dp))
            }
            Spacer(Modifier.width(18.dp))
            Column {
                Text(d.label + if (d.readOnly) " (read-only)" else "", style = MaterialTheme.typography.headlineSmall, color = pal.text, maxLines = 1)
                Text(when {
                    added != null -> "${added.games} files found · press OK to look again"
                    folders > 0 -> "$folders folder${if (folders == 1) "" else "s"} added · press OK to add another"
                    else -> "Press OK to add this drive"
                }, style = MaterialTheme.typography.bodyMedium, color = pal.muted)
            }
        }
    }
}

@Composable
private fun WayCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String, onClick: () -> Unit) {
    val pal = LocalPalette.current
    TvSurface(onClick, Modifier.width(380.dp).height(130.dp), shape = RoundedCornerShape(18.dp), color = pal.card, focusColor = pal.cardTop, sheen = true) { f ->
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(pal.accent2.copy(alpha = if (f) 0.3f else 0.12f), Color.Transparent))))
        Row(Modifier.fillMaxSize().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = pal.text, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(18.dp))
            Column {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = pal.text, maxLines = 1)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = pal.muted)
            }
        }
    }
}

@Composable
private fun InfoCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String, req: FocusRequester) {
    val pal = LocalPalette.current
    TvSurface({ DriveWatch.tick++ }, Modifier.width(520.dp).height(150.dp), shape = RoundedCornerShape(18.dp), color = pal.card, focusColor = pal.cardTop, requester = req) {
        Row(Modifier.fillMaxSize().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = pal.muted, modifier = Modifier.size(44.dp))
            Spacer(Modifier.width(18.dp))
            Column {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = pal.text)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = pal.muted)
            }
        }
    }
}

@Composable
private fun SourceRow(s: Source, off: Boolean, plugged: Boolean) {
    val pal = LocalPalette.current
    val ctx = LocalContext.current
    Row(Modifier.width(900.dp).clip(RoundedCornerShape(16.dp)).background(pal.card).padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(when (s.kind) { SourceKind.USB -> Icons.Rounded.Usb; SourceKind.PHONE -> Icons.Rounded.Smartphone; SourceKind.NETWORK -> Icons.Rounded.Dns; else -> Icons.Rounded.FolderOpen }, null,
            tint = if (off) pal.faint else pal.accent, modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(s.label, style = MaterialTheme.typography.titleLarge, color = pal.text, maxLines = 1)
            val needsPassword = worked(s.secret, on = Dispatchers.IO) { s.kind == SourceKind.NETWORK && s.secret.isNotEmpty() && uk.jj.torusretrotv.core.Secret.openOrNull(s.secret) == null } ?: false
            Text(when {
                needsPassword -> "Its password needs entering again: choose Change and type it (games and saves stay)"
                off && s.kind == SourceKind.NETWORK -> "Can't be reached · check it's on, or choose Change if its address is different now"
                off && plugged && !s.location.startsWith("content://") -> "Plugged in, but can't be read · choose the drive above to allow it again"
                off && s.kind == SourceKind.FOLDER -> "Can't be opened · add the folder again to renew access"
                off -> "Unplugged · its games show greyed out until it's back"
                else -> "${s.games} files · checked ${Fmt.ago(s.lastScan).ifBlank { "never" }}"
            },
                style = MaterialTheme.typography.bodyMedium, color = if (off || needsPassword) pal.warn else pal.muted)
        }
        RoundButton(Icons.Rounded.Refresh, { Sources.scanAll(ctx, only = s.id) }, size = 46.dp, label = "Look again in ${s.label}")
        Spacer(Modifier.width(10.dp))
        if (s.kind == SourceKind.NETWORK) {
            RoundButton(Icons.Rounded.Edit, { Nav.go(Route.EditNetwork(s.id)) }, size = 46.dp, label = "Change ${s.label}")
            Spacer(Modifier.width(10.dp))
        }
        RoundButton(Icons.Rounded.Delete, {
            // Files from a phone live on the TV itself, so taking them out of the library means deleting them.
            if (s.kind == SourceKind.PHONE) Confirm.show(Confirm.Ask("Delete the games sent from your phone?", "${if (s.games == 1) "The game" else "All ${s.games} games"} you sent to this TV will be deleted from it, which frees their space. Your saves are kept: send a game again and it carries on.",
                "Delete games", danger = true) { Sources.clearInbox(ctx); Toast.show("Games sent from your phone were deleted") })
            else Confirm.show(Confirm.Ask("Remove ${s.label}?", "Its games leave the library. Nothing is deleted from the drive, and your saves are kept: add it again and they come back.", "Remove", danger = true) { Library.removeSource(s.id) })
        }, size = 46.dp, label = if (s.kind == SourceKind.PHONE) "Delete ${s.label}" else "Remove ${s.label}")
    }
}

