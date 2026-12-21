package uk.jj.torusretrotv.emu

import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Process
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import uk.jj.torusretrotv.core.ResumeMode
import uk.jj.torusretrotv.core.Secret
import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.library.Smb
import uk.jj.torusretrotv.link.PhonePads
import uk.jj.torusretrotv.library.Game
import uk.jj.torusretrotv.library.GameSystem
import uk.jj.torusretrotv.library.Look
import uk.jj.torusretrotv.library.Systems
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * The game screen. It runs in its own process (":game"), so every engine starts from a clean slate
 * and leaving a game always frees everything. The library hears back how long you played.
 */
class GameActivity : ComponentActivity() {
    lateinit var game: Game; private set
    lateinit var sys: GameSystem; private set
    private var slot = 0
    private var fresh = false
    private var view: GLSurfaceView? = null
    private val content by lazy { Content(this) }
    private lateinit var input: Input
    private var started = 0L
    private var playedMs = 0L
    @Volatile private var running = false
    @Volatile private var surfaceSeen = false
    private var lastSram = 0L
    private var lastSramBytes: ByteArray? = null
    private var sramFailing = false
    private val devices = object : android.hardware.input.InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) {}
        override fun onInputDeviceChanged(id: Int) {}
        override fun onInputDeviceRemoved(id: Int) { input.forget(id) }
    }
    private var quitting = false

    // What the overlay shows.
    var phase by mutableStateOf(Phase.LOADING)
    var loadingText by mutableStateOf("")
    var loadingProgress by mutableStateOf(-1f)
    var error by mutableStateOf<String?>(null)
    var menuOpen by mutableStateOf(false)
    var menuShot by mutableStateOf<Bitmap?>(null)
    var hint by mutableStateOf(true)
    var toast by mutableStateOf<String?>(null)
    var look by mutableStateOf(Look.CRT)
    var fastForward by mutableStateOf(false)
    var rewinding by mutableStateOf(false)
    var discs by mutableStateOf(0)
    var disc by mutableStateOf(0)
    var slotsVersion by mutableStateOf(0)
    /** The phone page's address (for the code in the pause menu), when the phone link is on. */
    var linkUrl: String? = null; private set
    private var pad: PhonePads? = null
    /** Set by the pause menu: goes back one page, or returns false when already on the main page. */
    var menuBack: (() -> Boolean)? = null
    private val phoneMasks = IntArray(5)

    /** A phone's buttons while the pause menu is up: move and choose like a remote. */
    private fun phoneButtons(player: Int, mask: Int) {
        val prev = phoneMasks.getOrElse(player) { 0 }; if (player in phoneMasks.indices) phoneMasks[player] = mask
        if (!menuOpen) return
        val pressed = mask and prev.inv()
        val code = when {
            pressed and (1 shl Pad.UP) != 0 -> KeyEvent.KEYCODE_DPAD_UP
            pressed and (1 shl Pad.DOWN) != 0 -> KeyEvent.KEYCODE_DPAD_DOWN
            pressed and (1 shl Pad.LEFT) != 0 -> KeyEvent.KEYCODE_DPAD_LEFT
            pressed and (1 shl Pad.RIGHT) != 0 -> KeyEvent.KEYCODE_DPAD_RIGHT
            pressed and (1 shl Pad.B) != 0 || pressed and (1 shl Pad.START) != 0 -> KeyEvent.KEYCODE_DPAD_CENTER
            pressed and (1 shl Pad.A) != 0 -> KeyEvent.KEYCODE_BACK
            else -> return
        }
        runOnUiThread {
            val t = android.os.SystemClock.uptimeMillis()
            dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); dispatchKeyEvent(KeyEvent(t, t + 20, KeyEvent.ACTION_UP, code, 0))
        }
    }

    enum class Phase { LOADING, PLAYING, FAILED }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val g = runCatching { GAME_JSON.decodeFromString(Game.serializer(), intent.getStringExtra(EXTRA_GAME)!!) }.getOrNull()
        val s = g?.gameSystem
        if (g == null || s == null) { finish(); return }
        game = g; sys = s
        slot = intent.getIntExtra(EXTRA_SLOT, 0)
        fresh = intent.getBooleanExtra(EXTRA_FRESH, false)
        look = Engines.look(sys)
        input = Input(Engines.triggersFree(sys), computer = sys.id == "zx" || sys.id == "amiga", swapped = Store.settings.value.swapFace.toSet())
        input.onAction = { a -> runOnUiThread { action(a) } }
        input.onPlayers = { n -> if (n > 1) runOnUiThread { flash("Player $n joined") } }
        input.onFull = { runOnUiThread { flash("All four players are taken. Disconnect a controller to free a player.") } }
        (getSystemService(INPUT_SERVICE) as android.hardware.input.InputManager).registerInputDeviceListener(devices, null)
        // Network games: the folder's sign-in comes with the game, sealed.
        intent.getStringExtra(EXTRA_NET_ROOT)?.let { root ->
            val user = intent.getStringExtra(EXTRA_NET_USER) ?: ""; val secret = intent.getStringExtra(EXTRA_NET_SECRET) ?: ""
            Smb.credentials = { loc -> if (loc.startsWith(root.trimEnd('/'))) user to Secret.open(secret) else null }
        }
        linkUrl = intent.getStringExtra(EXTRA_LINK)
        if (Store.settings.value.phoneLink) {
            pad = PhonePads(input, ::phoneButtons, { runOnUiThread { action(Input.Action.MENU) } }, { a -> runOnUiThread { action(a) } }).also { it.start() }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply { hide(WindowInsetsCompat.Type.systemBars()); systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
        setContent { GameOverlay(this) }
        lifecycleScope.launch { prepare() }
    }

    /** Finds the game file (unpacking or copying if needed) and the engine's data, then starts the picture. */
    private suspend fun prepare() {
        loadingText = "Starting ${game.title}"
        val path = withContext(Dispatchers.IO) {
            runCatching {
                if (sys.id == "psp" && !File(uk.jj.torusretrotv.library.BiosFiles.systemDir(), "PPSSPP/.version").exists())
                    withContext(Dispatchers.Main) { loadingText = "Getting the PSP engine ready (first time only)" }
                Engines.prepare(this@GameActivity, sys)
                content.progress = { p, name -> runOnUiThread { loadingProgress = p; if (name.isNotBlank()) loadingText = "Copying $name" } }
                content.path(game)
            }
        }
        val p = path.getOrElse { fail(it.message ?: "The game couldn't be opened."); return }
        loadingText = "Starting ${game.title}"
        val v = GLSurfaceView(this).apply {
            val gles3 = (getSystemService(ACTIVITY_SERVICE) as ActivityManager).deviceConfigurationInfo.reqGlEsVersion >= 0x30000
            setEGLContextClientVersion(if (gles3) 3 else 2)
            setEGLConfigChooser(8, 8, 8, 8, 0, 0)
            preserveEGLContextOnPause = true
            setRenderer(Renderer(p))
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            isFocusable = false
        }
        view = v
        gameView.value = v
    }

    private fun fail(msg: String) { runOnUiThread { error = msg; phase = Phase.FAILED } }

    private inner class Renderer(private val path: String) : GLSurfaceView.Renderer {
        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            if (surfaceSeen && running) {
                // The TV threw the picture away while we were in the background.
                if (Engines.usesGpu(sys)) { runOnUiThread { restartFromResume() }; return }
                Native.glInit(); return
            }
            surfaceSeen = true
            Native.glInit()
            val opts = Engines.options(sys)
            if (!Native.open(Engines.library(this@GameActivity, sys), uk.jj.torusretrotv.library.BiosFiles.systemDir().absolutePath, Saves.dir(game).absolutePath,
                    opts.keys.toTypedArray(), opts.values.toTypedArray())) { fail("The ${sys.name} engine couldn't start on this TV."); return }
            val err = Native.load(path)
            if (err != null) { fail(err); return }
            configure()
            // In-game saves first, then the resume point or the slot asked for.
            runCatching { Saves.sram(game).takeIf { it.exists() }?.readBytes()?.let { Native.setSram(it); lastSramBytes = it } }
            val state = when {
                slot > 0 -> Saves.slot(game, slot)
                !fresh && Store.settings.value.resume != ResumeMode.OFF -> Saves.resume(game)
                else -> null
            }
            var resumed = false
            if (state != null && state.exists()) resumed = runCatching { Native.loadState(state.readBytes()) }.getOrDefault(false)
            running = true
            started = System.currentTimeMillis()
            lastSram = started
            val n = Native.discCount()
            runOnUiThread {
                phase = Phase.PLAYING; discs = n; disc = Native.discIndex()
                if (resumed) flash(if (slot > 0) "Loaded slot $slot" else "Carrying on where you left off")
                lifecycleScope.launch { delay(5000); hint = false }
            }
        }
        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) = Native.resize(w, h)
        override fun onDrawFrame(gl: GL10?) {
            Native.frame()
            if (running && System.currentTimeMillis() - lastSram > 30_000) { lastSram = System.currentTimeMillis(); saveSram() }
        }
    }

    fun configure() {
        val s = Store.settings.value
        Native.configure(Engines.lookCode(look), s.rewind && Engines.canRewind(sys), s.lowLatency && Engines.canRunAhead(sys), 0f)
    }

    /**
     * Writes in-game saves when they've changed (GL thread). The bytes only count as saved once the file is in
     * place, so a failed write is tried again next time (every 30 seconds, on pause and on quit).
     */
    private fun saveSram(): Boolean {
        val b = Native.getSram() ?: return true
        if (lastSramBytes?.contentEquals(b) == true) return true
        val ok = runCatching {
            val f = Saves.sram(game); val t = File(f.path + ".tmp")
            t.writeBytes(b)
            if (!t.renameTo(f)) { t.delete(); error("rename failed") }
        }.isSuccess
        if (ok) { lastSramBytes = b; sramFailing = false }
        else if (!sramFailing) { sramFailing = true; runOnUiThread { flash("The in-game save couldn't be written. Check the TV's free space. It will keep trying.") } }
        return ok
    }

    /** Runs [block] on the GL thread and waits for it. */
    private fun onGl(timeoutMs: Long = 4000, block: () -> Unit): Boolean {
        val v = view ?: return false
        val latch = CountDownLatch(1)
        v.queueEvent { try { block() } finally { latch.countDown() } }
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    private fun shot(): Bitmap? {
        val px = Native.screenshot() ?: return null
        val w = px[px.size - 2]; val h = px[px.size - 1]
        if (w <= 0 || h <= 0) return null
        return Bitmap.createBitmap(px, 0, w, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Takes the game's state and picture on the GL thread, then writes them (in the background when [background]). */
    /**
     * Returns true only once the state file is really in place. On any failure the earlier file is kept and its
     * picture is left alone. (A background write reports true when the state was captured.)
     */
    private fun writeState(state: File, png: File, background: Boolean = false): Boolean {
        var data: ByteArray? = null; var pic: Bitmap? = null
        val done = onGl { data = Native.saveState(); pic = shot(); saveSram() }
        val d = data
        if (!done || d == null || d.isEmpty()) return false
        val write = {
            synchronized(writeLock) {
                val ok = runCatching {
                    val t = File(state.path + ".tmp")
                    t.writeBytes(d)
                    if (!t.renameTo(state)) { t.delete(); error("rename failed") }
                }.isSuccess
                if (ok) pic?.let { b -> runCatching { val pt = File(png.path + ".tmp"); pt.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }; if (!pt.renameTo(png)) pt.delete() } }
                ok
            }
        }
        if (background) { Thread({ write() }, "save").start(); return true }
        return write()
    }
    private val writeLock = Any()

    fun saveResume(background: Boolean = false) {
        if (running && Store.settings.value.resume != ResumeMode.OFF) writeState(Saves.resume(game), File(Saves.dir(game), "resume.png"), background)
    }

    fun saveSlot(n: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = writeState(Saves.slot(game, n), Saves.slotShot(game, n))
            withContext(Dispatchers.Main) {
                if (ok) { slotsVersion++; flash("Saved to slot $n") }
                else flash("Slot $n couldn't be saved. Check the TV's free space. The earlier save in this slot is kept.")
            }
        }
    }

    fun loadSlot(n: Int) {
        val f = Saves.slot(game, n)
        if (!f.exists()) { flash("Slot $n is empty"); return }
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = f.readBytes()
            var ok = false
            onGl { ok = Native.loadState(bytes) }
            withContext(Dispatchers.Main) { flash(if (ok) "Loaded slot $n" else "That save didn't load"); if (ok) closeMenu() }
        }
    }

    fun chooseLook(l: Look) {
        look = l
        Store.settings.update { it.copy(looks = it.looks + (sys.id to l.name)) }
        view?.queueEvent { configure() }
    }

    fun changeDisc(i: Int) {
        view?.queueEvent {
            val ok = Native.setDisc(i)
            runOnUiThread { if (ok) { disc = i; flash("Disc ${i + 1} is in") } }
        }
    }

    fun restart() { view?.queueEvent { Native.reset() }; closeMenu(); flash("Restarted") }

    fun openMenu() {
        if (phase != Phase.PLAYING || menuOpen) return
        input.releaseAll()
        fastForward = false; rewinding = false
        view?.queueEvent {
            Native.setFastForward(1); Native.setRewinding(false); Native.setPaused(true)
            val b = shot(); runOnUiThread { menuShot = b }
        }
        menuOpen = true
        hint = false
    }

    fun closeMenu() { menuOpen = false; view?.queueEvent { Native.setPaused(false) } }

    fun quit() {
        if (quitting) return
        quitting = true
        lifecycleScope.launch(Dispatchers.IO) {
            saveResume()
            pad?.stop()
            onGl { saveSram(); Native.close(); running = false }
            withContext(Dispatchers.Main) {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_ID, game.id).putExtra(EXTRA_SECONDS, played() / 1000))
                finish()
            }
        }
    }

    private fun played(): Long = playedMs + if (started > 0) System.currentTimeMillis() - started else 0

    private fun restartFromResume() {
        val i = Intent(intent).putExtra(EXTRA_SLOT, 0).putExtra(EXTRA_FRESH, false).addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
        startActivity(i); finish(); Process.killProcess(Process.myPid())
    }

    fun flash(msg: String) { toast = msg; lifecycleScope.launch { delay(2200); if (toast == msg) toast = null } }

    private fun action(a: Input.Action) {
        when (a) {
            Input.Action.MENU -> if (menuOpen) closeMenu() else openMenu()
            Input.Action.FF_ON -> { fastForward = true; view?.queueEvent { Native.setFastForward(3) } }
            Input.Action.FF_OFF -> { fastForward = false; view?.queueEvent { Native.setFastForward(1) } }
            Input.Action.FF_TOGGLE -> { fastForward = !fastForward; val on = fastForward; view?.queueEvent { Native.setFastForward(if (on) 3 else 1) } }
            Input.Action.REWIND_ON -> {
                if (!Engines.canRewind(sys)) flash("Rewind isn't available for ${sys.name}")
                else if (!Store.settings.value.rewind) flash("Rewind is off in Settings")
                else { rewinding = true; view?.queueEvent { Native.setRewinding(true) } }
            }
            Input.Action.REWIND_OFF -> { rewinding = false; view?.queueEvent { Native.setRewinding(false) } }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (phase == Phase.FAILED) { if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) finish(); return super.dispatchKeyEvent(event) }
        if (menuOpen || phase != Phase.PLAYING) {
            if (event.keyCode in setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_MODE) && menuOpen) {
                if (event.action == KeyEvent.ACTION_UP && menuBack?.invoke() != true) closeMenu()
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_A) {
                // Pads: A confirms in the menu, like OK on the remote.
                return super.dispatchKeyEvent(KeyEvent(event.downTime, event.eventTime, event.action, KeyEvent.KEYCODE_DPAD_CENTER, event.repeatCount))
            }
            return super.dispatchKeyEvent(event)
        }
        return input.key(event) || super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (!menuOpen && phase == Phase.PLAYING && input.motion(ev)) return true
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onPause() {
        super.onPause()
        if (running && !quitting) {
            playedMs = played(); started = 0
            // Big saves (PSP) can take a moment to write: do it off the main thread.
            saveResume(background = true)
            // With automatic resume off, still write the in-game save when leaving.
            if (Store.settings.value.resume == ResumeMode.OFF) onGl { saveSram() }
            onGl { Native.setPaused(true) }
        }
        view?.onPause()
    }

    override fun onResume() {
        super.onResume()
        view?.onResume()
        if (running && !quitting) { started = System.currentTimeMillis(); if (!menuOpen) view?.queueEvent { Native.setPaused(false) } }
    }

    override fun onDestroy() {
        runCatching { (getSystemService(INPUT_SERVICE) as android.hardware.input.InputManager).unregisterInputDeviceListener(devices) }
        pad?.stop()
        content.close()
        super.onDestroy()
        // A fresh process for the next game: engines don't all clean up after themselves.
        if (isFinishing) Process.killProcess(Process.myPid())
    }

    companion object {
        private val GAME_JSON = Json { ignoreUnknownKeys = true }
        const val EXTRA_GAME = "game"
        const val EXTRA_SLOT = "slot"
        const val EXTRA_FRESH = "fresh"
        const val EXTRA_ID = "id"
        const val EXTRA_SECONDS = "seconds"
        const val EXTRA_NET_ROOT = "netRoot"
        const val EXTRA_NET_USER = "netUser"
        const val EXTRA_NET_SECRET = "netSecret"
        const val EXTRA_LINK = "link"
        val gameView = mutableStateOf<GLSurfaceView?>(null)

        fun intent(c: android.content.Context, g: Game, slot: Int, fresh: Boolean): Intent {
            val i = Intent(c, GameActivity::class.java).putExtra(EXTRA_GAME, Json.encodeToString(Game.serializer(), g)).putExtra(EXTRA_SLOT, slot).putExtra(EXTRA_FRESH, fresh)
            runCatching { uk.jj.torusretrotv.library.Library.data.value.sources.firstOrNull { it.id == g.source && it.kind == uk.jj.torusretrotv.library.SourceKind.NETWORK } }.getOrNull()?.let { s ->
                i.putExtra(EXTRA_NET_ROOT, s.location).putExtra(EXTRA_NET_USER, s.user).putExtra(EXTRA_NET_SECRET, s.secret)
            }
            runCatching { uk.jj.torusretrotv.link.Link.url.value }.getOrNull()?.let { i.putExtra(EXTRA_LINK, it) }
            return i
        }

        @Suppress("unused") val systems = Systems.all
    }
}
