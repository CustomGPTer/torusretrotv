package uk.jj.torusretrotv.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One JSON file on the TV, kept in memory as a flow and written back (atomically) shortly after each change. */
class JsonStore<T>(private val file: File, private val serializer: KSerializer<T>, private val tidy: (T) -> T = { it }, default: () -> T) {
    private val _flow = MutableStateFlow(read() ?: default())
    val flow: StateFlow<T> = _flow
    val value: T get() = _flow.value

    init {
        @OptIn(FlowPreview::class)
        scope.launch { _flow.drop(1).debounce(400).collect { write(it) } }
    }

    fun update(f: (T) -> T) { synchronized(this) { _flow.value = f(_flow.value) } }
    fun set(v: T) { _flow.value = v }

    /** Reads the file again (after another process changed it). */
    fun reload() { read()?.let { _flow.value = it } }

    /** Writes now (used before the app may be killed). */
    fun flush() = write(_flow.value)

    /** The file, or its backup if the file is missing or unreadable (a write that was cut off). */
    private fun read(): T? = parse(file) ?: parse(File(file.path + ".bak"))
    private fun parse(f: File): T? = runCatching { if (f.exists()) tidy(json.decodeFromString(serializer, f.readText())) else null }.getOrNull()

    /** True when the last write reached the disk. */
    @Volatile var lastWriteOk = true; private set

