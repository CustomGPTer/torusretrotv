package uk.jj.torusretrotv.link

import uk.jj.torusretrotv.core.Store
import uk.jj.torusretrotv.emu.Input
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phones as controllers, inside the game screen. Each phone that connects becomes the next free
 * player; it sends its buttons as one number every time they change, so there's nothing to lag behind.
 *
 * Messages from the phone: "b<mask>" RetroPad buttons, "a<x>,<y>" left stick (-32767..32767),
 * "m" menu, "f1"/"f0" fast-forward, "r1"/"r0" rewind. To the phone: "p<n>" player number, "x" game over.
 */
class PhonePads(private val input: Input, private val onButtons: (player: Int, mask: Int) -> Unit, private val onMenu: () -> Unit,
          private val onAction: (Input.Action) -> Unit) {
    private var http: Http? = null
    private val ids = AtomicInteger(0)
    private val phones = java.util.concurrent.CopyOnWriteArrayList<WebSocket>()

    fun start() {
        val h = Http({ Response.notFound }, ::socket)
        runCatching { h.start(Link.PAD_PORTS_FROM..Link.PAD_PORTS_FROM + 4) }.onSuccess { http = h }
    }

    fun stop() { phones.forEach { runCatching { it.send("x") }; it.close() }; http?.stop(); http = null }

    val count: Int get() = phones.size

    private fun socket(r: Request, ws: WebSocket) {
        val token = Store.settings.value.linkToken
        if (r.path != "/pad" || token.isBlank() || r.query["k"] != token) { ws.close(); return }
        val device = -100 - ids.incrementAndGet()
        val port = input.portFor(device)
        if (port < 0) { runCatching { ws.send("x") }; ws.close(); return }
        val player = port + 1
        phones += ws
        ws.send("p$player")
        var ff = false; var rw = false
        try {
            while (true) {
                val m = ws.receive() ?: break
                when {
                    m.startsWith("b") -> { val mask = m.substring(1).toIntOrNull() ?: continue; input.virtual(device, mask); onButtons(player, mask) }
                    m.startsWith("a") -> { val p = m.substring(1).split(','); input.virtualStick(device, p.getOrNull(0)?.toIntOrNull() ?: 0, p.getOrNull(1)?.toIntOrNull() ?: 0) }
                    m == "m" -> onMenu()
                    m == "f1" -> { ff = true; onAction(Input.Action.FF_ON) }; m == "f0" -> { ff = false; onAction(Input.Action.FF_OFF) }
                    m == "r1" -> { rw = true; onAction(Input.Action.REWIND_ON) }; m == "r0" -> { rw = false; onAction(Input.Action.REWIND_OFF) }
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
