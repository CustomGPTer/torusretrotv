package uk.jj.torusretrotv.emu

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.roundToInt

/** RetroPad button numbers (the layout every engine understands). */
object Pad {
    const val B = 0; const val Y = 1; const val SELECT = 2; const val START = 3; const val UP = 4; const val DOWN = 5; const val LEFT = 6; const val RIGHT = 7
    const val A = 8; const val X = 9; const val L = 10; const val R = 11; const val L2 = 12; const val R2 = 13; const val L3 = 14; const val R3 = 15
}

/**
 * Pads, remotes and keyboards to players. Each controller takes the next free player slot the first
 * time it's used. Android's face buttons follow the Xbox layout (A bottom); the RetroPad follows the
 * Super NES layout (B bottom), so they're swapped here so the bottom button is always the bottom button.
 */
class Input(private val triggersFree: Boolean, private val computer: Boolean = false, private val swapped: Set<String> = emptySet()) {
    /** How many players the game takes (1 to 4). With one, every controller steers player 1. */
    @Volatile var limit = 4

    enum class Action { MENU, REWIND_ON, REWIND_OFF, FF_ON, FF_OFF, FF_TOGGLE }

    private val ports = LinkedHashMap<Int, Int>()
    /** Each controller's own buttons, combined per player only when sent, so one can't cancel another's. */
    private val devMasks = HashMap<Int, Int>()
    private val devHats = HashMap<Int, Int>()
    private val devTrig = HashMap<Int, Int>()
    private val trigHeld = HashMap<Int, Int>()
    /** Which controllers are holding fast-forward (1) or rewind (2), so letting go or unplugging always ends it. */
    private val speedHeld = HashMap<Int, Int>()
    var onAction: ((Action) -> Unit)? = null
    /** A controller took a player: the player number it steers (1 to 4). */
    var onPlayers: ((Int) -> Unit)? = null
    /** A controller arrived when every player was already taken (told once per controller). */
    var onFull: (() -> Unit)? = null
    private val refused = HashSet<Int>()
    /** While the pause menu is up, phones' game buttons and sticks are ignored (they steer the menu instead). */
    @Volatile var suspended = false

    private val padCache = HashMap<Int, Boolean>()

    /** Game controllers get players; the TV remote and keyboards always steer player 1 without taking a slot. */
    private fun isPad(deviceId: Int): Boolean = deviceId < 0 || padCache.getOrPut(deviceId) {
        val src = InputDevice.getDevice(deviceId)?.sources ?: 0
        src and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD || src and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
    }

    /** The player a controller steers, or -1 when every player is taken (its input is then ignored, never given to player 1). */
    @Synchronized fun portFor(deviceId: Int): Int {
        ports[deviceId]?.let { return it }
        if (!isPad(deviceId)) return 0
        if (limit == 1) { val first = ports.isEmpty(); ports[deviceId] = 0; if (first) onPlayers?.invoke(1); return 0 }
        val p = (0 until limit).firstOrNull { it !in ports.values }
        if (p == null) { if (refused.add(deviceId)) onFull?.invoke(); return -1 }
        refused.remove(deviceId)
        ports[deviceId] = p; onPlayers?.invoke(p + 1)
        return p
    }

    /** The player a controller already steers, without giving it one (-1 if none yet). */
    @Synchronized private fun existingPort(deviceId: Int): Int = ports[deviceId] ?: if (!isPad(deviceId)) 0 else -1

    /** A phone controller's whole button state. */
    @Synchronized fun virtual(deviceId: Int, mask: Int) {
        if (suspended) return
        val p = portFor(deviceId); if (p < 0) return
        devMasks[deviceId] = mask; push(p)
    }

    /** A phone's stick: [right] for the second stick (N64 C buttons, PlayStation right stick). */
    @Synchronized fun virtualStick(deviceId: Int, x: Int, y: Int, right: Boolean = false) {
        if (suspended) return
        val p = portFor(deviceId); if (p < 0) return
        val a = if (right) 2 else 0
        Native.setAxis(p, a, x.coerceIn(-32767, 32767)); Native.setAxis(p, a + 1, y.coerceIn(-32767, 32767))
    }

    /** A controller or phone went away: let go of its buttons and anything it held (rewind, fast-forward) and free its player. */
    @Synchronized fun forget(deviceId: Int) {
        refused.remove(deviceId); padCache.remove(deviceId)
        releaseSpeed(deviceId)
        devMasks.remove(deviceId); devHats.remove(deviceId); devTrig.remove(deviceId); trigHeld.remove(deviceId)
        val p = ports.remove(deviceId) ?: return
        push(p); for (a in 0..3) Native.setAxis(p, a, 0)
    }

