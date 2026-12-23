package uk.jj.torusretrotv.library

import android.content.Context
import android.graphics.BitmapFactory
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import uk.jj.torusretrotv.core.JsonStore
import uk.jj.torusretrotv.core.Store
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Colours taken from a game's cover, used to tint the screen behind it. */
@Serializable
data class Tint(val main: Int, val dark: Int, val vivid: Int)

/**
 * Cover pictures and gameplay shots. When "Download covers" is on, each game's pictures are fetched
 * once from the free libretro thumbnail library (only the game's catalogue name is sent) and kept
 * on the TV. With it off, nothing is ever fetched and tiles show the system's own artwork.
 */
object Covers {
    enum class Kind(val folder: String) { BOX("Named_Boxarts"), SNAP("Named_Snaps"), TITLE("Named_Titles") }
    private enum class Got { OK, ABSENT, TRANSIENT }
    private const val HOST = "https://thumbnails.libretro.com/"
    /** Null until set up (the game's own process only reads pictures, it never fetches). */
    @Volatile private var dir: File? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(3)
    private val inFlight = HashSet<String>()
    private var tints: JsonStore<Map<String, Tint>>? = null
    private var misses: JsonStore<Map<String, Long>>? = null
    /** Network trouble: these aren't retried for a few minutes, but never written down as "no picture". */
    private val backoff = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Bumped when downloads are switched off or the pictures cleared: jobs from before stop and publish nothing. */
    private val generation = java.util.concurrent.atomic.AtomicInteger(0)
    /** Bumped whenever a picture arrives, so screens redraw. */
    val version = MutableStateFlow(0)

    fun init(c: Context) {
        dir = File(c.filesDir, "covers").apply { mkdirs() }
        tints = JsonStore(File(c.filesDir, "tints.json"), MapSerializer(String.serializer(), Tint.serializer())) { emptyMap() }
        misses = JsonStore(File(c.filesDir, "cover-misses.json"), MapSerializer(String.serializer(), Long.serializer())) { emptyMap() }
    }

    /** For the game's process: pictures already on the TV can be shown (the loading screen); nothing is fetched or written. */
    fun initReadOnly(c: Context) { if (dir == null) dir = File(c.filesDir, "covers") }

    /** libretro's rule: these characters become underscores in file names. */
    private fun safe(name: String) = name.replace(Regex("[&*/:`<>?\\\\|\"]"), "_")

    fun file(g: Game, k: Kind): File? = dir?.let { File(it, "${g.system}/${k.name.lowercase()}/${safe(g.fullName)}.png") }

    /** The picture to show, if it's on the TV. Never throws. */
    fun local(g: Game, k: Kind): File? = runCatching { file(g, k)?.takeIf { it.exists() && it.length() > 0 } }.getOrNull()

    fun tint(g: Game): Tint? = tints?.value?.get(g.id)

    /** Fetches missing pictures for these games in the background (no-op when downloads are off). */
    fun fetch(games: List<Game>, kinds: List<Kind> = listOf(Kind.BOX, Kind.SNAP)) {
        if (!Store.settings.value.coverDownload) return
        val m = misses ?: return
        val gen = generation.get()
        for (g in games) for (k in kinds) {
            val sys = g.gameSystem ?: continue
            val f = file(g, k) ?: continue
            if (f.exists()) { if (k == Kind.BOX && tint(g) == null) scope.launch { tintFrom(g, f) }; continue }
            // Only titles from the catalogue are looked up: a private file name never leaves the TV.
            if (!g.known) continue
            val key = "${g.system}/${k.name}/${g.fullName}"
            val missed = m.value[key]
            if (missed != null && System.currentTimeMillis() - missed < 14L * 86400_000) continue
            backoff[key]?.let { if (System.currentTimeMillis() < it) continue }
            synchronized(inFlight) { if (!inFlight.add(key)) continue }
            scope.launch {
                try {
                    gate.withPermit {
                        // Asked again just before each request: switching downloads off (or clearing) stops what's queued.
                        if (!Store.settings.value.coverDownload || generation.get() != gen) return@withPermit
                        var got = download(sys.catalogue, k, g.fullName, f)
                        if (got == Got.ABSENT && g.fullName != g.title) got = download(sys.catalogue, k, g.title, f)
                        if (generation.get() != gen) { f.delete(); return@withPermit }
                        when (got) {
                            Got.OK -> { backoff.remove(key); if (size >= 0) size += f.length(); if (k == Kind.BOX) tintFrom(g, f); version.value++ }
                            // Only a confirmed "there's no such picture" is remembered for two weeks.
                            Got.ABSENT -> m.update { it + (key to System.currentTimeMillis()) }
                            Got.TRANSIENT -> backoff[key] = System.currentTimeMillis() + 10 * 60_000
                        }
                    }
                } finally { synchronized(inFlight) { inFlight.remove(key) } }
            }
        }
    }

    private fun download(system: String, k: Kind, name: String, to: File): Got = runCatching {
        val url = HOST + enc(system) + "/" + k.folder + "/" + enc(safe(name)) + ".png"
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "TorusRetroTV")
        try {
            val code = c.responseCode
            if (code == 404 || code == 410) return Got.ABSENT
            if (code != 200) return Got.TRANSIENT
            to.parentFile?.mkdirs()
            val tmp = File(to.path + ".part")
            c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            // Only keep it if it really is a picture.
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.path, o)
            if (o.outWidth <= 0) { tmp.delete(); return Got.ABSENT }
            if (!tmp.renameTo(to)) { tmp.delete(); return Got.TRANSIENT }
            Got.OK
        } finally { c.disconnect() }
    }.getOrDefault(Got.TRANSIENT)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    internal fun tintFrom(g: Game, f: File) {
        val t = tints ?: return
        runCatching {
            val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return
            val p = Palette.from(bmp).maximumColorCount(16).generate()
            val main = p.getDominantColor(0xFF1B2236.toInt())
            val dark = p.getDarkMutedColor(p.getDarkVibrantColor(0xFF0B0F1A.toInt()))
            val vivid = p.getVibrantColor(p.getLightVibrantColor(main))
            t.update { it + (g.id to Tint(main, dark, vivid)) }
            bmp.recycle()
        }
    }

    /** Downloads were switched off: whatever is queued stops. */
    fun stop() { generation.incrementAndGet() }

    /** Lets every missing picture be tried again (Settings). */
    fun retryMissing() { misses?.set(emptyMap()); backoff.clear() }

    /** How much space the pictures use, and clearing them. Kept up to date as pictures arrive, so Settings doesn't walk the folder. */
    @Volatile private var size = -1L
    fun bytes(): Long { if (size < 0) size = dir?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0; return size }
    fun clear() { generation.incrementAndGet(); dir?.let { it.deleteRecursively(); it.mkdirs() }; tints?.set(emptyMap()); misses?.set(emptyMap()); backoff.clear(); size = 0; version.value++ }
}
