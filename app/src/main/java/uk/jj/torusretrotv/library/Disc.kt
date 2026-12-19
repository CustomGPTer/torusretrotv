package uk.jj.torusretrotv.library

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/** Reads 2048-byte data sectors from a disc image, whatever its layout. */
interface SectorReader : AutoCloseable {
    fun sector(lba: Long): ByteArray?
}

/** Random access to a file by byte offset (a real file, or a document opened through its descriptor). */
interface Bytes : AutoCloseable {
    val length: Long
    fun read(at: Long, n: Int): ByteArray
}

class FileBytes(private val f: RandomAccessFile) : Bytes {
    override val length: Long get() = f.length()
    override fun read(at: Long, n: Int): ByteArray {
        if (at < 0 || at >= length) return ByteArray(0)
        val len = minOf(n.toLong(), length - at).toInt()
        val b = ByteArray(len); f.seek(at); f.readFully(b); return b
    }
    override fun close() = f.close()
}

/** Plain ISO (2048 bytes per sector) or raw CD (2352 bytes, data at 16 or 24 bytes in). */
class ImageSectors(private val b: Bytes) : SectorReader {
    private val raw: Boolean
    private val dataOffset: Int
    init {
        val sync = b.read(0, 12)
        raw = sync.size == 12 && sync[0] == 0.toByte() && (1..10).all { sync[it] == 0xFF.toByte() } && sync[11] == 0.toByte()
        dataOffset = if (!raw) 0 else when (b.read(15, 1).firstOrNull()?.toInt()) { 2 -> 24; else -> 16 }
    }
    override fun sector(lba: Long): ByteArray? {
        val at = if (raw) lba * 2352 + dataOffset else lba * 2048
        val s = b.read(at, 2048); return if (s.size == 2048) s else null
    }
    override fun close() = b.close()
}

/** CSO: a PSP ISO squeezed with deflate, one block at a time. */
class CsoSectors(private val b: Bytes) : SectorReader {
    private val blockSize: Int
    private val align: Int
    private val total: Long
    private val index: IntArray
    init {
        val h = ByteBuffer.wrap(b.read(0, 24)).order(ByteOrder.LITTLE_ENDIAN)
        require(h.int == 0x4F534943) // "CISO"
        h.int; total = h.long; blockSize = h.int; h.get(); align = h.get().toInt() and 0xFF
        val blocks = ((total + blockSize - 1) / blockSize).toInt()
        val raw = ByteBuffer.wrap(b.read(24, (blocks + 1) * 4)).order(ByteOrder.LITTLE_ENDIAN)
        index = IntArray(blocks + 1) { raw.int }
    }
    override fun sector(lba: Long): ByteArray? {
        val byte = lba * 2048
        if (byte >= total) return null
        val blk = (byte / blockSize).toInt()
        val data = block(blk) ?: return null
        val off = (byte % blockSize).toInt()
        return data.copyOfRange(off, off + 2048)
    }
    private fun block(i: Int): ByteArray? {
        val a = index[i]; val z = index[i + 1]
        val plain = a < 0
        val start = (a.toLong() and 0x7FFFFFFF) shl align
        val end = (z.toLong() and 0x7FFFFFFF) shl align
        val src = b.read(start, (end - start).toInt().coerceAtLeast(blockSize))
        if (plain) return src.copyOf(blockSize)
        val inf = Inflater(true)
        return try { inf.setInput(src); val out = ByteArray(blockSize); inf.inflate(out); out } catch (_: Exception) { null } finally { inf.end() }
    }
    override fun close() = b.close()
}

/** Just enough ISO 9660 to find a file by path and read it. */
class Iso9660(private val r: SectorReader) {
    val systemId: String
    private val rootLba: Long
    private val rootSize: Int
    init {
        val pvd = r.sector(16) ?: ByteArray(2048)
        systemId = String(pvd, 8, 32, Charsets.US_ASCII).trim()
        val bb = ByteBuffer.wrap(pvd).order(ByteOrder.LITTLE_ENDIAN)
        rootLba = bb.getInt(156 + 2).toLong() and 0xFFFFFFFFL
        rootSize = bb.getInt(156 + 10)
    }
    val valid: Boolean get() = rootLba in 17..2_000_000 && rootSize in 1..(4 * 1024 * 1024)

