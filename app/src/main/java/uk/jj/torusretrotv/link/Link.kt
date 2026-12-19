package uk.jj.torusretrotv.link

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import uk.jj.torusretrotv.BuildConfig
import uk.jj.torusretrotv.MainActivity
import uk.jj.torusretrotv.core.JsonStore
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.BiosFiles
import uk.jj.torusretrotv.library.Covers
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.Library
import uk.jj.torusretrotv.library.SourceKind
import uk.jj.torusretrotv.library.Sources
import uk.jj.torusretrotv.library.Systems
import uk.jj.torusretrotv.ui.Nav
import uk.jj.torusretrotv.ui.Tab
import uk.jj.torusretrotv.ui.VoiceSearch
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The phone companion. A phone on the same Wi-Fi scans the TV's code and gets a page to: use the
 * phone as a remote or a controller, browse the library and start games, send game files to the TV,
 * type searches and add network folders. Everything stays on the home network.
 */
object Link {
    const val PAD_PORTS_FROM = 8495
    private var http: Http? = null
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val remotes = CopyOnWriteArrayList<WebSocket>()

    /** The game running on the TV now (shown on the phone, which then offers the controller). */
    val playing = MutableStateFlow<Game?>(null)
    /** Address phones open, or null when the link is off or the TV has no network. */
    val url = MutableStateFlow<String?>(null)
    /** Files arriving from a phone: name to 0..1. */
    val uploads = MutableStateFlow<Map<String, Float>>(emptyMap())

    fun token(): String {
        Store.settings.value.linkToken.takeIf { it.length >= 10 }?.let { return it }
        val abc = "abcdefghjkmnpqrstuvwxyz23456789"
        val r = SecureRandom()
        val t = (1..12).map { abc[r.nextInt(abc.length)] }.joinToString("")
        Store.settings.update { it.copy(linkToken = t) }
        return t
    }

    /** A new code: phones that had the old one need to scan again. */
    fun newToken() { Store.settings.update { it.copy(linkToken = "") }; token(); refreshUrl() }

    /** Starts (or refreshes) the link on a background thread: opening a port is network work. */
    fun start(c: Context) {
        app = c.applicationContext
        Thread({ synchronized(this) {
            if (!Store.settings.value.phoneLink) { stop(); return@synchronized }
            if (http != null) { refreshUrl(); return@synchronized }
            token()
            val h = Http(::handle, ::socket)
            runCatching { h.start(8485..8494) }.onSuccess { http = h }
            refreshUrl()
        } }, "link-start").start()
    }

    fun stop() {
        val h = http; http = null; url.value = null
        val rs = remotes.toList(); remotes.clear()
        Thread { h?.stop(); rs.forEach { it.close() } }.start()
    }

    fun refreshUrl() {
        val h = http ?: run { url.value = null; return }
        Thread { url.value = Http.address()?.let { "http://$it:${h.port}/?k=${token()}" } }.start()
    }

    fun setPlaying(g: Game?) { playing.value = g; broadcast() }

    private fun broadcast() { val s = "s" + info().toString(); remotes.forEach { it.send(s) } }

    private fun ok(r: Request): Boolean {
        val t = token()
        return r.query["k"] == t || r.cookie("trtv") == t
    }

    private fun handle(r: Request): Response {
        if (!ok(r)) return Response.forbidden
        return when {
            r.path == "/" -> page()
            r.path == "/outfit.ttf" -> Response(200, "font/ttf", app.assets.open("link/outfit.ttf").use { it.readBytes() }, mapOf("Cache-Control" to "max-age=604800"))
            r.path == "/api/info" -> Response.json(info().toString())
            r.path == "/api/games" -> Response.json(games(r.query["q"] ?: "").toString())
            r.path.startsWith("/cover/") -> cover(r.path.removePrefix("/cover/"))
            r.path == "/api/play" && r.method == "POST" -> play(r.query["id"] ?: "")
            r.path == "/api/fav" && r.method == "POST" -> { val id = r.query["id"] ?: ""; ui { Store.toggleFavourite(id) }; Response.json("{\"ok\":true}") }
            r.path == "/api/type" && r.method == "POST" -> { val t = r.text(400).trim(); ui { VoiceSearch.result = t; Nav.switch(Tab.SEARCH) }; Response.json("{\"ok\":true}") }
            r.path == "/api/upload" && r.method == "POST" -> upload(r)
            r.path == "/api/sent" -> Response.json(sent().toString())
            r.path == "/api/sent/delete" && r.method == "POST" -> { deleteSent(r.query["name"] ?: ""); Response.json("{\"ok\":true}") }
            r.path == "/api/network" && r.method == "POST" -> network(r)
            r.path == "/api/sources" -> Response.json(sources().toString())
            else -> Response.notFound
        }
    }

