package uk.jj.torusretrotv.link

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors

/** One request as it came in. The body is read by the handler (it can be a whole game file). */
class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: InputStream, val remote: InetAddress) {
    val length: Long get() = headers["content-length"]?.toLongOrNull() ?: -1
    fun cookie(name: String): String? = headers["cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
    fun text(limit: Int = 64 * 1024): String {
        val n = length.coerceIn(0, limit.toLong()).toInt()
        val b = ByteArray(n); var got = 0
        while (got < n) { val r = body.read(b, got, n - got); if (r < 0) break; got += r }
        return String(b, 0, got, Charsets.UTF_8)
    }
}

class Response(val status: Int = 200, val type: String = "text/plain; charset=utf-8", val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap(), val stream: InputStream? = null, val streamLength: Long = -1) {
    companion object {
        fun text(s: String, status: Int = 200) = Response(status, body = s.toByteArray())
        fun json(s: String, status: Int = 200) = Response(status, "application/json; charset=utf-8", s.toByteArray())
        fun html(s: String) = Response(200, "text/html; charset=utf-8", s.toByteArray(), mapOf("Cache-Control" to "no-store"))
        val notFound get() = text("Not found", 404)
        val forbidden get() = text("This link has expired. Scan the code on the TV again.", 403)
    }
}

/** A WebSocket the handler talks through (text messages only; the controller's messages are tiny). */
class WebSocket internal constructor(private val socket: Socket, private val inp: InputStream, private val out: OutputStream) {
    @Volatile var open = true; private set
    private val lock = Any()
    /** Everything sent goes out from here, in order, so it can be asked for from any thread. (Android refuses network work on the screen's thread, and would drop the phone.) */
    private val sender = Executors.newSingleThreadExecutor { r -> Thread(r, "link-send").apply { isDaemon = true } }

    fun send(text: String) { if (open) runCatching { sender.execute { write(text) } } }

    private fun write(text: String) {
        val data = text.toByteArray()
        val head = ByteArrayOutputStream()
        head.write(0x81)
        when {
            data.size < 126 -> head.write(data.size)
            data.size < 65536 -> { head.write(126); head.write(data.size shr 8); head.write(data.size and 0xFF) }
            else -> { head.write(127); for (i in 7 downTo 0) head.write(((data.size.toLong() shr (8 * i)) and 0xFF).toInt()) }
        }
        runCatching { synchronized(lock) { out.write(head.toByteArray()); out.write(data); out.flush() } }.onFailure { runCatching { socket.close() } }
    }

    /** Reads the next text message, or null when the socket closes. Pings are answered here. */
    fun receive(): String? {
        val msg = ByteArrayOutputStream()
        while (open) {
            val b0 = inp.read(); if (b0 < 0) { close(); return null }
            val b1 = inp.read(); if (b1 < 0) { close(); return null }
            val op = b0 and 0x0F; val fin = b0 and 0x80 != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) len = ((inp.read() shl 8) or inp.read()).toLong()
            else if (len == 127L) { len = 0; repeat(8) { len = (len shl 8) or inp.read().toLong() } }
            if (len > 1 shl 20) { close(); return null }
            val mask = if (b1 and 0x80 != 0) ByteArray(4).also { readFully(it) } else null
            val payload = ByteArray(len.toInt()).also { readFully(it) }
            if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            when (op) {
                0x8 -> { close(); return null }
                0x9 -> runCatching { synchronized(lock) { out.write(byteArrayOf(0x8A.toByte(), payload.size.toByte())); out.write(payload); out.flush() } }
                0xA -> {}
                else -> { msg.write(payload); if (fin) return msg.toString(Charsets.UTF_8.name()) }
            }
        }
        return null
    }

    private fun readFully(b: ByteArray) { var got = 0; while (got < b.size) { val r = inp.read(b, got, b.size - got); if (r < 0) throw SocketException("closed"); got += r } }

    /** Says goodbye and closes, after everything already asked for has gone out. */
    fun close() {
        synchronized(this) { if (!open) return; open = false }
        runCatching { sender.execute { runCatching { synchronized(lock) { out.write(byteArrayOf(0x88.toByte(), 0)); out.flush() } }; runCatching { socket.close() } } }
        sender.shutdown()
    }

    /** Waits a moment for a [close] to finish. Not for the screen's thread. */
    fun awaitClosed(ms: Long) { runCatching { sender.awaitTermination(ms, java.util.concurrent.TimeUnit.MILLISECONDS) } }
}

/**
 * A small web server for the phone on the same network: plain HTTP/1.1 with keep-alive, streamed
 * uploads and WebSockets. Nothing is reachable from outside the home network, and every request
 * needs the TV's link code.
 */
