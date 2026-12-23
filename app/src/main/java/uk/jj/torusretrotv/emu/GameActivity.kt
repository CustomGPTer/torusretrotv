package uk.jj.torusretrotv.emu

import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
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
import kotlinx.coroutines.isActive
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
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
    /** Use the automatic resume point (the library decided: Automatic, or Resume chosen). */
    private var useResume = false
    /** Carry on from the moment kept when the TV threw the picture away. */
    private var recovering = false
    private var view: GLSurfaceView? = null
    private val content by lazy { Content(this) }
    private lateinit var input: Input
    @Volatile private var running = false
    @Volatile private var surfaceSeen = false
    private var lastSram = 0L
    @Volatile private var lastSramBytes: ByteArray? = null
    @Volatile private var lastRtcBytes: ByteArray? = null
    private var sramFailing = false
    /** Set when an existing in-game save couldn't be read: nothing is written over it this session. */
    @Volatile private var sramBlocked = false
    /** Set when the resume point couldn't be read: it's not written over this session. */
    @Volatile private var resumeBlocked = false
    private val devices = object : android.hardware.input.InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) {}
        override fun onInputDeviceChanged(id: Int) {}
        override fun onInputDeviceRemoved(id: Int) { input.forget(id) }
    }
    private var quitting = false
    /** The multi-player adapter is plugged in for this game (decided once, when it starts). */
    var multitap by mutableStateOf(false)
    /** A saved moment is waiting for the engine to finish starting: until it's in, the game's own state isn't worth keeping. */
    @Volatile private var waitingLoad = false
    /** Started again by Android or after a lost picture, to carry on from when it was last on screen. */
    private var putBack = false
    /** The game went into the background, so it comes back paused, with the menu up. */
    private var wentAway = false
    /** The drawing thread was busy when the game went into the background, so it's paused as soon as it's free. */
    private var pauseOwed = false
    @Volatile private var loading = false

    /** Playing time: the clock runs only while the game is actually being played (not paused, not in the background). */
    private var playedMs = 0L
    private var playingSince = 0L
    private fun clockOn() { if (playingSince == 0L && running) playingSince = SystemClock.elapsedRealtime() }
    private fun clockOff() { if (playingSince > 0) { playedMs += SystemClock.elapsedRealtime() - playingSince; playingSince = 0 } }
    private fun played(): Long = playedMs + if (playingSince > 0) SystemClock.elapsedRealtime() - playingSince else 0
    /** The whole seconds already written to the play log. */
    private var logged = 0L
    private fun logPlay() {
        if (!running && logged == 0L && played() == 0L) return
        val s = played() / 1000 - logged; logged += s
        PlayLog.add(this, PlayLog.Play(Store.profile.id, game.id, s, System.currentTimeMillis()))
    }

    /** The TV may show its screensaver or go to sleep over a paused or failed game, never over one being played. */
    private fun awake(on: Boolean) { if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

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
    /** Set while leaving when something couldn't be saved: the overlay asks what to do. */
    var leaveProblem by mutableStateOf<String?>(null)
    /** "Saving…" while leaving. */
    var leaving by mutableStateOf(false)
    /** The phone page's address (for the code in the pause menu), when the phone link is on. */
    var linkUrl: String? = null; private set
    private var pad: PhonePads? = null
    /** Set by the pause menu: goes back one page, or returns false when already on the main page. */
    var menuBack: (() -> Boolean)? = null
    private val phoneMasks = IntArray(5)

    /** What will be kept when leaving, in words (the pause menu says it under Back to the library). */
    val leaveNote: String get() = when {
        Store.settings.value.resume == ResumeMode.OFF -> "In-game saves are kept. Automatic resume is off, so this moment isn't."
        resumeBlocked -> "In-game saves are kept. The earlier resume point couldn't be read, so it's left as it was."
        else -> "Your place is saved, so you can carry on from here"
    }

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
        menuKey(code)
    }

    /** A phone's own OK and Back buttons in the menu (the same on every system's layout). */
    private fun phoneMenuKey(ok: Boolean) { if (menuOpen) menuKey(if (ok) KeyEvent.KEYCODE_DPAD_CENTER else KeyEvent.KEYCODE_BACK) }

    private fun menuKey(code: Int) = runOnUiThread {
        val t = SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); dispatchKeyEvent(KeyEvent(t, t + 20, KeyEvent.ACTION_UP, code, 0))
    }

    enum class Phase { LOADING, PLAYING, FAILED }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val g = runCatching { GAME_JSON.decodeFromString(Game.serializer(), intent.getStringExtra(EXTRA_GAME)!!) }.getOrNull()
        val s = g?.gameSystem
        if (g == null || s == null) { finish(); return }
        game = g; sys = s
        slot = intent.getIntExtra(EXTRA_SLOT, 0)
        useResume = intent.getBooleanExtra(EXTRA_RESUME, false)
        recovering = intent.getBooleanExtra(EXTRA_RECOVER, false)
        // Android closed the game in the background and is putting it back: carry on from when it was last on screen,
        // not from wherever it was first started.
        if (savedInstanceState != null) {
            slot = 0
            recovering = Saves.recover(game).exists()
            useResume = !recovering && Saves.freshResume(game)
        }
        putBack = savedInstanceState != null || recovering
        look = Engines.look(sys)
        input = Input(Engines.triggersFree(sys), computer = sys.id == "zx" || sys.id == "amiga", swapped = Store.settings.value.swapFace.toSet())
        input.onAction = { a -> runOnUiThread { action(a) } }
        input.onPlayers = { n -> runOnUiThread { flash("Player $n joined") } }
        input.limit = Players.limit(sys, game, Players.adapter(game, null))
        input.onFull = { runOnUiThread { flash(when {
            input.limit >= 4 -> "All four players are taken. Disconnect a controller to free a player."
            Players.offered(game) -> "Both players are taken. For players 3 and 4, switch on the multitap: pause menu, Controls."
            else -> "Both players are taken. Disconnect a controller to free a player."
        }) } }
        (getSystemService(INPUT_SERVICE) as android.hardware.input.InputManager).registerInputDeviceListener(devices, null)
        // Network games: the folder's sign-in comes with the game. Only that folder's own login is used.
        intent.getStringExtra(EXTRA_NET_ROOT)?.let { root ->
            val user = intent.getStringExtra(EXTRA_NET_USER) ?: ""; val secret = intent.getStringExtra(EXTRA_NET_SECRET) ?: ""
            val r = uk.jj.torusretrotv.library.Smb.parse(root)
            Smb.credentials = { loc -> val a = Smb.parse(loc); if (r != null && a != null && Smb.within(a, r)) user to Secret.open(secret) else null }
        }
        linkUrl = intent.getStringExtra(EXTRA_LINK)
        startPads()
        awake(true)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply { hide(WindowInsetsCompat.Type.systemBars()); systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
        setContent { GameOverlay(this) }
        lifecycleScope.launch { prepare() }
        // Engine notices (missing firmware, a failed operation) shown on screen.
        lifecycleScope.launch { while (isActive) { delay(700); if (phase == Phase.PLAYING) runCatching { Native.messageOrNull() }.getOrNull()?.let { flash(it) } } }
    }

    private fun startPads() {
        if (pad != null || !Store.settings.value.phoneLink) return
        pad = PhonePads(input, ::phoneButtons, ::phoneMenuKey, { runOnUiThread { action(Input.Action.MENU) } }, { a -> runOnUiThread { action(a) } }, sys.id).also { it.start(); it.menu(menuOpen) }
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
        // The copy is done: the engine starting next has no progress to show.
        loadingProgress = -1f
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

    private fun fail(msg: String) { runOnUiThread { error = msg; phase = Phase.FAILED; awake(false) } }

    private inner class Renderer(private val path: String) : GLSurfaceView.Renderer {
        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            if (surfaceSeen && running) {
                // The TV threw the picture away while we were in the background.
                if (Engines.usesGpu(sys)) { runOnUiThread { restartFromCheckpoint() }; return }
                Native.glInit(); return
            }
            surfaceSeen = true
            loading = true
            try { start() } finally { loading = false; runOnUiThread { payPause() } }
        }

        private fun start() {
            Native.glInit()
            val tap = Players.adapter(game, path)
            runOnUiThread { multitap = tap; input.limit = Players.limit(sys, game, tap) }
            val opts = Engines.options(sys, tap)
            if (!Native.open(Engines.library(this@GameActivity, sys), uk.jj.torusretrotv.library.BiosFiles.systemDir().absolutePath, Saves.dir(game).apply { mkdirs() }.absolutePath,
                    opts.keys.toTypedArray(), opts.values.toTypedArray())) { fail("The ${sys.name} engine couldn't start on this TV."); return }
            Players.devices(sys, game, tap, path).forEachIndexed { p, name -> Native.setDeviceHint(p, name) }
            Native.setDisplayRate(displayRate())
            val err = Native.load(path)
            if (err != null) { fail(err); return }
            configure()
            loadSaves()
            running = true
            lastSram = System.currentTimeMillis()
            val n = Native.discCount()
            runOnUiThread {
                phase = Phase.PLAYING; discs = n; disc = Native.discIndex()
                // Home was pressed while it was loading: it waits, silent and paused, until it's back in front.
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) clockOn()
                else view?.queueEvent { Native.setPaused(true); Native.background(true) }
                // Put back after being closed in the background: paused, as it would have been.
                if (putBack && !waitingLoad) openMenu()
                lifecycleScope.launch { delay(5000); hint = false }
            }
        }
        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) = Native.resize(w, h)
        override fun onDrawFrame(gl: GL10?) {
            Native.frame()
            if (running && System.currentTimeMillis() - lastSram > 30_000) { lastSram = System.currentTimeMillis(); keepSram() }
        }
    }

    @Suppress("DEPRECATION")
    private fun displayRate(): Float = runCatching { (if (android.os.Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay)?.refreshRate }.getOrNull() ?: 60f

    /**
     * In-game saves first, then the moment asked for (a slot, the resume point, or the recovery checkpoint).
     * Nothing that can't be read is written over: it's kept beside the game and the player is told. (GL thread.)
     */
    private fun loadSaves() {
        // In-game save memory.
        val sramFile = Saves.sram(game)
        if (sramFile.exists()) {
            val bytes = runCatching { sramFile.readBytes() }.getOrNull()
            if (bytes == null) { sramBlocked = true; runOnUiThread { flash("The in-game save couldn't be read right now, so it won't be written over. Try the game again later.") } }
            else when (Native.setSram(bytes)) {
                1 -> lastSramBytes = Native.getSram()
                -1 -> { Saves.quarantine(sramFile); runOnUiThread { flash("The in-game save is an empty file, so it was kept to one side and the game started without it.") } }
                else -> {}
            }
        }
        // A cartridge's clock (Game Boy games with one).
        Saves.rtc(game).takeIf { it.exists() }?.let { f -> runCatching { f.readBytes() }.getOrNull()?.let { if (Native.setMemory(Native.MEMORY_RTC, it) == 1) lastRtcBytes = it } }

        // The moment to carry on from.
        val (file, kind) = when {
            recovering && Saves.recover(game).exists() -> Saves.recover(game) to "recover"
            slot > 0 -> Saves.slot(game, slot) to "slot"
            useResume -> Saves.resume(game) to "resume"
            else -> null to ""
        }
        if (file == null || !file.exists()) {
            if (recovering) runOnUiThread { flash("The moment before the picture was lost couldn't be kept, so the game started again.") }
            return
        }
        load(Load(kind, file, slot))
    }

    /** A saved moment being put in: what kind, and whether it's the [earlier] copy of the resume point or one picked [inGame]. */
    private class Load(val kind: String, val file: File, val slot: Int = 0, val earlier: Boolean = false, val inGame: Boolean = false)

    /** Reads a saved moment and gives it to the engine. (GL thread.) */
    private fun load(l: Load) {
        val bytes = runCatching { l.file.readBytes() }.getOrNull()
        if (bytes == null) {
            if (l.kind == "resume") resumeBlocked = true
            runOnUiThread { flash("That save couldn't be read right now. It's left as it was and the game started from the beginning.") }
            return
        }
        settle(l, Native.loadState(bytes))
    }

    /** What the engine said about a saved moment. (GL thread.) */
    private fun settle(l: Load, result: Int) {
        when (result) {
            1 -> loaded(l)
            2 -> { waitingLoad = true; watchLoad(l) }
            -2 -> outOfTime(l)
            else -> refused(l)
        }
    }

    private fun loaded(l: Load) {
        if (l.kind == "recover") Saves.recover(game).delete()
        if (l.kind == "resume") Saves.clearStale(game)
        // The earlier copy is the resume point now that the newer one was no good.
        if (l.earlier) runCatching { l.file.readBytes() }.getOrNull()?.let { b -> writer.submit { if (!Saves.resume(game).exists()) Saves.writeSafely(Saves.resume(game), b) } }
        val d = Native.discIndex()
        runOnUiThread {
            disc = d
            flash(when { l.kind == "slot" -> "Loaded slot ${l.slot}"; l.kind == "recover" -> "Carrying on where you were"; l.earlier -> "Your last place didn't load, so you're carrying on from a slightly earlier one"; else -> "Carrying on where you left off" })
        }
    }

    /** The engine wouldn't take it. The file is kept (a resume point is moved aside, so it isn't written over), and the earlier copy of a resume point is tried. */
    private fun refused(l: Load) {
        if (l.kind == "resume") {
            Saves.quarantine(l.file)
            val prev = File(Saves.resume(game).path + ".prev")
            if (!l.earlier && prev.exists()) { load(Load("resume", prev, earlier = true)); return }
        }
        runOnUiThread { flash(when {
            l.inGame -> "That save didn't load. Your game carries on as it was."
            l.kind == "slot" -> "Slot ${l.slot} didn't load in this version of the engine, so the game started from the beginning. The save is kept."
            else -> "The saved place didn't load, so the game started from the beginning. It's kept beside the game, not deleted."
        }) }
    }

    /** The engine was still starting after a minute, so nothing is known to be wrong with the save: it's left exactly as it is. */
    private fun outOfTime(l: Load) {
        if (l.kind == "resume") resumeBlocked = true
        runOnUiThread { flash(if (l.kind == "slot") "The game took too long to start, so slot ${l.slot} wasn't loaded. The save is fine: try it again from the menu."
            else "The game took too long to start, so your saved place wasn't loaded. It's kept: leave the game and choose Resume to try again.") }
    }

    /** Engines that finish starting over a few seconds (PSP) take the saved moment late: say what happened once it's known. */
    private fun watchLoad(l: Load) = lifecycleScope.launch {
        flash("Loading your save…")
        while (isActive) {
            delay(100)
            val r = Native.lastLoad()
            if (r == 2) continue
            waitingLoad = false
            if (r != 0) view?.queueEvent { settle(l, r) }
            return@launch
        }
    }

    fun configure() {
        val s = Store.settings.value
        Native.configure(Engines.lookCode(look), s.rewind && Engines.canRewind(sys), s.lowLatency && Engines.canRunAhead(sys), 0f)
    }

    /** The in-game save memory and the cartridge's clock as they are now. */
    private class Memory(val sram: ByteArray?, val rtc: ByteArray?)
    private fun memory() = Memory(Native.getSram(), Native.getMemory(Native.MEMORY_RTC))

    /** Takes a copy of the in-game save (GL thread) and has it written if it's changed, without holding the game up. */
    private fun keepSram(): Future<Boolean>? { if (sramBlocked) return null; val m = memory(); return runCatching { writer.submit<Boolean> { writeSram(m) } }.getOrNull() }

    /**
     * Writes in-game saves when they've changed (on the saves thread). The bytes only count as saved once the file is
     * in place, so a failed write is tried again next time (every 30 seconds, on pause and on quit).
     */
    private fun writeSram(m: Memory): Boolean {
        m.rtc?.let { r -> if (lastRtcBytes?.contentEquals(r) != true && Saves.writeSafely(Saves.rtc(game), r)) lastRtcBytes = r }
        val b = m.sram ?: return true
        if (lastSramBytes?.contentEquals(b) == true) return true
        val ok = Saves.writeSafely(Saves.sram(game), b)
        if (ok) { lastSramBytes = b; sramFailing = false }
        else if (!sramFailing) { sramFailing = true; runOnUiThread { flash("The in-game save couldn't be written. Check the TV's free space. It will keep trying.") } }
        return ok
    }

    /**
     * Runs [block] on the GL thread and waits for it. If it hasn't started by the time limit it's cancelled and
     * never runs; if it has started, it's waited for, so a load can't land after the player has been told it failed.
     * With [strict], the time limit is the time limit: the block still runs to its end, but isn't waited for.
     */
    private fun onGl(timeoutMs: Long = 4000, strict: Boolean = false, block: () -> Unit): Boolean {
        val v = view ?: return false
        val state = AtomicInteger(0) // 0 waiting, 1 running, 2 done, 3 cancelled
        val latch = CountDownLatch(1)
        v.queueEvent {
            if (state.compareAndSet(0, 1)) { try { block() } finally { state.set(2); latch.countDown() } } else latch.countDown()
        }
        if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) return state.get() == 2
        if (strict) return false
        if (state.compareAndSet(0, 3)) return false
        latch.await(15, TimeUnit.SECONDS)
        return state.get() == 2
    }

    private fun shot(): Bitmap? {
        val px = Native.screenshot() ?: return null
        val w = px[px.size - 2]; val h = px[px.size - 1]
        if (w <= 0 || h <= 0) return null
        return Bitmap.createBitmap(px, 0, w, w, h, Bitmap.Config.ARGB_8888)
    }

    /** One writer for every save, so they land in the order they were asked for. */
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "saves") }
    private val savingSlots = java.util.Collections.synchronizedSet(HashSet<Int>())

    /** A captured moment: the engine's state and its picture. */
    private class Moment(val state: ByteArray, val pic: Bitmap?)

    private fun capture(withPicture: Boolean = true, timeoutMs: Long = 4000): Moment? {
        var data: ByteArray? = null; var pic: Bitmap? = null
        val done = onGl(timeoutMs) { data = Native.saveState(); if (withPicture) pic = shot(); keepSram() }
        val d = data
        return if (done && d != null && d.isNotEmpty()) Moment(d, pic) else null
    }

    /**
     * Writes a moment: the state safely (the earlier one kept until the new one is complete), then its picture, which
     * is tied to it: if the new picture can't be made the old one is removed rather than left beside the new state.
     */
    private fun writeMoment(m: Moment, state: File, png: File?): Boolean {
        if (!Saves.writeSafely(state, m.state)) return false
        if (png != null) {
            val b = m.pic
            val ok = b != null && runCatching {
                val pt = File(png.path + ".tmp"); pt.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
                if (!pt.renameTo(png)) { pt.delete(); error("rename") }
            }.isSuccess
            if (!ok) png.delete()
        }
        return true
    }

    private fun resumeWanted() = running && Store.settings.value.resume != ResumeMode.OFF && !resumeBlocked && !waitingLoad

    fun saveSlot(n: Int) {
        if (!savingSlots.add(n)) { flash("Still saving slot $n…"); return }
        lifecycleScope.launch(Dispatchers.IO) {
            val m = capture()
            val f: Future<Boolean>? = m?.let { writer.submit<Boolean> { writeMoment(it, Saves.slot(game, n), Saves.slotShot(game, n)) } }
            val ok = runCatching { f?.get() ?: false }.getOrDefault(false)
            savingSlots.remove(n)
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
            val bytes = runCatching { f.takeIf { it.length() in 1..(512L shl 20) }?.readBytes() }.getOrNull()
            if (bytes == null) { withContext(Dispatchers.Main) { flash("Slot $n couldn't be read. Your game carries on as it was.") }; return@launch }
            var r = -1; var d = disc
            val ran = onGl { r = Native.loadState(bytes); if (r == 1) d = Native.discIndex() }
            withContext(Dispatchers.Main) {
                when {
                    !ran -> flash("The game didn't answer in time, so the save wasn't loaded. Your game carries on as it was.")
                    r == 1 -> { disc = d; flash("Loaded slot $n"); closeMenu() }
                    // Still starting (PSP): the menu closes so it can finish, then the save goes in.
                    r == 2 -> { closeMenu(); waitingLoad = true; watchLoad(Load("slot", f, n, inGame = true)) }
                    else -> flash("That save didn't load. Your game carries on as it was.")
                }
            }
        }
    }

    fun chooseLook(l: Look) {
        look = l
        Store.settings.update { it.copy(looks = it.looks + (sys.id to l.name)) }
        // Written now: the game's process can end straight after.
        lifecycleScope.launch(Dispatchers.IO) { Store.settings.flush() }
        view?.queueEvent { configure() }
    }

    /** Plugs the multi-player adapter in or out for this game. The engine only looks at the start, so it takes effect next time. */
    fun chooseMultitap(on: Boolean) {
        multitap = on
        Store.settings.update { it.copy(multitap = it.multitap + (game.id to on)) }
        lifecycleScope.launch(Dispatchers.IO) { Store.settings.flush() }
        flash("Multitap ${if (on) "on" else "off"} from the next time you start this game")
    }

    fun changeDisc(i: Int, done: (Boolean) -> Unit) {
        view?.queueEvent {
            val ok = Native.setDisc(i)
            val now = Native.discIndex()
            runOnUiThread {
                disc = now
                if (ok) flash("Disc ${i + 1} is in") else flash("Disc ${i + 1} couldn't be put in. Disc ${now + 1} is still in. Try again, or save and restart the game.")
                done(ok)
            }
        } ?: done(false)
    }

    fun restart() {
        view?.queueEvent { Native.reset(); val d = Native.discIndex(); runOnUiThread { disc = d } }
        closeMenu(); flash("Restarted")
    }

    fun openMenu() {
        if (phase != Phase.PLAYING || menuOpen) return
        input.releaseAll()
        input.suspended = true
        fastForward = false; rewinding = false
        clockOff()
        awake(false)
        view?.queueEvent {
            Native.setFastForward(1); Native.setRewinding(false); Native.setPaused(true)
            val b = shot(); runOnUiThread { menuShot = b }
        }
        menuOpen = true
        hint = false
        pad?.menu(true)
    }

    fun closeMenu() {
        menuOpen = false
        // Anything still held on a phone from the menu has to be pressed again to reach the game.
        input.releaseAll()
        input.suspended = false
        view?.queueEvent { Native.setPaused(false) }
        clockOn()
        awake(true)
        pad?.menu(false)
    }

    /**
     * Leaving: the place and in-game saves are written and checked first. If something couldn't be saved, the
     * player chooses: try again, go back to the game, or leave anyway.
     */
    fun quit(force: Boolean = false) {
        if (quitting) return
        quitting = true; leaving = true; leaveProblem = null
        clockOff()
        lifecycleScope.launch(Dispatchers.IO) {
            var problem: String? = null
            if (!force && running) {
                // Every save asked for so far lands first, in order.
                runCatching { writer.submit {}.get(20, TimeUnit.SECONDS) }
                if (resumeWanted()) {
                    val m = capture()
                    val ok = m != null && runCatching { writer.submit<Boolean> { writeMoment(m, Saves.resume(game), File(Saves.dir(game), "resume.png")) }.get(30, TimeUnit.SECONDS) }.getOrDefault(false)
                    if (ok) Saves.clearStale(game) else problem = "Your place couldn't be saved. Check the TV's free space."
                } else if (Store.settings.value.resume == ResumeMode.OFF) Saves.markResumeStale(game)
                // The in-game save is checked last: it must really be on the TV before leaving.
                if (problem == null && !sramBlocked) {
                    var kept: Future<Boolean>? = null
                    val sramOk = onGl { kept = keepSram() } && runCatching { kept?.get(20, TimeUnit.SECONDS) ?: false }.getOrDefault(false)
                    if (!sramOk) problem = "The in-game save couldn't be written. Check the TV's free space."
                }
            }
            if (problem != null) {
                withContext(Dispatchers.Main) { leaving = false; quitting = false; leaveProblem = problem }
                return@launch
            }
            runCatching { Store.settings.flush() }
            pad?.stop(wait = true)
            logPlay()
            // Everything's saved, so the moments kept in case the game was closed in the background have done their job.
            runCatching { writer.submit { Saves.tidy(game) }.get(10, TimeUnit.SECONDS) }
            onGl { Native.close(); running = false }
            withContext(Dispatchers.Main) {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_ID, game.id))
                finish()
            }
        }
    }

    /** From the leave-problem panel: go back to the game. */
    fun stayInGame() { leaveProblem = null; leaving = false; quitting = false; closeMenu() }

    /**
     * The TV threw away the picture of a hardware-drawn game (N64, PSP) while it was in the background. The game is
     * started again in a fresh process by the library, carrying on from the moment kept when it went into the background.
     */
    private fun restartFromCheckpoint() {
        logPlay()
        running = false
        setResult(RESULT_OK, Intent().putExtra(EXTRA_ID, game.id).putExtra(EXTRA_RESTART, true))
        finish()
    }

    fun flash(msg: String) { toast = msg; lifecycleScope.launch { delay(2600); if (toast == msg) toast = null } }

    private fun action(a: Input.Action) {
        when (a) {
            // Menu while the menu is up acts like Back: a sub-page goes back to the list, the list closes.
            Input.Action.MENU -> if (menuOpen) { if (menuBack?.invoke() != true) closeMenu() } else openMenu()
            Input.Action.FF_ON -> { if (menuOpen) return; fastForward = true; view?.queueEvent { Native.setFastForward(3) } }
            Input.Action.FF_OFF -> { fastForward = false; view?.queueEvent { Native.setFastForward(1) } }
            Input.Action.FF_TOGGLE -> { if (menuOpen) return; fastForward = !fastForward; val on = fastForward; view?.queueEvent { Native.setFastForward(if (on) 3 else 1) } }
            Input.Action.REWIND_ON -> {
                if (menuOpen) return
                if (!Engines.canRewind(sys)) flash("Rewind isn't available for ${sys.name}")
                else if (!Store.settings.value.rewind) flash("Rewind is off in Settings")
                else { rewinding = true; view?.queueEvent { Native.setRewinding(true) } }
            }
            Input.Action.REWIND_OFF -> { rewinding = false; view?.queueEvent { Native.setRewinding(false) } }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (phase == Phase.FAILED) { if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) finish(); return super.dispatchKeyEvent(event) }
        // Back while saving does nothing; on "Not everything is saved yet" it goes back to the game, never out of it.
        if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            if (leaving) return true
            if (leaveProblem != null) { if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) stayInGame(); return true }
        }
        if (menuOpen || phase != Phase.PLAYING || leaveProblem != null || leaving) {
            if (event.keyCode in setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_MODE) && menuOpen && leaveProblem == null) {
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // A system overlay or Home took focus: releases that happen elsewhere never reach us, so let go of everything now.
        if (!hasFocus && running && !menuOpen) { input.releaseAll(); fastForward = false; rewinding = false; view?.queueEvent { Native.setFastForward(1); Native.setRewinding(false) } }
    }

    override fun onPause() {
        super.onPause()
        var free = !loading
        if (running && !quitting) {
            clockOff()
            input.releaseAll()
            fastForward = false; rewinding = false
            val wantResume = resumeWanted()
            // The moment kept in case Android closes the game, or throws its picture away, while it's in the background:
            // always for hardware-drawn games, and for the rest when there's no resume point doing that job.
            val wantRecover = !waitingLoad && (Engines.usesGpu(sys) || !wantResume)
            // One capture on the game's thread, waited for briefly; the files are written in the background, in order.
            free = onGl(1500, strict = true) {
                Native.setFastForward(1); Native.setRewinding(false)
                val data = if (wantResume || wantRecover) Native.saveState() else null
                val pic = if (wantResume) shot() else null
                keepSram()
                Native.setPaused(true)
                if (data != null && data.isNotEmpty()) writer.submit {
                    if (wantResume && writeMoment(Moment(data, pic), Saves.resume(game), File(Saves.dir(game), "resume.png"))) Saves.clearStale(game)
                    if (wantRecover) Saves.writeSafely(Saves.recover(game), data)
                }
            }
            if (Store.settings.value.resume == ResumeMode.OFF) Saves.markResumeStale(game)
            logPlay()
            writer.submit { runCatching { Store.settings.flush() } }
        }
        // Pausing the picture waits for the drawing thread, so when that's busy it's left until it's free.
        if (free) { view?.queueEvent { Native.background(true) }; view?.onPause() }
        else { pauseOwed = true; view?.queueEvent { runOnUiThread { payPause() } } }
    }

    /** The drawing thread is free at last: pause the picture and sound if the game is still in the background. */
    private fun payPause() {
        if (!pauseOwed || lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        pauseOwed = false
        view?.queueEvent { Native.background(true) }; view?.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (pauseOwed) pauseOwed = false else view?.onResume()
        // The TV may have changed its picture mode meanwhile, and the sound starts again.
        if (surfaceSeen && phase != Phase.FAILED) { val hz = displayRate(); view?.queueEvent { Native.setDisplayRate(hz); Native.background(false) } }
        if (running && !quitting) {
            // Back from the TV's home screen or another app: paused, with the menu up, so nothing happens before you're ready.
            if (wentAway && !menuOpen && leaveProblem == null) openMenu()
            else if (!menuOpen) { view?.queueEvent { Native.setPaused(false) }; clockOn() }
        }
        wentAway = false
    }

    override fun onStart() {
        super.onStart()
        startPads()
        sendBroadcast(Intent(ACTION_GAME_SHOWN).setPackage(packageName))
    }

    override fun onStop() {
        super.onStop()
        wentAway = true
        // In the background: the phone controller stops listening and old commands can't reach the game.
        if (!isFinishing) { pad?.stop(); pad = null }
        sendBroadcast(Intent(ACTION_GAME_HIDDEN).setPackage(packageName).putExtra(EXTRA_AWAY, !isFinishing))
    }

    override fun onDestroy() {
        runCatching { (getSystemService(INPUT_SERVICE) as android.hardware.input.InputManager).unregisterInputDeviceListener(devices) }
        pad?.stop()
        runCatching { content.close() }
        // Let saves already asked for finish before the process goes.
        writer.shutdown(); runCatching { writer.awaitTermination(10, TimeUnit.SECONDS) }
        super.onDestroy()
        // A fresh process for the next game (or for this one, if Android puts it back): engines don't all clean up after themselves.
        if (!isChangingConfigurations) Process.killProcess(Process.myPid())
    }

    companion object {
        private val GAME_JSON = Json { ignoreUnknownKeys = true }
        const val EXTRA_GAME = "game"
        const val EXTRA_SLOT = "slot"
        const val EXTRA_RESUME = "resume"
        const val EXTRA_RECOVER = "recover"
        const val EXTRA_RESTART = "restart"
        const val EXTRA_ID = "id"
        /** With [ACTION_GAME_HIDDEN]: the player went somewhere else (Home, another app), rather than back to the library. */
        const val EXTRA_AWAY = "away"
        const val EXTRA_NET_ROOT = "netRoot"
        const val EXTRA_NET_USER = "netUser"
        const val EXTRA_NET_SECRET = "netSecret"
        const val EXTRA_LINK = "link"
        const val ACTION_GAME_SHOWN = "uk.jj.torusretrotv.GAME_SHOWN"
        const val ACTION_GAME_HIDDEN = "uk.jj.torusretrotv.GAME_HIDDEN"
        val gameView = mutableStateOf<GLSurfaceView?>(null)

        fun intent(c: android.content.Context, g: Game, slot: Int, resume: Boolean, recover: Boolean = false): Intent {
            val i = Intent(c, GameActivity::class.java).putExtra(EXTRA_GAME, Json.encodeToString(Game.serializer(), g)).putExtra(EXTRA_SLOT, slot)
                .putExtra(EXTRA_RESUME, resume).putExtra(EXTRA_RECOVER, recover)
            runCatching { uk.jj.torusretrotv.library.Library.data.value.sources.firstOrNull { it.id == g.source && it.kind == uk.jj.torusretrotv.library.SourceKind.NETWORK } }.getOrNull()?.let { s ->
                i.putExtra(EXTRA_NET_ROOT, s.location).putExtra(EXTRA_NET_USER, s.user).putExtra(EXTRA_NET_SECRET, uk.jj.torusretrotv.core.Secret.forGame(s.secret))
            }
            runCatching { uk.jj.torusretrotv.link.Link.url.value }.getOrNull()?.let { i.putExtra(EXTRA_LINK, it) }
            return i
        }

        @Suppress("unused") val systems = Systems.all
    }
}

/** Engine notices, polled from the UI; never throws (an older native library wouldn't have the call). */
fun Native.messageOrNull(): String? = runCatching { message() }.getOrNull()
