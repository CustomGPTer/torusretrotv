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
    @JvmStatic external fun setPaused(paused: Boolean)
    @JvmStatic external fun setFastForward(speed: Int)
    @JvmStatic external fun setRewinding(on: Boolean)
    @JvmStatic external fun configure(look: Int, rewind: Boolean, runAhead: Boolean, aspect: Float)
    @JvmStatic external fun reset()
    @JvmStatic external fun saveState(): ByteArray?
    @JvmStatic external fun loadState(data: ByteArray): Boolean
    @JvmStatic external fun getSram(): ByteArray?
    @JvmStatic external fun setSram(data: ByteArray)
    @JvmStatic external fun screenshot(): IntArray?
    @JvmStatic external fun discCount(): Int
    @JvmStatic external fun discIndex(): Int
    @JvmStatic external fun setDisc(index: Int): Boolean
    @JvmStatic external fun fps(): Float
    @JvmStatic external fun close()
}