    /** Fast-forward or rewind from one controller: on when it presses, off when it lets go (or disappears). */
    private fun speed(deviceId: Int, bit: Int, down: Boolean) {
        val held = speedHeld[deviceId] ?: 0
        if (down && held and bit == 0) { speedHeld[deviceId] = held or bit; onAction?.invoke(if (bit == 1) Action.FF_ON else Action.REWIND_ON) }
        if (!down && held and bit != 0) { speedHeld[deviceId] = held and bit.inv(); onAction?.invoke(if (bit == 1) Action.FF_OFF else Action.REWIND_OFF) }
    }
    private fun releaseSpeed(deviceId: Int) { speed(deviceId, 1, false); speed(deviceId, 2, false); speedHeld.remove(deviceId) }

    /** Pads whose face buttons are labelled the Nintendo way round (set per pad in Settings > Controllers). */
    private fun swap(e: KeyEvent): Int {
        val d = e.device ?: return e.keyCode
        if (d.descriptor !in swapped) return e.keyCode
        return when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_B; KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
            KeyEvent.KEYCODE_BUTTON_X -> KeyEvent.KEYCODE_BUTTON_Y; KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_X
            else -> e.keyCode
        }
    }

    /** Typing keyboards go to the Spectrum and Amiga as keyboards. */
    private fun keyboard(e: KeyEvent): Boolean {
        if (!computer) return false
        val d = e.device ?: return false
        if (d.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC || d.isVirtual) return false
        val code = e.keyCode
        val rk = when (code) {
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 97 + (code - KeyEvent.KEYCODE_A)
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 48 + (code - KeyEvent.KEYCODE_0)
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F10 -> 282 + (code - KeyEvent.KEYCODE_F1)
            KeyEvent.KEYCODE_SPACE -> 32; KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 13; KeyEvent.KEYCODE_DEL -> 8; KeyEvent.KEYCODE_TAB -> 9
            KeyEvent.KEYCODE_SHIFT_LEFT -> 304; KeyEvent.KEYCODE_SHIFT_RIGHT -> 303; KeyEvent.KEYCODE_CTRL_LEFT -> 306; KeyEvent.KEYCODE_CTRL_RIGHT -> 305
            KeyEvent.KEYCODE_ALT_LEFT -> 308; KeyEvent.KEYCODE_ALT_RIGHT -> 307
            KeyEvent.KEYCODE_DPAD_UP -> 273; KeyEvent.KEYCODE_DPAD_DOWN -> 274; KeyEvent.KEYCODE_DPAD_RIGHT -> 275; KeyEvent.KEYCODE_DPAD_LEFT -> 276
            KeyEvent.KEYCODE_COMMA -> 44; KeyEvent.KEYCODE_PERIOD -> 46; KeyEvent.KEYCODE_MINUS -> 45; KeyEvent.KEYCODE_EQUALS -> 61; KeyEvent.KEYCODE_SLASH -> 47
            KeyEvent.KEYCODE_SEMICOLON -> 59; KeyEvent.KEYCODE_APOSTROPHE -> 39; KeyEvent.KEYCODE_LEFT_BRACKET -> 91; KeyEvent.KEYCODE_RIGHT_BRACKET -> 93
            KeyEvent.KEYCODE_BACKSLASH -> 92; KeyEvent.KEYCODE_GRAVE -> 96
            else -> return false
        }
        val ch = e.unicodeChar.takeIf { it > 0 } ?: 0
        var mods = 0
        if (e.isShiftPressed) mods = mods or 1; if (e.isCtrlPressed) mods = mods or 2; if (e.isAltPressed) mods = mods or 4
        Native.key(e.action == KeyEvent.ACTION_DOWN, rk, ch, mods)
        return true
    }

    private fun button(code: Int): Int? = when (code) {
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Pad.B
        KeyEvent.KEYCODE_BUTTON_B -> Pad.A
        KeyEvent.KEYCODE_BUTTON_X -> Pad.Y
        KeyEvent.KEYCODE_BUTTON_Y -> Pad.X
        KeyEvent.KEYCODE_BUTTON_L1 -> Pad.L
        KeyEvent.KEYCODE_BUTTON_R1 -> Pad.R
        KeyEvent.KEYCODE_BUTTON_L2 -> Pad.L2
        KeyEvent.KEYCODE_BUTTON_R2 -> Pad.R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> Pad.L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> Pad.R3
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> Pad.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> Pad.SELECT
        KeyEvent.KEYCODE_DPAD_UP -> Pad.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Pad.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Pad.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Pad.RIGHT
        else -> null
    }

    /** Returns true when the key was used. */
    @Synchronized fun key(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (e.keyCode != KeyEvent.KEYCODE_ESCAPE && keyboard(e)) return true
        val code = swap(e)
        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_ESCAPE -> { if (!down && !e.isCanceled) onAction?.invoke(Action.MENU); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (e.repeatCount == 0) speed(e.deviceId, 1, down); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (e.repeatCount == 0) speed(e.deviceId, 2, down); return true }
        }
        if (e.repeatCount > 0) return button(code) != null
        val b = button(code) ?: return false
        val p = portFor(e.deviceId)
        if (p < 0) return true
        if (triggersFree && (b == Pad.L2 || b == Pad.R2)) { speed(e.deviceId, if (b == Pad.L2) 2 else 1, down); return true }
        if (!triggersFree && b == Pad.R3) { if (down) onAction?.invoke(Action.FF_TOGGLE); return true }
        val id = e.deviceId
        var m = devMasks[id] ?: 0
        m = if (down) m or (1 shl b) else m and (1 shl b).inv()
        // Select + Start together opens the menu, for pads without a home button.
        val both = (1 shl Pad.SELECT) or (1 shl Pad.START)
        if (down && m and both == both) { devMasks[id] = m and both.inv(); push(p); onAction?.invoke(Action.MENU); return true }
        devMasks[id] = m
        push(p)
        return true
    }

    @Synchronized fun motion(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK || e.action != MotionEvent.ACTION_MOVE) return false
        fun axis(a: Int): Float { val v = e.getAxisValue(a); return if (abs(v) < 0.12f) 0f else v }
        val id = e.deviceId
        // A pad resting or drifting doesn't take a player: only a deliberate push past the dead zone does.
        var p = existingPort(id)
        if (p < 0) {
            val deliberate = listOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ).any { abs(axis(it)) > 0.5f } ||
                abs(e.getAxisValue(MotionEvent.AXIS_HAT_X)) > 0.5f || abs(e.getAxisValue(MotionEvent.AXIS_HAT_Y)) > 0.5f ||
                maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_RTRIGGER)) > 0.5f
            if (!deliberate) return true
            p = portFor(id)
        }
        if (p < 0) return true
        fun s(v: Float) = (v * 32767f).roundToInt().coerceIn(-32768, 32767)
        Native.setAxis(p, 0, s(axis(MotionEvent.AXIS_X))); Native.setAxis(p, 1, s(axis(MotionEvent.AXIS_Y)))
        Native.setAxis(p, 2, s(axis(MotionEvent.AXIS_Z))); Native.setAxis(p, 3, s(axis(MotionEvent.AXIS_RZ)))
        // Hat switch = d-pad on many pads.
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X); val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        var h = 0
        if (hx < -0.5f) h = h or (1 shl Pad.LEFT); if (hx > 0.5f) h = h or (1 shl Pad.RIGHT)
        if (hy < -0.5f) h = h or (1 shl Pad.UP); if (hy > 0.5f) h = h or (1 shl Pad.DOWN)
        devHats[id] = h
        // Analogue triggers.
        val lt = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rt = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        var t = 0
        if (lt > 0.5f) t = t or (1 shl Pad.L2); if (rt > 0.5f) t = t or (1 shl Pad.R2)
        // Edges are found against the triggers' real state, so letting go always ends rewind/fast-forward.
        val was = trigHeld[id] ?: 0
        if (t != was) {
            trigHeld[id] = t
            if (triggersFree) {
                speed(id, 2, t and (1 shl Pad.L2) != 0)
                speed(id, 1, t and (1 shl Pad.R2) != 0)
            }
        }
        devTrig[id] = if (triggersFree) 0 else t
        push(p)
        return true
    }

    /** A player's buttons: every controller steering that player, combined. */
    private fun push(p: Int) {
        var m = 0
        for (id in (devMasks.keys + devHats.keys + devTrig.keys)) if (existingPortNoClaim(id) == p) m = m or (devMasks[id] ?: 0) or (devHats[id] ?: 0) or (devTrig[id] ?: 0)
        Native.setButtons(p, m)
    }
    private fun existingPortNoClaim(id: Int): Int = ports[id] ?: if (!isPad(id)) 0 else -1

    /**
     * Lets go of everything on every player: buttons, sticks, typing keys, and any rewind or fast-forward still held
     * (pause menu, Home, standby), so nothing is still held or turning when the game carries on.
     */
    @Synchronized fun releaseAll() {
        for (id in speedHeld.keys.toList()) releaseSpeed(id)
        devMasks.clear(); devHats.clear(); devTrig.clear(); trigHeld.clear()
        for (p in 0..3) { Native.setButtons(p, 0); for (a in 0..3) Native.setAxis(p, a, 0) }
        runCatching { Native.releaseKeys() }
    }
}
