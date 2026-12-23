package uk.jj.torusretrotv.emu

/** The game host in libretrotv.so. Everything except the input setters is called on the GL thread. */
object Native {
    init { System.loadLibrary("retrotv") }
    @JvmStatic external fun version(): Int
    @JvmStatic external fun open(corePath: String, systemDir: String, saveDir: String, keys: Array<String>, values: Array<String>): Boolean
    @JvmStatic external fun glInit()
    @JvmStatic external fun resize(w: Int, h: Int)
    @JvmStatic external fun load(path: String): String?
    @JvmStatic external fun frame()
    @JvmStatic external fun setButtons(port: Int, mask: Int)
    @JvmStatic external fun setAxis(port: Int, axis: Int, value: Int)
    @JvmStatic external fun key(down: Boolean, retroKey: Int, ch: Int, mods: Int)
    /** Lets go of every typing key still held. */
    @JvmStatic external fun releaseKeys()
    @JvmStatic external fun setPaused(paused: Boolean)
    @JvmStatic external fun setFastForward(speed: Int)
    @JvmStatic external fun setRewinding(on: Boolean)
    @JvmStatic external fun configure(look: Int, rewind: Boolean, runAhead: Boolean, aspect: Float)
    @JvmStatic external fun reset()
    @JvmStatic external fun saveState(): ByteArray?
    /** 1 loaded, -1 refused, 2 waiting for the engine to finish starting (then watch [lastLoad]). */
    @JvmStatic external fun loadState(data: ByteArray): Int
    /** What became of the last load: 0 nothing pending, 1 loaded, 2 still waiting, -1 refused, -2 the engine never finished starting in time. Safe from any thread. */
    @JvmStatic external fun lastLoad(): Int
    @JvmStatic external fun getSram(): ByteArray?
    /** 1 loaded, 0 the game has no in-game save memory, -1 refused (the file is shorter than the game's memory). */
    @JvmStatic external fun setSram(data: ByteArray): Int
    /** Other engine memory, such as a cartridge's clock ([MEMORY_RTC]). */
    @JvmStatic external fun getMemory(id: Int): ByteArray?
    @JvmStatic external fun setMemory(id: Int, data: ByteArray): Int
    @JvmStatic external fun screenshot(): IntArray?
    @JvmStatic external fun discCount(): Int
    @JvmStatic external fun discIndex(): Int
    @JvmStatic external fun setDisc(index: Int): Boolean
    @JvmStatic external fun fps(): Float
    @JvmStatic external fun setDisplayRate(hz: Float)
    /** Before [load]: the controller type to plug into a port (0 to 3), by part of its name in lower case (e.g. "dualshock"). */
    @JvmStatic external fun setDeviceHint(port: Int, hint: String)
    /** The game went into the background, or came back: gives up the sound output, or takes it again. */
    @JvmStatic external fun background(away: Boolean)
    /** The next notice from the engine for the player, or null. */
    @JvmStatic external fun message(): String?
    const val MEMORY_RTC = 1
    @JvmStatic external fun close()
}
