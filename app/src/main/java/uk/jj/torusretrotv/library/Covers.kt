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
    private const val HOST = "https://thumbnails.libretro.com/"
    private lateinit var dir: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(3)
    private val inFlight = HashSet<String>()
    private lateinit var tints: JsonStore<Map<String, Tint>>
    private lateinit var misses: JsonStore<Map<String, Long>>
    /** Bumped whenever a picture arrives, so screens redraw. */
    val version = MutableStateFlow(0)

    fun init(c: Context) {
        dir = File(c.filesDir, "covers").apply { mkdirs() }
        tints = JsonStore(File(c.filesDir, "tints.json"), MapSerializer(String.serializer(), Tint.serializer())) { emptyMap() }
        misses = JsonStore(File(c.filesDir, "cover-misses.json"), MapSerializer(String.serializer(), Long.serializer())) { emptyMap() }
    }

    /** libretro's rule: these characters become underscores in file names. */
    private fun safe(name: String) = name.replace(Regex("[&*/:`<>?\\\\|\"]"), "_")

    fun file(g: Game, k: Kind): File = File(dir, "${g.system}/${k.name.lowercase()}/${safe(g.fullName)}.png")

    /** The picture to show, if it's on the TV. */
    fun local(g: Game, k: Kind): File? = file(g, k).takeIf { it.exists() && it.length() > 0 }

    fun tint(g: Game): Tint? = tints.value[g.id]

    /** Fetches missing pictures for these games in the background (no-op when downloads are off). */
    fun fetch(games: List<Game>, kinds: List<Kind> = listOf(Kind.BOX, Kind.SNAP)) {
        if (!Store.settings.value.coverDownload) return
        for (g in games) for (k in kinds) {
            val sys = g.gameSystem ?: continue
            val f = file(g, k)
            if (f.exists()) { if (k == Kind.BOX && tints.value[g.id] == null) scope.launch { tintFrom(g, f) }; continue }
            val key = "${g.system}/${k.name}/${g.fullName}"
            val missed = misses.value[key]
            if (missed != null && System.currentTimeMillis() - missed < 14L * 86400_000) continue
            synchronized(inFlight) { if (!inFlight.add(key)) continue }
            scope.launch {
                gate.withPermit {
                    val ok = download(sys.catalogue, k, g.fullName, f) || (g.fullName != g.title && download(sys.catalogue, k, g.title, f))
                    if (ok) { if (k == Kind.BOX) tintFrom(g, f); version.value++ } else misses.update { it + (key to System.currentTimeMillis()) }
                }
                synchronized(inFlight) { inFlight.remove(key) }
            }
        }
    }

    private fun download(system: String, k: Kind, name: String, to: File): Boolean = runCatching {
        val url = HOST + enc(system) + "/" + k.folder + "/" + enc(safe(name)) + ".png"
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "TorusRetroTV")
        try {
            if (c.responseCode != 200) return false
            to.parentFile?.mkdirs()
            val tmp = File(to.path + ".part")
            c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            // Only keep it if it really is a picture.
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.path, o)
            if (o.outWidth <= 0) { tmp.delete(); return false }
            tmp.renameTo(to)
        } finally { c.disconnect() }
    }.getOrDefault(false)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    internal fun tintFrom(g: Game, f: File) {
        runCatching {
            val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return
            val p = Palette.from(bmp).maximumColorCount(16).generate()
            val main = p.getDominantColor(0xFF1B2236.toInt())
            val dark = p.getDarkMutedColor(p.getDarkVibrantColor(0xFF0B0F1A.toInt()))
            val vivid = p.getVibrantColor(p.getLightVibrantColor(main))
            tints.update { it + (g.id to Tint(main, dark, vivid)) }
            bmp.recycle()
        }
    }

    /** How much space the pictures use, and clearing them. */
    fun bytes(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    fun clear() { dir.deleteRecursively(); dir.mkdirs(); tints.set(emptyMap()); misses.set(emptyMap()); version.value++ }
}
