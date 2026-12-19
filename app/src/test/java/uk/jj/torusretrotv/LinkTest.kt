package uk.jj.torusretrotv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jj.torusretrotv.link.Http
import uk.jj.torusretrotv.link.Response
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64

/** The phone link's web server: pages, uploads, keep-alive and WebSockets. */
class LinkTest {
    private fun readResponse(i: InputStream): Pair<String, ByteArray> {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val c = i.read(); if (c < 0) break; head.append(c.toChar()) }
        val len = Regex("Content-Length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
        val b = ByteArray(len); DataInputStream(i).readFully(b)
        return head.toString() to b
    }

    @Test fun pagesUploadsAndSockets() {
        val got = ByteArrayOutputStream()
        val http = Http({ r ->
            when (r.path) {
                "/hello" -> Response.text("hi ${r.query["name"]}")
                "/up" -> { r.body.copyTo(got); Response.json("{\"n\":${got.size()}}") }
                else -> Response.notFound
            }
        }, { _, ws -> while (true) { val m = ws.receive() ?: break; ws.send("echo:$m") } })
        val port = http.start(18485..18494)
        try {
            Socket("127.0.0.1", port).use { s ->
                val o = s.getOutputStream(); val i = s.getInputStream()
                // Two requests on one connection, the first with a body bigger than one buffer.
                val body = ByteArray(300_000) { (it % 251).toByte() }
                o.write("POST /up HTTP/1.1\r\nHost: x\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray()); o.write(body); o.flush()
                val (h1, b1) = readResponse(i)
                assertTrue(h1.startsWith("HTTP/1.1 200"))
                assertEquals("{\"n\":300000}", String(b1))
                assertTrue(got.toByteArray().contentEquals(body))
                o.write("GET /hello?name=Jon%20J HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); o.flush()
                val (_, b2) = readResponse(i)
                assertEquals("hi Jon J", String(b2))
                o.write("GET /nope HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); o.flush()
                assertTrue(readResponse(i).first.startsWith("HTTP/1.1 404"))
            }
            Socket("127.0.0.1", port).use { s ->
                val o = s.getOutputStream(); val i = s.getInputStream()
                val key = Base64.getEncoder().encodeToString(ByteArray(16) { it.toByte() })
                o.write("GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n".toByteArray()); o.flush()
                val head = StringBuilder(); while (!head.endsWith("\r\n\r\n")) head.append(i.read().toChar())
                assertTrue(head.startsWith("HTTP/1.1 101"))
                val expect = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                assertTrue(head.contains("Sec-WebSocket-Accept: $expect"))
                // A masked text frame from the "phone".
                val msg = "b265".toByteArray(); val mask = byteArrayOf(1, 2, 3, 4)
                o.write(byteArrayOf(0x81.toByte(), (0x80 or msg.size).toByte()) + mask + ByteArray(msg.size) { (msg[it].toInt() xor mask[it % 4].toInt()).toByte() }); o.flush()
                val b0 = i.read(); val len = i.read()
                assertEquals(0x81, b0)
                val reply = ByteArray(len); DataInputStream(i).readFully(reply)
                assertEquals("echo:b265", String(reply))
            }
        } finally { http.stop() }
    }
}
