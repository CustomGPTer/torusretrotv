package uk.jj.torusretrotv.link

import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Input
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phones as controllers, inside the game screen. Each phone that connects becomes the next free
 * player; it sends its buttons as one number every time they change, so there's nothing to lag behind.
 * It only listens while the game is on screen: it stops when the game goes into the background.
 *
 * Messages from the phone: "b<mask>" RetroPad buttons, "a<x>,<y>" left stick and "c<x>,<y>" right stick (-32767..32767),
 * "m" menu, "f1"/"f0" fast-forward, "r1"/"r0" rewind, "o"/"k" OK and Back in the pause menu.
 * To the phone: "p<n>" player number, "M1"/"M0" pause menu open or closed, "F" all players taken, "x" the game ended.
 */
class PhonePads(private val input: Input, private val onButtons: (player: Int, mask: Int) -> Unit, private val onMenuKey: (ok: Boolean) -> Unit,
          private val onMenu: () -> Unit, private val onAction: (Input.Action) -> Unit, private val system: String) {
    private var http: Http? = null
    private val ids = AtomicInteger(0)
    private val phones = java.util.concurrent.CopyOnWriteArrayList<WebSocket>()
    @Volatile private var menuOpen = false

    fun start() {
        val h = Http({ Response.notFound }, ::socket)
        runCatching { h.start(Link.PAD_PORTS_FROM..Link.PAD_PORTS_FROM + 4) }.onSuccess { http = h }
    }

    /** Tells every phone the game has gone, then stops listening. With [wait] (not on the screen's thread), once they've been told. */
    fun stop(wait: Boolean = false) {
        val all = phones.toList(); phones.clear()
        all.forEach { it.send("x"); it.close() }
        if (wait) all.forEach { it.awaitClosed(400) }
        http?.stop(); http = null
    }

    /** Tells every phone whether the pause menu is up (they show OK and Back while it is). */
    fun menu(open: Boolean) { menuOpen = open; val m = if (open) "M1" else "M0"; phones.forEach { it.send(m) } }

    val count: Int get() = phones.size

    private fun socket(r: Request, ws: WebSocket) {
        val token = Store.settings.value.linkToken
        if (r.path != "/pad" || token.isBlank() || r.query["k"] != token) { ws.close(); return }
        val device = -100 - ids.incrementAndGet()
        val port = input.portFor(device)
        // Full: say so (not "the game ended"), so the phone can offer to try again when a player leaves.
        if (port < 0) { ws.send("F"); ws.close(); return }
        val player = port + 1
        phones += ws
        ws.send("p$player")
        ws.send(if (menuOpen) "M1" else "M0")
        var ff = false; var rw = false
        try {
            while (true) {
                val m = ws.receive() ?: break
                when {
                    m.startsWith("b") -> { val mask = m.substring(1).toIntOrNull() ?: continue; input.virtual(device, mask); onButtons(player, mask) }
                    m.startsWith("a") || m.startsWith("c") -> { val p = m.substring(1).split(','); input.virtualStick(device, p.getOrNull(0)?.toIntOrNull() ?: 0, p.getOrNull(1)?.toIntOrNull() ?: 0, right = m[0] == 'c') }
                    m == "m" -> onMenu()
                    m == "o" -> onMenuKey(true); m == "k" -> onMenuKey(false)
                    m == "f1" -> { ff = true; onAction(Input.Action.FF_ON) }; m == "f0" -> { if (ff) onAction(Input.Action.FF_OFF); ff = false }
                    m == "r1" -> { rw = true; onAction(Input.Action.REWIND_ON) }; m == "r0" -> { if (rw) onAction(Input.Action.REWIND_OFF); rw = false }
                }
            }
        } finally {
            phones -= ws
            input.forget(device)
            // A phone that drops out mid-press mustn't leave the game rewinding or racing.
            if (rw) onAction(Input.Action.REWIND_OFF)
            if (ff) onAction(Input.Action.FF_OFF)
            onButtons(player, 0)
        }
    }

}
