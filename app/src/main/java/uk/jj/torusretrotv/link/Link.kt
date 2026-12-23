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

    /** Opening, closing and changing the link all happen here, one after another, so they can never cross. */
    private val work = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "link-work").apply { isDaemon = true } }
    /** Whether the link should be listening: set as soon as it's asked for, so a start that's still waiting its turn is dropped by a later stop. */
    @Volatile private var wanted = false

    /** A new code: every phone that had the old one is signed out now (open connections are closed) and must scan again. */
    fun newToken() {
        Store.settings.update { it.copy(linkToken = "") }; token(); refreshUrl()
        val rs = remotes.toList(); remotes.clear()
        rs.forEach { it.send("x"); it.close() }
    }

    /** Starts (or refreshes) the link in the background: opening a port is network work. */
    fun start(c: Context) {
        app = c.applicationContext
        wanted = true
        work.execute {
            if (!wanted) return@execute
            if (!Store.settings.value.phoneLink) { shut(); return@execute }
            if (http == null) {
                token()
                val h = Http(::handle, ::socket)
                runCatching { h.start(8485..8494) }.onSuccess { http = h }
            }
            if (!wanted) { shut(); return@execute }
            address()
        }
    }

    fun stop() {
        wanted = false; url.value = null
        work.execute { if (!wanted) shut() }
    }

    private fun shut() {
        val h = http; http = null; url.value = null
        val rs = remotes.toList(); remotes.clear()
        rs.forEach { it.close() }; h?.stop()
    }

    fun refreshUrl() { work.execute(::address) }
    private fun address() { val h = http; url.value = if (h == null) null else Http.address()?.let { "http://$it:${h.port}/?k=${token()}" } }

    /** Whether the link is listening now. (For tests: after everything asked for so far has been done.) */
    internal fun listening(): Boolean = work.submit<Boolean> { http != null }.get()

    fun setPlaying(g: Game?) { playing.value = g; broadcast() }

    private fun broadcast() { val s = "s" + info().toString(); remotes.forEach { it.send(s) } }

    private fun ok(r: Request): Boolean {
        val t = token()
        return r.query["k"] == t || r.cookie("trtv") == t
    }

    private fun handle(r: Request): Response {
        if (!ok(r)) {
            // Typed the address without the code: a small page to enter it (nothing else is shown until it's right).
            if (r.path == "/" && r.method == "GET") return pairPage(null)
            if (r.path == "/pair" && r.method == "POST") {
                val code = r.text(64).trim().lowercase().filter { it.isLetterOrDigit() }
                return if (code == token()) Response(303, "text/plain", ByteArray(0), mapOf("Location" to "/?k=$code", "Cache-Control" to "no-store"))
                else pairPage("That code didn't match. Check it on the TV (Settings › Your phone).")
            }
            if (r.path == "/outfit.ttf") return Response(200, "font/ttf", app.assets.open("link/outfit.ttf").use { it.readBytes() }, mapOf("Cache-Control" to "max-age=604800"))
            return Response.forbidden
        }
        return when {
            r.path == "/" -> page()
            r.path == "/outfit.ttf" -> Response(200, "font/ttf", app.assets.open("link/outfit.ttf").use { it.readBytes() }, mapOf("Cache-Control" to "max-age=604800"))
            r.path == "/api/info" -> Response.json(info().toString())
            r.path == "/api/games" -> Response.json(games(r.query["q"] ?: "", r.query["filter"] ?: "all").toString())
            r.path.startsWith("/cover/") -> cover(r.path.removePrefix("/cover/"))
            r.path == "/api/play" && r.method == "POST" -> play(r.query["id"] ?: "")
            r.path == "/api/fav" && r.method == "POST" -> fav(r.query["id"] ?: "")
            r.path == "/api/type" && r.method == "POST" -> {
                val t = r.text(400).trim()
                if (MainActivity.current == null || !MainActivity.visible) refuse("Open Torus Retro TV on the TV first.")
                else { ui { VoiceSearch.result = t; Nav.switch(Tab.SEARCH) }; Response.json("{\"ok\":true}") }
            }
            r.path == "/api/upload" && r.method == "POST" -> upload(r)
            r.path == "/api/sent" -> Response.json(sent().toString())
            r.path == "/api/sent/delete" && r.method == "POST" -> { deleteSent(r.query["name"] ?: ""); Response.json("{\"ok\":true}") }
            r.path == "/api/network" && r.method == "POST" -> network(r)
            r.path == "/api/sources" -> Response.json(sources().toString())
            else -> Response.notFound
        }
    }

    private fun ui(f: () -> Unit) = main.post(f)

    /** A refusal the phone shows as it is (built as JSON, so names with quotes in them can't break it). */
    private fun refuse(message: String, status: Int = 200, exists: Boolean = false) =
        Response.json(buildJsonObject { put("ok", false); if (exists) put("exists", true); put("message", message) }.toString(), status)

    /** The code-entry page for a browser that came without the code. */
    private fun pairPage(error: String?): Response {
        val html = """<!DOCTYPE html><html lang="en-GB"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Torus Retro TV</title>
<style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:#05060D;color:#F1F3FB;font-family:system-ui,sans-serif}form{width:min(90vw,380px);background:#10152A;border-radius:20px;padding:26px}
h1{font-size:24px;margin:0 0 8px}p{color:#A3ABC6;line-height:1.45;margin:0 0 16px}input{width:100%;box-sizing:border-box;height:54px;border-radius:14px;border:1px solid #212A4A;background:#171E38;color:#fff;font-size:20px;padding:0 16px;letter-spacing:.1em}
button{margin-top:14px;width:100%;height:52px;border:0;border-radius:26px;font-size:17px;font-weight:700;color:#fff;background:linear-gradient(135deg,#6E8BFF,#FF5FD2)}.e{color:#FF5D73}</style></head>
<body><form method="post" action="/pair" onsubmit="event.preventDefault();fetch('/pair',{method:'POST',body:this.c.value,redirect:'follow'}).then(r=>{if(r.redirected||r.url.includes('k='))location=r.url;else r.text().then(t=>{document.open();document.write(t);document.close()})})">
<h1>Torus Retro TV</h1><p>Type the code shown on the TV under the address (Settings › Your phone).</p>${if (error != null) "<p class=e>$error</p>" else ""}
<input name="c" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="code" autofocus><button>Connect</button></form></body></html>"""
        return Response(200, "text/html; charset=utf-8", html.toByteArray(), mapOf("Cache-Control" to "no-store"))
    }

    private fun page(): Response {
        val html = app.assets.open("link/index.html").use { it.readBytes() }.toString(Charsets.UTF_8)
            .replace("__TOKEN__", token()).replace("__VERSION__", BuildConfig.VERSION_NAME)
        return Response(200, "text/html; charset=utf-8", html.toByteArray(),
            mapOf("Cache-Control" to "no-store", "Set-Cookie" to "trtv=${token()}; Path=/; Max-Age=31536000; SameSite=Strict"))
    }

    /** What the TV calls itself in its own settings, so two TVs can be told apart on a phone. */
    private val tvName: String by lazy {
        runCatching { android.provider.Settings.Global.getString(app.contentResolver, android.provider.Settings.Global.DEVICE_NAME) }.getOrNull()?.trim()?.take(40)?.ifBlank { null } ?: "Torus Retro TV"
    }

    fun info(): JsonObject = buildJsonObject {
        put("name", tvName)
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

    /** The library for the phone: filtered (favourites, a system) and searched first, then limited, so nothing is missed. */
    private fun games(q: String, filter: String): JsonArray {
        val fav = Store.profile.favourites.toSet()
        val recent = Store.profile.recent
        val list = Library.visible(Library.data.value.games).filter { it.system != "unsorted" }
        val titles = Library.titles(list, Store.settings.value.region).map { it.main }
            .filter { g -> when (filter) { "all", "" -> true; "fav" -> g.id in fav; else -> g.system == filter } }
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
        val g = Library.visibleGame(id) ?: return Response.notFound
        val f = Covers.local(g, Covers.Kind.BOX) ?: Covers.local(g, Covers.Kind.SNAP) ?: return Response.notFound
        return Response(200, "image/png", headers = mapOf("Cache-Control" to "max-age=86400"), stream = f.inputStream(), streamLength = f.length())
    }

    private fun play(id: String): Response {
        // Only games the TV's current profile may see (a Kids profile's limits apply to phones too).
        val g = Library.visibleGame(id) ?: return refuse("That game isn't available on the TV's current profile.")
        if (playing.value != null) return refuse("A game is already running on the TV. Leave it first.")
        if (!Library.isOnline(g)) return Response.json(buildJsonObject { put("ok", false); put("message", uk.jj.torusretrotv.ui.Actions.offlineAdvice(g)) }.toString())
        if (MainActivity.current == null || !MainActivity.visible) return refuse("Open Torus Retro TV on the TV first.")
        // The same decision as the TV: with Ask each time and a saved place, the TV shows the choice.
        if (Store.settings.value.resume == uk.jj.torusretrotv.core.ResumeMode.ASK && uk.jj.torusretrotv.emu.Saves.hasResume(g)) {
            ui { Nav.go(uk.jj.torusretrotv.ui.Route.Game(g.id)) }
            return Response.json("{\"ok\":true,\"message\":\"Choose Resume or Start again on the TV.\"}")
        }
        ui { uk.jj.torusretrotv.ui.Actions.play(g) }
        return Response.json("{\"ok\":true}")
    }

    private fun fav(id: String): Response {
        val g = Library.visibleGame(id) ?: return refuse("That game isn't in the library any more.")
        val now = g.id !in Store.profile.favourites
        ui { Store.toggleFavourite(g.id) }
        return Response.json("{\"ok\":true,\"fav\":$now}")
    }

    // ---------------------------------------------------------------- sending games

    /** Files that are games (they show in the library) and files that go with a game (a disc's tracks and sheets). */
    private val gameTypes: Set<String> get() = Systems.allExtensions + setOf("cue", "m3u", "zip", "7z", "ccd")
    private val companionTypes = setOf("img", "sub", "bin", "iso", "wav", "ecm")
    private val allowed: Set<String> get() = gameTypes + companionTypes

    private fun safeName(n: String) = n.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[\\u0000-\\u001f:*?\"<>|]"), "_").trim().take(180)

    private fun upload(r: Request): Response {
        val name = safeName(r.query["name"] ?: "")
        if (name.isBlank() || name.startsWith(".")) return refuse("No file name.", 400)
        val ext = name.substringAfterLast('.', "").lowercase()
        val bios = BiosFiles.isBiosName(name)
        if (ext !in allowed && !bios) return refuse("$name isn't a game file this TV can play.", 400)
        val size = r.length
        if (size == 0L) return refuse("$name is empty, so it wasn't sent.", 400)
        val dir = Sources.inbox(app)
        val out = File(dir, name)
        // Replacing a file already on the TV only when the phone said so (after asking the player).
        if (out.exists() && r.query["replace"] != "1") return refuse("$name is already on the TV.", 409, exists = true)
        val free = StatFs(dir.path).availableBytes
        if (size > 0 && size > free - (if (size > 100L * 1024 * 1024) 300L else 20L) * 1024 * 1024) return refuse("There isn't room on the TV for $name. Use a USB drive or network folder for big games.", 413)
        // Each transfer has its own temporary file, so two phones sending the same name can't mix them up.
        val tmp = File(dir, ".$name.${java.util.UUID.randomUUID().toString().take(8)}.part")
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
            if (done == 0L || (size > 0 && done != size)) { tmp.delete(); return refuse("$name didn't arrive in full. Try again.", 400) }
            // Swapped in in one step: the old file stays until the new one is complete and in place.
            val moved = runCatching { java.nio.file.Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE) }.isSuccess
            if (!moved) { tmp.delete(); return refuse("$name couldn't be saved on the TV. Check its free space.", 500) }
        } catch (e: Exception) {
            tmp.delete(); return refuse("$name didn't arrive in full. Try again.", 400)
        } finally { uploads.value = uploads.value - name; if (tmp.exists()) tmp.delete() }
        val kind = when { bios -> "firmware"; ext in gameTypes -> "game"; else -> "companion" }
        if (bios) runCatching { BiosFiles.offer(uk.jj.torusretrotv.library.Node.Plain(out)) }
        ui {
            Sources.ensureInbox(app); Sources.scanAll(app, only = "inbox")
            uk.jj.torusretrotv.ui.Toast.show(when (kind) { "firmware" -> "Firmware $name arrived from your phone"; "companion" -> "$name arrived (it goes with a disc game)"; else -> "$name arrived from your phone" })
        }
        return Response.json("{\"ok\":true,\"kind\":\"$kind\"}")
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
        // Passwords aren't taken from the phone (this page is on plain local HTTP): they're typed on the TV.
        if (f("pass").isNotEmpty()) return refuse("For safety, type the password on the TV: Add games › Network folder.")
        val err = runBlocking { Sources.addNetwork(app, f("path"), f("user"), "") }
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
                // Checked every time: after a new code, this phone's commands stop at once.
                if (!ok(r)) { runCatching { ws.send("x") }; break }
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
