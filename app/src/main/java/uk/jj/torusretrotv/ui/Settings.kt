package uk.jj.torusretrotv.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import uk.jj.torusretrotv.BuildConfig
import uk.jj.torusretrotv.TorusLinks
import uk.jj.torusretrotv.core.AppTheme
import uk.jj.torusretrotv.core.RegionPref
import uk.jj.torusretrotv.core.ResumeMode
import uk.jj.torusretrotv.core.Sound
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Saves
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Look
import uk.jj.torusretrotv.library.Sources
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.ui.theme.LocalPalette

private fun <T : Enum<T>> next(v: T, all: Array<T>): T = all[(v.ordinal + 1) % all.size]

@Composable
fun SettingsScreen(entry: FocusRequester) {
    val pal = LocalPalette.current
    val ctx = LocalContext.current
    val s by Store.settings.flow.collectAsState()
    val cv by Covers.version.collectAsState()
    // Adding up whole folders takes a moment, so the sizes appear when they're known.
    val coverBytes = worked(cv, on = kotlinx.coroutines.Dispatchers.IO) { Covers.bytes() }
    val saveBytes = worked(cv, on = kotlinx.coroutines.Dispatchers.IO) { Saves.bytes() }
    fun set(f: (uk.jj.torusretrotv.core.Settings) -> uk.jj.torusretrotv.core.Settings) { Store.settings.update(f); Sound.syncMusic() }
    Column(Modifier.fillMaxSize().background(pal.bg).verticalScroll(rememberScrollState()).padding(start = RailWidth + 52.dp, top = 48.dp, end = 64.dp, bottom = 80.dp)) {
        Text("Settings", style = MaterialTheme.typography.displayMedium, color = pal.text)
        Spacer(Modifier.height(26.dp))
        Column(Modifier.width(920.dp).focusRestorer().focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Group("Look and feel")
            OptionRow("Theme", s.theme.label, { set { it.copy(theme = next(s.theme, AppTheme.entries.toTypedArray())) } }, icon = Icons.Rounded.Palette, requester = entry)
            OptionRow("Lighter animations", onClick = { set { it.copy(lightMotion = !s.lightMotion) } }, toggle = s.lightMotion, icon = Icons.Rounded.Speed,
                subtitle = "Smoother on older or slower TVs")
            OptionRow("Opening on start", onClick = { set { it.copy(introOnStart = !s.introOnStart) } }, toggle = s.introOnStart, icon = Icons.Rounded.AutoAwesome)

            Group("Sound")
            OptionRow("Menu sounds", onClick = { set { it.copy(uiSounds = !s.uiSounds) } }, toggle = s.uiSounds, icon = Icons.AutoMirrored.Rounded.VolumeUp)
            OptionRow("Opening sound", onClick = { set { it.copy(introSound = !s.introSound) } }, toggle = s.introSound, icon = Icons.AutoMirrored.Rounded.VolumeUp)
            OptionRow("Menu music", onClick = { set { it.copy(music = !s.music) } }, toggle = s.music, icon = Icons.Rounded.MusicNote, subtitle = "A calm, original soundtrack while you browse. Stops when a game starts.")
            if (s.music) OptionRow("Music volume", "${(s.musicVolume * 100).toInt()}%", { set { it.copy(musicVolume = if (s.musicVolume >= 0.95f) 0.15f else s.musicVolume + 0.2f) } }, icon = Icons.Rounded.MusicNote)

            Group("Library")
            OptionRow("Preferred region", s.region.label, { set { it.copy(region = next(s.region, RegionPref.entries.toTypedArray())) } }, icon = Icons.Rounded.Public,
                subtitle = "Which version shows when you have the same game from more than one country")
            OptionRow("Download covers", onClick = { val on = !s.coverDownload; set { it.copy(coverDownload = on) }; if (!on) Covers.stop() }, toggle = s.coverDownload, icon = Icons.Rounded.CloudDownload,
                subtitle = "Fetches covers once from the free libretro library. Only a game's catalogue name is sent, never a file name or the game.")
            OptionRow("Clear downloaded covers", coverBytes?.let { Fmt.bytes(it) } ?: "", { Covers.clear(); Toast.show("Covers cleared") }, icon = Icons.Rounded.Image)
            if (s.coverDownload) OptionRow("Try missing covers again", "", { Covers.retryMissing(); Sources.scanAll(ctx); Toast.show("Looking for missing covers…") }, icon = Icons.Rounded.Refresh,
                subtitle = "Covers that weren't found are normally tried again after two weeks")
            OptionRow("Look for new games", "", { Sources.scanAll(ctx); Toast.show("Checking your sources…") }, icon = Icons.Rounded.Refresh)

            Group("Playing")
            OptionRow("Resume where you left off", s.resume.label, { set { it.copy(resume = next(s.resume, ResumeMode.entries.toTypedArray())) } }, icon = Icons.Rounded.Replay,
                subtitle = when (s.resume) {
                    ResumeMode.AUTO -> "Leaving a game saves the moment; Play takes you straight back"
                    ResumeMode.ASK -> "Leaving a game saves the moment; the game's page asks whether to resume or start again"
                    ResumeMode.OFF -> "Games start from the beginning (in-game saves are still kept)"
                })
            OptionRow("Rewind", onClick = { set { it.copy(rewind = !s.rewind) } }, toggle = s.rewind, icon = Icons.Rounded.Replay,
                subtitle = "Hold the left trigger to wind back (NES, Super NES, Mega Drive, Game Boy, Game Boy Advance and Spectrum)")
            OptionRow("Low-latency mode", onClick = { set { it.copy(lowLatency = !s.lowLatency) } }, toggle = s.lowLatency, icon = Icons.Rounded.Gamepad,
                subtitle = "Cuts input delay on NES, Super NES and Mega Drive")
            for (sys in Systems.all) {
                val look = s.looks[sys.id]?.let { runCatching { Look.valueOf(it) }.getOrNull() } ?: sys.look
                OptionRow("${sys.name} picture", lookLabel(look), {
                    val n = Look.entries[(look.ordinal + 1) % Look.entries.size]
                    set { it.copy(looks = it.looks + (sys.id to n.name)) }
                }, icon = Icons.Rounded.Tv)
            }

            Group("Controllers and phone")
            OptionRow("Controllers", "${connectedPads().size} connected", { Nav.go(Route.Controllers) }, icon = Icons.Rounded.Gamepad,
                subtitle = "Test buttons, swap A and B, and the buttons that work in every game")
            OptionRow("Your phone", if (s.phoneLink) "On" else "Off", { Nav.go(Route.Phone) }, icon = Icons.Rounded.Smartphone,
                subtitle = "Controller, remote, send games and network folders from your phone")

            Group("Screensaver")
            OptionRow("Show your games when idle", onClick = { set { it.copy(screensaver = !s.screensaver) } }, toggle = s.screensaver, icon = Icons.Rounded.Slideshow,
                subtitle = "Like an arcade's attract mode. Any button brings you back.")
            if (s.screensaver) OptionRow("Start after", "${s.screensaverMinutes} minutes", {
                val opts = listOf(2, 5, 10, 15, 30); set { it.copy(screensaverMinutes = opts[(opts.indexOf(s.screensaverMinutes) + 1) % opts.size]) }
            }, icon = Icons.Rounded.Timer)
            if (s.screensaver) OptionRow("Show it now", "", { Attract.show() }, icon = Icons.Rounded.Slideshow)

            Group("Profiles")
            OptionRow("Who's playing", Store.profile.name, { Nav.go(Route.Profiles) }, icon = Icons.Rounded.People)
            OptionRow("Ask who's playing on start", onClick = { set { it.copy(askProfile = !s.askProfile) } }, toggle = s.askProfile, icon = Icons.Rounded.People)
            if (!Store.profile.kids) OptionRow("Parent PIN", if (s.parentPin.isBlank()) "Not set" else "Set", {
                if (s.parentPin.isBlank()) Parent.asking = Parent.PinAsk("Choose a four-digit parent PIN") { pin -> set { it.copy(parentPin = Parent.hash(pin)) }; Toast.show("Parent PIN set. Kids profiles now need it to switch profiles."); true }
                else Parent.asking = Parent.PinAsk("Enter the parent PIN to remove it") { pin -> if (Parent.hash(pin) == s.parentPin) { set { it.copy(parentPin = "") }; Toast.show("Parent PIN removed"); true } else false }
            }, icon = Icons.Rounded.People, subtitle = "Stops Kids profiles switching to other profiles or changing them")
            InfoRow("Saved games", saveBytes?.let { Fmt.bytes(it) } ?: "", "Kept for each profile on this TV. A game's page shows its save slots and can delete its saves.")

            Group("Updates")
            OptionRow("Check for updates", "", { UpdateFlow.start(ctx) }, icon = Icons.Rounded.SystemUpdate, subtitle = "Version ${BuildConfig.VERSION_NAME}. Checked against the signed list on torusapps.com.")
            OptionRow("Check and download automatically", onClick = { set { it.copy(autoUpdate = !s.autoUpdate) } }, toggle = s.autoUpdate, icon = Icons.Rounded.SystemUpdate,
                subtitle = "When a new version is ready, a message asks whether to update; choosing Update now installs it")

            Group("About")
            OptionRow("Torus Retro TV ${BuildConfig.VERSION_NAME}", "", { open(ctx, TorusLinks.PAGE) }, icon = Icons.Rounded.Info, subtitle = "${TorusLinks.DEVELOPER} · torusapps.com")
            OptionRow("More free apps", "torusapps.com", { open(ctx, TorusLinks.HOME) }, icon = Icons.Rounded.Public)
            OptionRow("Privacy", "", { open(ctx, TorusLinks.PRIVACY) }, icon = Icons.Rounded.Info,
                subtitle = "No account, no adverts, no tracking. The only internet use is covers (if on) and update checks.")
            OptionRow("Licences", "", { Nav.go(Route.Licences) }, icon = Icons.Rounded.Info, subtitle = "The open-source engines and catalogue inside this app")
        }
    }
}

private fun lookLabel(l: Look) = when (l) { Look.CRT -> "TV scanlines"; Look.LCD -> "Handheld screen"; Look.SHARP -> "Sharp pixels"; Look.SMOOTH -> "Smooth" }

private fun open(c: android.content.Context, url: String) {
    runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Toast.show("Open $url on your phone or computer.") }
}

/** A line of information (not something to press), so the remote doesn't stop on it. */
@Composable
private fun InfoRow(title: String, value: String, subtitle: String) {
    val pal = LocalPalette.current
    androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = 22.dp, vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = pal.text)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = pal.muted)
        }
        Text(value, style = MaterialTheme.typography.titleMedium, color = pal.muted)
    }
}

@Composable
private fun Group(title: String) {
    val pal = LocalPalette.current
    Spacer(Modifier.height(18.dp))
    Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = pal.accent, modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
}