    private fun ui(f: () -> Unit) = main.post(f)

    private fun page(): Response {
        val html = app.assets.open("link/index.html").use { it.readBytes() }.toString(Charsets.UTF_8)
            .replace("__TOKEN__", token()).replace("__VERSION__", BuildConfig.VERSION_NAME)
        return Response(200, "text/html; charset=utf-8", html.toByteArray(),
            mapOf("Cache-Control" to "no-store", "Set-Cookie" to "trtv=${token()}; Path=/; Max-Age=31536000; SameSite=Strict"))
    }

    fun info(): JsonObject = buildJsonObject {
        put("name", Store.settings.value.tvName.ifBlank { "Torus Retro TV" })
        put("version", BuildConfig.VERSION_NAME)
        put("games", Library.data.value.games.size)
        put("padPorts", "${PAD_PORTS_FROM}-${PAD_PORTS_FROM + 4}")
        playing.value?.let { g ->
            put("playing", buildJsonObject {
                put("id", g.id); put("title", g.title); put("system", g.system)
                put("short", g.gameSystem?.short ?: ""); put("analog", g.system in setOf("n64", "ps1", "psp"))
            })
        }
    }

    private fun games(q: String): JsonArray {
        val fav = Store.profile.favourites.toSet()
        val recent = Store.profile.recent
        val list = Library.visible(Library.data.value.games).filter { it.system != "unsorted" }
        val titles = Library.titles(list, Store.settings.value.region).map { it.main }
        val words = q.lowercase().split(' ').filter { it.isNotBlank() }
        val hits = titles.filter { g -> words.all { w -> w in g.title.lowercase() || w in (g.gameSystem?.name ?: "").lowercase() } }
            .sortedWith(compareBy<Game>({ if (it.id in recent) recent.indexOf(it.id) else 9999 }, { it.title.lowercase() })).take(600)
        return buildJsonArray {
            for (g in hits) add(buildJsonObject {
                put("id", g.id); put("title", g.title); put("system", g.system); put("short", g.gameSystem?.short ?: "")
                put("year", g.year); put("fav", g.id in fav); put("cover", Covers.local(g, Covers.Kind.BOX) != null)
                put("online", Library.isOnline(g)); put("recent", g.id in recent)
            })
        }
    }

    private fun cover(id: String): Response {
        val g = Library.game(id) ?: return Response.notFound
        val f = Covers.local(g, Covers.Kind.BOX) ?: Covers.local(g, Covers.Kind.SNAP) ?: return Response.notFound
        return Response(200, "image/png", headers = mapOf("Cache-Control" to "max-age=86400"), stream = f.inputStream(), streamLength = f.length())
    }

    private fun play(id: String): Response {
        val g = Library.game(id) ?: return Response.json("{\"ok\":false,\"message\":\"That game isn't in the library any more.\"}")
        if (playing.value != null) return Response.json("{\"ok\":false,\"message\":\"A game is already running on the TV. Leave it first.\"}")
        if (!Library.isOnline(g)) return Response.json("{\"ok\":false,\"message\":\"That game's drive isn't plugged in.\"}")
        val a = MainActivity.current ?: return Response.json("{\"ok\":false,\"message\":\"Open Torus Retro TV on the TV first.\"}")
        ui { a.launchGame(g, 0, false) }
        return Response.json("{\"ok\":true}")
    }

    // ---------------------------------------------------------------- sending games

    private val allowed: Set<String> get() = Systems.allExtensions + setOf("cue", "m3u", "zip", "7z", "ccd", "img", "sub", "bin", "rom")