class Http(private val handler: (Request) -> Response, private val sockets: (Request, WebSocket) -> Unit = { _, ws -> ws.close() }) {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "link").apply { isDaemon = true } }
    var port = 0; private set

    /** Starts on the first free port from [ports]. */
    fun start(ports: IntRange): Int {
        for (p in ports) {
            val s = runCatching { ServerSocket(p, 32) }.getOrNull() ?: continue
            server = s; port = p
            pool.execute { accept(s) }
            return p
        }
        error("No free port")
    }

    /** Open connections (pages, WebSockets), closed with the server so nothing keeps talking after it stops. */
    private val open = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Socket, Boolean>())

    /** Stops listening at once. Connections already open get a moment to say goodbye first. */
    fun stop() {
        runCatching { server?.close() }; server = null
        val left = open.toList(); open.clear()
        if (left.isNotEmpty()) pool.execute { runCatching { Thread.sleep(400) }; left.forEach { runCatching { it.close() } } }
    }

    private fun accept(s: ServerSocket) {
        while (!s.isClosed) {
            val c = runCatching { s.accept() }.getOrNull() ?: break
            if (!local(c.inetAddress)) { runCatching { c.close() }; continue }
            open += c
            pool.execute { try { serve(c) } finally { open -= c; runCatching { c.close() } } }
        }
    }

    /** Only phones and computers on the home network (private and link-local addresses). */
    private fun local(a: InetAddress) = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress ||
        (a is java.net.Inet6Address && (a.address[0].toInt() and 0xFE) == 0xFC)

    private fun serve(c: Socket) {
        try {
            c.soTimeout = 120_000
            c.tcpNoDelay = true
            val inp = BufferedInputStream(c.getInputStream(), 64 * 1024)
            val out = c.getOutputStream()
            while (!c.isClosed) {
                val line = readLine(inp) ?: break
                if (line.isBlank()) continue
                val parts = line.split(' ')
                if (parts.size < 2) break
                val headers = HashMap<String, String>()
                while (true) { val h = readLine(inp) ?: break; if (h.isEmpty()) break; val i = h.indexOf(':'); if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim() }
                val target = parts[1]
                val path = URLDecoder.decode(target.substringBefore('?'), "UTF-8")
                val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
                    URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                }
                val len = headers["content-length"]?.toLongOrNull() ?: 0
                val body = Limited(inp, len)
                val req = Request(parts[0].uppercase(), path, query, headers, body, c.inetAddress)
                if (headers["upgrade"]?.equals("websocket", true) == true) {
                    val key = headers["sec-websocket-key"] ?: break
                    val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                    out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray()); out.flush()
                    c.soTimeout = 0
                    sockets(req, WebSocket(c, inp, out))
                    return
                }
                val res = runCatching { handler(req) }.getOrElse { Response.text("Something went wrong: ${it.message}", 500) }
                body.skipRest()
                write(out, res)
                if (headers["connection"]?.equals("close", true) == true) break
            }
        } catch (_: Exception) {
        } finally { runCatching { c.close() } }
    }

    private fun write(out: OutputStream, r: Response) {
        val len = if (r.stream != null) r.streamLength else r.body.size.toLong()
        val sb = StringBuilder("HTTP/1.1 ${r.status} ${reason(r.status)}\r\nContent-Type: ${r.type}\r\nContent-Length: $len\r\nConnection: keep-alive\r\n")
        r.headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
        if (r.stream != null) r.stream.use { it.copyTo(out, 64 * 1024) } else out.write(r.body)
        out.flush()
    }

    private fun reason(s: Int) = when (s) { 200 -> "OK"; 204 -> "No Content"; 302 -> "Found"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"; 413 -> "Too Large"; else -> "Error" }

    private fun readLine(i: InputStream): String? {
        val b = ByteArrayOutputStream()
        while (true) {
            val c = i.read()
            if (c < 0) return if (b.size() == 0) null else b.toString(Charsets.UTF_8.name())
            if (c == '\n'.code) return b.toString(Charsets.UTF_8.name()).trimEnd('\r')
            if (b.size() > 16 * 1024) return null
            b.write(c)
        }
    }

    /** The body of one request: never reads past it, so keep-alive works. */
    private class Limited(private val inp: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int { if (left <= 0) return -1; val r = inp.read(); if (r >= 0) left--; return r }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val r = inp.read(b, off, minOf(len.toLong(), left).toInt()); if (r > 0) left -= r; return r
        }
        override fun available(): Int = minOf(inp.available().toLong(), left).toInt()
        fun skipRest() { val buf = ByteArray(64 * 1024); while (left > 0) { if (read(buf, 0, buf.size) < 0) break } }
    }

    companion object {
        /** The TV's address on the home network (Wi-Fi or Ethernet). */
        fun address(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { n -> when { n.name.startsWith("eth") -> 0; n.name.startsWith("wlan") -> 1; else -> 2 } }
                .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
    }
}
