package uk.jj.torusretrotv.core

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import uk.jj.torusretrotv.R

/** Quiet menu sounds and the optional menu music. Both follow Settings > Sound. */
object Sound {
    enum class Fx { MOVE, SELECT, BACK, LAUNCH }
    private var pool: SoundPool? = null
    private val ids = HashMap<Fx, Int>()
    private var music: MediaPlayer? = null
    private var lastMove = 0L
    private lateinit var app: Context
    @Volatile var inGame = false
        set(v) { field = v; syncMusic() }
    @Volatile private var foreground = false

    fun init(c: Context) {
        app = c.applicationContext
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        pool = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attrs).build().also { p ->
            ids[Fx.MOVE] = p.load(app, R.raw.ui_move, 1)
            ids[Fx.SELECT] = p.load(app, R.raw.ui_select, 1)
            ids[Fx.BACK] = p.load(app, R.raw.ui_back, 1)
            ids[Fx.LAUNCH] = p.load(app, R.raw.ui_launch, 1)
        }
    }

    fun play(fx: Fx) {
        if (!Store.settings.value.uiSounds || inGame) return
        val now = System.currentTimeMillis()
        if (fx == Fx.MOVE) { if (now - lastMove < 45) return; lastMove = now }
        val v = when (fx) { Fx.MOVE -> 0.28f; Fx.SELECT -> 0.45f; Fx.BACK -> 0.4f; Fx.LAUNCH -> 0.6f }
        ids[fx]?.let { pool?.play(it, v, v, 1, 0, 1f) }
    }

    fun setForeground(on: Boolean) { foreground = on; syncMusic() }

    /** Starts, stops or re-levels the music to match the settings and what's on screen. */
    fun syncMusic() {
        if (!::app.isInitialized) return
        val s = Store.settings.value
        val want = s.music && foreground && !inGame
        if (want) {
            val m = music ?: runCatching {
                MediaPlayer.create(app, R.raw.music, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(), 0)
                    ?.apply { isLooping = true }
            }.getOrNull()?.also { music = it } ?: return
            m.setVolume(s.musicVolume, s.musicVolume)
            if (!m.isPlaying) runCatching { m.start() }
        } else music?.let { if (it.isPlaying) runCatching { it.pause() } }
    }
}