    /**
     * Writes safely: the new document to a temporary file (synced), the current one kept as .bak, then swapped in.
     * Whatever fails, the file afterwards is either the old document or the complete new one, and the backup is
     * there for [read]. One writer at a time.
     */
    @Synchronized private fun write(v: T) {
        lastWriteOk = runCatching {
            file.parentFile?.mkdirs()
            val text = json.encodeToString(serializer, v)
            val tmp = File(file.path + ".tmp")
            java.io.FileOutputStream(tmp).use { o -> o.write(text.toByteArray()); o.fd.sync() }
            val bak = File(file.path + ".bak")
            if (file.exists()) {
                bak.delete()
                check(file.renameTo(bak)) { "couldn't keep the backup" }
            }
            if (!tmp.renameTo(file)) {
                // Put the previous document back; the new one is lost but nothing that was saved is.
                bak.renameTo(file); tmp.delete()
                error("couldn't replace ${file.name}")
            }
        }.onFailure { android.util.Log.w("JsonStore", "write ${file.name}: ${it.message}") }.isSuccess
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

enum class AppTheme(val label: String) { MIDNIGHT("Midnight"), ARCADE("Arcade"), CARBON("Carbon"), SUNSET("Sunset"), OCEAN("Ocean"), FOREST("Forest") }
enum class RegionPref(val label: String) { EUROPE("UK and Europe first"), USA("USA first"), JAPAN("Japan first"), ALL("Show every version") }
enum class ResumeMode(val label: String) { AUTO("Automatic"), ASK("Ask each time"), OFF("Off") }

@Serializable
data class Settings(
    val theme: AppTheme = AppTheme.MIDNIGHT,
    val introOnStart: Boolean = true,
    val introSound: Boolean = true,
    val uiSounds: Boolean = true,
    val music: Boolean = false,
    val musicVolume: Float = 0.35f,
    val lightMotion: Boolean = false,
    val coverDownload: Boolean = true,
    val region: RegionPref = RegionPref.EUROPE,
    val resume: ResumeMode = ResumeMode.AUTO,
    val rewind: Boolean = true,
    val lowLatency: Boolean = true,
    val looks: Map<String, String> = emptyMap(),
    val screensaver: Boolean = true,
    val screensaverMinutes: Int = 5,
    val autoUpdate: Boolean = true,
    val linkToken: String = "",
    val phoneLink: Boolean = true,
    val profile: String = "p1",
    val askProfile: Boolean = true,
    val firstRunDone: Boolean = false,
    /** Controllers (by their Android descriptor) labelled the Nintendo way round: A right, B bottom. */
    val swapFace: List<String> = emptyList(),
    /** Games whose multi-player adapter was switched on or off by hand (pause menu > Controls). */
    val multitap: Map<String, Boolean> = emptyMap(),
    /** A parent's PIN (stored as a SHA-256 hash): when set, leaving a Kids profile or changing profiles needs it. */
    val parentPin: String = "",
)

@Serializable
data class Profile(
    val id: String,
    val name: String,
    val colour: Int = 0,
    val kids: Boolean = false,
    val favourites: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
    val playSeconds: Map<String, Long> = emptyMap(),
    val lastPlayed: Map<String, Long> = emptyMap(),
    /** Kids profiles: games whose age rating isn't known are shown only when this is on. */
    val kidsUnrated: Boolean = false,
    /** Kids profiles: the highest age rating shown: "E" (everyone), "E10+" or "T" (teen). */
    val kidsLevel: String = "E10+",
    /** Kids profiles: games an adult has allowed by hand, whatever their rating. */
    val approved: List<String> = emptyList(),
) {
    /** Every reference to a game changed to its new identity. Two that become the same game are one from then on. */
    fun reId(ids: Map<String, String>): Profile {
        fun n(id: String) = ids[id] ?: id
        return copy(
            favourites = favourites.map(::n).distinct(), recent = recent.map(::n).distinct(), approved = approved.map(::n).distinct(),
            playSeconds = playSeconds.entries.groupBy({ n(it.key) }, { it.value }).mapValues { it.value.sum() },
            lastPlayed = lastPlayed.entries.groupBy({ n(it.key) }, { it.value }).mapValues { it.value.max() },
        )
    }

    /** Each game listed once. (1.0.6 and before could list one twice, which closed the app as soon as Home was shown.) */
    fun tidy(): Profile = copy(favourites = favourites.distinct(), recent = recent.distinct(), approved = approved.distinct())
}

@Serializable
data class Profiles(
    val list: List<Profile> = listOf(Profile("p1", "Player 1", 0)),
    /** Profiles that were removed, kept with their identity so their saves come back if they're restored. */
    val removed: List<Profile> = emptyList(),
)

/** The app's saved state: settings and profiles. Library data lives in [uk.jj.torusretrotv.library.Library]. */
object Store {
    lateinit var settings: JsonStore<Settings>; private set
    lateinit var profiles: JsonStore<Profiles>; private set
    lateinit var dir: File; private set
    private var ready = false

    fun init(c: Context) {
        if (ready) return
        dir = c.filesDir
        settings = JsonStore(File(dir, "settings.json"), Settings.serializer()) { Settings() }
        profiles = JsonStore(File(dir, "profiles.json"), Profiles.serializer(), { ps -> Profiles(ps.list.map { it.tidy() }.distinctBy { it.id }.ifEmpty { Profiles().list }, ps.removed.map { it.tidy() }) }) { Profiles() }
        ready = true
    }

    val profile: Profile get() = profiles.value.list.firstOrNull { it.id == settings.value.profile } ?: profiles.value.list.first()

    fun updateProfile(id: String = profile.id, f: (Profile) -> Profile) =
        profiles.update { ps -> ps.copy(list = ps.list.map { if (it.id == id) f(it) else it }) }

    fun toggleFavourite(gameId: String) = updateProfile { p ->
        p.copy(favourites = if (gameId in p.favourites) p.favourites - gameId else listOf(gameId) + p.favourites)
    }

    fun markPlayed(gameId: String, seconds: Long, profileId: String = profile.id, at: Long = System.currentTimeMillis()) = updateProfile(profileId) { p ->
        p.copy(
            recent = (listOf(gameId) + p.recent.filter { it != gameId }).take(40),
            playSeconds = p.playSeconds + (gameId to ((p.playSeconds[gameId] ?: 0) + seconds)),
            lastPlayed = p.lastPlayed + (gameId to at),
        )
    }

    fun flushAll() { if (ready) { settings.flush(); profiles.flush() } }
}
