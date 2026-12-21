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
    enum class Action { MENU, REWIND_ON, REWIND_OFF, FF_ON, FF_OFF, FF_TOGGLE }

    private val ports = LinkedHashMap<Int, Int>()
    private val masks = IntArray(4)
    private val hats = IntArray(4)
    private val trig = IntArray(4)
    private val trigHeld = IntArray(4)
    var onAction: ((Action) -> Unit)? = null
    var onPlayers: ((Int) -> Unit)? = null
    /** A controller arrived when all four players were already taken (told once per controller). */
    var onFull: (() -> Unit)? = null
    private val refused = HashSet<Int>()

    private val padCache = HashMap<Int, Boolean>()

    /** Game controllers get players; the TV remote and keyboards always steer player 1 without taking a slot. */
    private fun isPad(deviceId: Int): Boolean = deviceId < 0 || padCache.getOrPut(deviceId) {
        val src = InputDevice.getDevice(deviceId)?.sources ?: 0
        src and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD || src and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
    }

    /** The player a controller steers, or -1 when all four players are taken (its input is then ignored, never given to player 1). */
    @Synchronized fun portFor(deviceId: Int): Int {
        ports[deviceId]?.let { return it }
        if (!isPad(deviceId)) return 0
        val p = (0..3).firstOrNull { it !in ports.values }
        if (p == null) { if (refused.add(deviceId)) onFull?.invoke(); return -1 }
        refused.remove(deviceId)
        ports[deviceId] = p; onPlayers?.invoke(ports.size)
        return p
    }

    /** A phone controller's whole button state. */
    @Synchronized fun virtual(deviceId: Int, mask: Int) { val p = portFor(deviceId); if (p < 0) return; masks[p] = mask; push(p) }

    @Synchronized fun virtualStick(deviceId: Int, x: Int, y: Int) { val p = portFor(deviceId); if (p < 0) return; Native.setAxis(p, 0, x.coerceIn(-32767, 32767)); Native.setAxis(p, 1, y.coerceIn(-32767, 32767)) }

    /** A phone went away: let go of its buttons and free its player slot. */
    @Synchronized fun forget(deviceId: Int) {
        refused.remove(deviceId); padCache.remove(deviceId)
        val p = ports.remove(deviceId) ?: return
        masks[p] = 0; hats[p] = 0; trig[p] = 0; trigHeld[p] = 0; push(p); for (a in 0..3) Native.setAxis(p, a, 0)
    }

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
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { onAction?.invoke(if (down) Action.FF_ON else Action.FF_OFF); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { onAction?.invoke(if (down) Action.REWIND_ON else Action.REWIND_OFF); return true }
        }
        if (e.repeatCount > 0) return button(code) != null
        val b = button(code) ?: return false
        val p = portFor(e.deviceId)
        if (p < 0) return true
        if (triggersFree && (b == Pad.L2 || b == Pad.R2)) {
            onAction?.invoke(if (b == Pad.L2) (if (down) Action.REWIND_ON else Action.REWIND_OFF) else (if (down) Action.FF_ON else Action.FF_OFF))
            return true
        }
        if (!triggersFree && b == Pad.R3) { if (down) onAction?.invoke(Action.FF_TOGGLE); return true }
        masks[p] = if (down) masks[p] or (1 shl b) else masks[p] and (1 shl b).inv()
        // Select + Start together opens the menu, for pads without a home button.
        val both = (1 shl Pad.SELECT) or (1 shl Pad.START)
        if (down && masks[p] and both == both) { masks[p] = masks[p] and both.inv(); push(p); onAction?.invoke(Action.MENU); return true }
        push(p)
        return true
    }

    @Synchronized fun motion(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK || e.action != MotionEvent.ACTION_MOVE) return false
        val p = portFor(e.deviceId)
        if (p < 0) return true
        fun axis(a: Int): Float { val v = e.getAxisValue(a); return if (abs(v) < 0.12f) 0f else v }
        fun s(v: Float) = (v * 32767f).roundToInt().coerceIn(-32768, 32767)
        Native.setAxis(p, 0, s(axis(MotionEvent.AXIS_X))); Native.setAxis(p, 1, s(axis(MotionEvent.AXIS_Y)))
        Native.setAxis(p, 2, s(axis(MotionEvent.AXIS_Z))); Native.setAxis(p, 3, s(axis(MotionEvent.AXIS_RZ)))
        // Hat switch = d-pad on many pads.
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X); val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        var h = 0
        if (hx < -0.5f) h = h or (1 shl Pad.LEFT); if (hx > 0.5f) h = h or (1 shl Pad.RIGHT)
        if (hy < -0.5f) h = h or (1 shl Pad.UP); if (hy > 0.5f) h = h or (1 shl Pad.DOWN)
        hats[p] = h
        // Analogue triggers.
        val lt = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rt = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        var t = 0
        if (lt > 0.5f) t = t or (1 shl Pad.L2); if (rt > 0.5f) t = t or (1 shl Pad.R2)
        // Edges are found against the triggers' real state, so letting go always ends rewind/fast-forward.
        if (t != trigHeld[p]) {
            val changed = t xor trigHeld[p]
            trigHeld[p] = t
            if (triggersFree) {
                if (changed and (1 shl Pad.L2) != 0) onAction?.invoke(if (t and (1 shl Pad.L2) != 0) Action.REWIND_ON else Action.REWIND_OFF)
                if (changed and (1 shl Pad.R2) != 0) onAction?.invoke(if (t and (1 shl Pad.R2) != 0) Action.FF_ON else Action.FF_OFF)
            }
        }
        trig[p] = if (triggersFree) 0 else t
        push(p)
        return true
    }

    private fun push(p: Int) = Native.setButtons(p, masks[p] or hats[p] or trig[p])

    /** Lets go of everything on every player, sticks included (used when pausing, so nothing is still held or turning on resume). */
    @Synchronized fun releaseAll() { for (p in 0..3) { masks[p] = 0; hats[p] = 0; trig[p] = 0; trigHeld[p] = 0; Native.setButtons(p, 0); for (a in 0..3) Native.setAxis(p, a, 0) } }
}