    /** File contents (up to [max] bytes), or null if it isn't there. Path parts are matched without case or ";1". */
    fun read(path: String, max: Int = 64 * 1024): ByteArray? {
        if (!valid) return null
        var lba = rootLba; var size = rootSize
        val parts = path.trim('/').split('/')
        for ((i, part) in parts.withIndex()) {
            val e = find(lba, size, part) ?: return null
            lba = e.first; size = e.second
            if (i == parts.lastIndex) {
                val out = java.io.ByteArrayOutputStream()
                var left = minOf(size, max); var s = lba
                while (left > 0) { val sec = r.sector(s++) ?: break; val n = minOf(left, 2048); out.write(sec, 0, n); left -= n }
                return out.toByteArray()
            }
        }
        return null
    }

    private fun find(dirLba: Long, dirSize: Int, name: String): Pair<Long, Int>? {
        val want = name.uppercase()
        var s = dirLba; var left = dirSize
        while (left > 0) {
            val sec = r.sector(s++) ?: return null
            var p = 0
            while (p < 2048) {
                val len = sec[p].toInt() and 0xFF
                if (len == 0) break
                val bb = ByteBuffer.wrap(sec, p, len).order(ByteOrder.LITTLE_ENDIAN)
                val lba = bb.getInt(p + 2).toLong() and 0xFFFFFFFFL
                val size = bb.getInt(p + 10)
                val nl = sec[p + 32].toInt() and 0xFF
                val n = String(sec, p + 33, nl, Charsets.US_ASCII).substringBefore(';').uppercase()
                if (n == want) return lba to size
                p += len
            }
            left -= 2048
        }
        return null
    }
}

/** PSP and PS1-on-PSP game info (PARAM.SFO). */
object Sfo {
    fun parse(b: ByteArray): Map<String, String> {
        if (b.size < 20 || b[0] != 0.toByte() || b[1] != 'P'.code.toByte() || b[2] != 'S'.code.toByte() || b[3] != 'F'.code.toByte()) return emptyMap()
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val keys = bb.getInt(8); val data = bb.getInt(12); val n = bb.getInt(16)
        val out = HashMap<String, String>()
        for (i in 0 until n) {
            val e = 20 + i * 16
            if (e + 16 > b.size) break
            val ko = bb.getShort(e).toInt() and 0xFFFF
            val fmt = bb.getShort(e + 2).toInt() and 0xFFFF
            val len = bb.getInt(e + 4); val off = bb.getInt(e + 12)
            val k = cstr(b, keys + ko)
            val start = data + off
            if (start < 0 || start + len > b.size) continue
            out[k] = if (fmt == 0x0404) (ByteBuffer.wrap(b, start, 4).order(ByteOrder.LITTLE_ENDIAN).int).toString()
                     else String(b, start, len, Charsets.UTF_8).trimEnd('\u0000')
        }
        return out
    }
    private fun cstr(b: ByteArray, at: Int): String { var e = at; while (e < b.size && b[e] != 0.toByte()) e++; return String(b, at, e - at, Charsets.US_ASCII) }

    /** PARAM.SFO inside an EBOOT.PBP. */
    fun fromPbp(b: Bytes): Map<String, String> {
        val h = ByteBuffer.wrap(b.read(0, 40)).order(ByteOrder.LITTLE_ENDIAN)
        if (h.getInt(0) != 0x50425000) return emptyMap()
        val sfo = h.getInt(8).toLong(); val next = h.getInt(12).toLong()
        return parse(b.read(sfo, (next - sfo).toInt().coerceIn(0, 64 * 1024)))
    }
}

/** Finds a PlayStation disc's serial (from SYSTEM.CNF) and a PSP disc's ID (from PARAM.SFO). */
object DiscInfo {
    fun ps1Serial(iso: Iso9660): String? {
        val cnf = iso.read("SYSTEM.CNF", 4096)?.toString(Charsets.US_ASCII) ?: return null
        val boot = Regex("BOOT\\s*=\\s*cdrom0?:\\\\?([^;\\s]+)", RegexOption.IGNORE_CASE).find(cnf)?.groupValues?.get(1) ?: return null
        val file = boot.substringAfterLast('\\').substringAfterLast('/')
        return Regex("([A-Z]{4})[_-]?(\\d{3})\\.?(\\d{2})", RegexOption.IGNORE_CASE).find(file)
            ?.let { "${it.groupValues[1].uppercase()}-${it.groupValues[2]}${it.groupValues[3]}" }
    }

    fun pspId(iso: Iso9660): String? = iso.read("PSP_GAME/PARAM.SFO")?.let { Sfo.parse(it)["DISC_ID"] }?.let { GameDb.normSerial(it) }
}
