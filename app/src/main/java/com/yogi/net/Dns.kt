package com.yogi.net

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/** A tiny DNS client (UDP port 53) so we can test each DNS server on its own and read any record type. */
object Dns {
    class Record(val type: String, val name: String, val ttl: Long, val data: String)
    class Answer(val records: List<Record>, val rcode: Int, val ms: Double, val server: String) {
        val ok get() = rcode == 0
        val rcodeText get() = RCODES[rcode] ?: "error $rcode"
    }

    val TYPES = linkedMapOf("A" to 1, "AAAA" to 28, "MX" to 15, "TXT" to 16, "NS" to 2, "CNAME" to 5, "SOA" to 6, "PTR" to 12, "CAA" to 257)
    private val NAMES = TYPES.entries.associate { it.value to it.key }
    private val RCODES = mapOf(0 to "OK", 1 to "format error", 2 to "server failure", 3 to "no such name (NXDOMAIN)", 4 to "not supported", 5 to "refused")

    fun buildQuery(id: Int, name: String, type: Int): ByteArray {
        val o = ByteArrayOutputStream()
        fun u16(v: Int) { o.write(v shr 8 and 0xff); o.write(v and 0xff) }
        u16(id); u16(0x0100); u16(1); u16(0); u16(0); u16(0)
        for (label in name.trimEnd('.').split('.')) {
            if (label.isEmpty()) continue
            val b = label.toByteArray(Charsets.UTF_8)
            if (b.size > 63) throw IllegalArgumentException("Label too long: $label")
            o.write(b.size); o.write(b)
        }
        o.write(0)
        u16(type); u16(1)
        return o.toByteArray()
    }

    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xff shl 8) or (b[i + 1].toInt() and 0xff)
    private fun u32(b: ByteArray, i: Int): Long = (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()

    /** Reads a (possibly compressed) name at [start]; returns the name and the offset after it. */
    fun readName(b: ByteArray, start: Int): Pair<String, Int> {
        val parts = ArrayList<String>()
        var i = start
        var end = -1
        var jumps = 0
        while (true) {
            if (i >= b.size) throw IllegalArgumentException("Bad name")
            val len = b[i].toInt() and 0xff
            if (len == 0) { i++; break }
            if (len and 0xC0 == 0xC0) {
                if (end < 0) end = i + 2
                i = ((len and 0x3F) shl 8) or (b[i + 1].toInt() and 0xff)
                if (++jumps > 30) throw IllegalArgumentException("Name loop")
                continue
            }
            parts.add(String(b, i + 1, len, Charsets.UTF_8))
            i += 1 + len
        }
        return parts.joinToString(".") to (if (end >= 0) end else i)
    }

    /** rcode and answer records of a response. */
    fun parse(b: ByteArray, id: Int): Pair<Int, List<Record>> {
        if (b.size < 12 || u16(b, 0) != id) throw IllegalArgumentException("Wrong reply")
        val rcode = b[3].toInt() and 0x0F
        val qd = u16(b, 4)
        val an = u16(b, 6)
        var i = 12
        repeat(qd) { i = readName(b, i).second + 4 }
        val out = ArrayList<Record>()
        repeat(an) {
            val (name, after) = readName(b, i)
            i = after
            val type = u16(b, i)
            val ttl = u32(b, i + 4)
            val rdlen = u16(b, i + 8)
            val rd = i + 10
            val data = when (type) {
                1 -> if (rdlen == 4) (0 until 4).joinToString(".") { (b[rd + it].toInt() and 0xff).toString() } else "?"
                28 -> InetAddress.getByAddress(b.copyOfRange(rd, rd + 16)).hostAddress ?: "?"
                2, 5, 12 -> readName(b, rd).first
                15 -> "${u16(b, rd)}  ${readName(b, rd + 2).first}"
                16 -> {
                    val sb = StringBuilder()
                    var k = rd
                    while (k < rd + rdlen) {
                        val l = b[k].toInt() and 0xff
                        sb.append(String(b, k + 1, l, Charsets.UTF_8))
                        k += 1 + l
                    }
                    sb.toString()
                }
                6 -> {
                    val (mname, a1) = readName(b, rd)
                    val (rname, a2) = readName(b, a1)
                    "$mname  $rname  serial ${u32(b, a2)}"
                }
                257 -> {
                    val tl = b[rd + 1].toInt() and 0xff
                    val tag = String(b, rd + 2, tl, Charsets.US_ASCII)
                    val v = String(b, rd + 2 + tl, rdlen - 2 - tl, Charsets.UTF_8)
                    "$tag \"$v\""
                }
                else -> "($rdlen bytes)"
            }
            out.add(Record(NAMES[type] ?: "TYPE$type", name, ttl, data))
            i = rd + rdlen
        }
        return rcode to out
    }

    /** Asks [server] directly. Throws on timeout. */
    fun query(server: String, name: String, type: Int, timeoutMs: Int = 2500): Answer {
        val id = (Math.random() * 65535).toInt()
        val q = buildQuery(id, name, type)
        DatagramSocket().use { s ->
            s.soTimeout = timeoutMs
            val addr = InetAddress.getByName(server)
            val t0 = System.nanoTime()
            s.send(DatagramPacket(q, q.size, addr, 53))
            val buf = ByteArray(4096)
            while (true) {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val ms = (System.nanoTime() - t0) / 1e6
                try {
                    val (rc, recs) = parse(buf.copyOf(p.length), id)
                    return Answer(recs, rc, ms, server)
                } catch (_: IllegalArgumentException) {
                    // someone else's packet: keep waiting
                }
            }
        }
    }

    /** null when the server didn't answer in time. */
    fun tryQuery(server: String, name: String, type: Int, timeoutMs: Int = 2500): Answer? = try {
        query(server, name, type, timeoutMs)
    } catch (_: SocketTimeoutException) { null } catch (_: Exception) { null }

    /** 1.2.3.4 → 4.3.2.1.in-addr.arpa */
    fun ptrName(ip: String): String {
        val a = InetAddress.getByName(ip)
        if (a is java.net.Inet4Address) return ip.split('.').reversed().joinToString(".") + ".in-addr.arpa"
        val hex = a.address.joinToString("") { String.format("%02x", it) }
        return hex.reversed().toCharArray().joinToString(".") + ".ip6.arpa"
    }

    // ------------------------------------------------------------ NetBIOS (Windows PC names)

    fun netbiosQuery(): ByteArray {
        val o = ByteArrayOutputStream()
        val id = 0x5959
        o.write(id shr 8); o.write(id and 0xff)
        o.write(0); o.write(0)          // flags
        o.write(0); o.write(1)          // 1 question
        repeat(6) { o.write(0) }
        o.write(32)
        val name = ByteArray(16)
        name[0] = '*'.code.toByte()
        for (b in name) {
            val v = b.toInt() and 0xff
            o.write('A'.code + (v shr 4)); o.write('A'.code + (v and 0x0f))
        }
        o.write(0)
        o.write(0); o.write(0x21)       // NBSTAT
        o.write(0); o.write(1)          // IN
        return o.toByteArray()
    }

    /** The computer name in an NBSTAT reply. */
    fun parseNetbios(b: ByteArray): String? {
        if (b.size < 57) return null
        var i = 12
        // answer name (34 bytes) + type 2 + class 2 + ttl 4 + rdlength 2
        i += 34 + 2 + 2 + 4 + 2
        if (i >= b.size) return null
        val count = b[i].toInt() and 0xff
        i++
        for (k in 0 until count) {
            if (i + 18 > b.size) break
            val name = String(b, i, 15, Charsets.US_ASCII).trim()
            val suffix = b[i + 15].toInt() and 0xff
            val flags = u16(b, i + 16)
            val group = flags and 0x8000 != 0
            if (suffix == 0 && !group && name.isNotEmpty()) return name
            i += 18
        }
        return null
    }

    fun netbiosName(ip: String, timeoutMs: Int = 600): String? = try {
        DatagramSocket().use { s ->
            s.soTimeout = timeoutMs
            val q = netbiosQuery()
            s.send(DatagramPacket(q, q.size, InetAddress.getByName(ip), 137))
            val buf = ByteArray(1024)
            val p = DatagramPacket(buf, buf.size)
            s.receive(p)
            parseNetbios(buf.copyOf(p.length))
        }
    } catch (_: Exception) { null }
}