    private fun safeName(n: String) = n.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[\\u0000-\\u001f:*?\"<>|]"), "_").trim().take(180)

    private fun upload(r: Request): Response {
        val name = safeName(r.query["name"] ?: "")
        if (name.isBlank() || name.startsWith(".")) return Response.json("{\"ok\":false,\"message\":\"No file name.\"}", 400)
        val ext = name.substringAfterLast('.', "").lowercase()
        val bios = BiosFiles.isBiosName(name)
        if (ext !in allowed && !bios) return Response.json("{\"ok\":false,\"message\":\"$name isn't a game file this TV can play.\"}", 400)
        val size = r.length
        val dir = Sources.inbox(app)
        val free = StatFs(dir.path).availableBytes
        if (size > 0 && size > free - 300L * 1024 * 1024) return Response.json("{\"ok\":false,\"message\":\"There isn't room on the TV for $name. Use a USB drive or network folder for big games.\"}", 413)
        val out = File(dir, name); val tmp = File(dir, ".$name.part")
        var done = 0L; var last = 0L
        uploads.value = uploads.value + (name to 0f)
        try {
            tmp.outputStream().buffered(1 shl 20).use { o ->
                val buf = ByteArray(1 shl 18)
                while (true) {
                    val n = r.body.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    if (size > 0 && SystemClock.uptimeMillis() - last > 300) { last = SystemClock.uptimeMillis(); uploads.value = uploads.value + (name to done.toFloat() / size) }
                }
            }
            if (size > 0 && done != size) { tmp.delete(); return Response.json("{\"ok\":false,\"message\":\"$name didn't arrive in full. Try again.\"}", 400) }
            out.delete(); tmp.renameTo(out)
        } finally { uploads.value = uploads.value - name; if (tmp.exists() && !out.exists()) tmp.delete() }
        if (bios) runCatching { BiosFiles.offer(uk.jj.torusretrotv.library.Node.Plain(out)) }
        ui { Sources.ensureInbox(app); Sources.scanAll(app, only = "inbox"); uk.jj.torusretrotv.ui.Toast.show("$name arrived from your phone") }
        return Response.json("{\"ok\":true}")
    }

    private fun sent(): JsonArray = buildJsonArray {
        Sources.inbox(app).listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.sortedByDescending { it.lastModified() }?.forEach { f ->
            add(buildJsonObject { put("name", f.name); put("size", f.length()); put("time", f.lastModified()) })
        }
    }

    private fun deleteSent(name: String) {
        val f = File(Sources.inbox(app), safeName(name))
        if (f.isFile) f.delete()
        ui { Sources.scanAll(app, only = "inbox") }
    }

    // ---------------------------------------------------------------- network folders

    private fun network(r: Request): Response {
        val o = runCatching { JsonStore.json.parseToJsonElement(r.text()).jsonObject }.getOrNull() ?: return Response.json("{\"ok\":false}", 400)
        fun f(k: String) = o[k]?.jsonPrimitive?.content ?: ""
        val err = runBlocking { Sources.addNetwork(app, f("path"), f("user"), f("pass")) }
        return Response.json(buildJsonObject { put("ok", err == null); if (err != null) put("message", err) }.toString())
    }

    private fun sources(): JsonArray = buildJsonArray {
        val off = Library.offline.value
        Library.data.value.sources.forEach { s ->
            add(buildJsonObject { put("label", s.label); put("kind", s.kind.name.lowercase()); put("games", s.games); put("online", s.id !in off) })
        }
    }

    // ---------------------------------------------------------------- phone as a remote

    private fun socket(r: Request, ws: WebSocket) {
        if (!ok(r) || r.path != "/ws") { ws.close(); return }
        remotes += ws
        ws.send("s" + info().toString())
        try {
            while (true) {
                val m = ws.receive() ?: break
                if (m.startsWith("k")) key(m.substring(1))
            }
        } finally { remotes -= ws }
    }

    private fun key(name: String) {
        val code = when (name) {
            "up" -> KeyEvent.KEYCODE_DPAD_UP; "down" -> KeyEvent.KEYCODE_DPAD_DOWN; "left" -> KeyEvent.KEYCODE_DPAD_LEFT; "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "ok" -> KeyEvent.KEYCODE_DPAD_CENTER; "back" -> KeyEvent.KEYCODE_BACK; "menu" -> KeyEvent.KEYCODE_MENU
            "home" -> { ui { Nav.switch(Tab.HOME) }; return }
            "search" -> { ui { Nav.switch(Tab.SEARCH) }; return }
            else -> return
        }
        ui {
            val a = MainActivity.current ?: return@ui
            if (!MainActivity.visible) return@ui
            val t = SystemClock.uptimeMillis()
            a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            a.dispatchKeyEvent(KeyEvent(t, t + 30, KeyEvent.ACTION_UP, code, 0))
        }
    }

}
