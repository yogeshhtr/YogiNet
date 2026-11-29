package com.yogi.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class NetTest {

    @Test fun subnet() {
        val s = Calcs.subnet("192.168.1.10/24")
        assertEquals("255.255.255.0", s.mask)
        assertEquals("192.168.1.0", s.network)
        assertEquals("192.168.1.255", s.broadcast)
        assertEquals("192.168.1.1", s.first)
        assertEquals("192.168.1.254", s.last)
        assertEquals(254L, s.hosts)
        assertTrue(s.private)
        val m = Calcs.subnet("10.0.0.5 255.255.252.0")
        assertEquals(22, m.prefix)
        assertEquals("10.0.3.255", m.broadcast)
        assertEquals("0.0.3.255", m.wildcard)
        assertEquals(2L, Calcs.subnet("1.2.3.4/31").hosts)
        assertEquals("11111111.11111111.11111111.00000000", s.binaryMask)
        assertTrue(Calcs.sameSubnet("192.168.1.5", "192.168.1.1", 24))
        assertTrue(!Calcs.sameSubnet("192.168.2.5", "192.168.1.1", 24))
        try { Calcs.maskToPrefix("255.0.255.0"); throw AssertionError("bad mask accepted") } catch (_: IllegalArgumentException) {}
        assertTrue(!Calcs.validIp("256.1.1.1"))
    }

    @Test fun lanHosts() {
        val h = Lan.hosts("192.168.1.50", 24)
        assertEquals(254, h.size)
        assertEquals("192.168.1.1", h.first())
        assertEquals("192.168.1.254", h.last())
        assertEquals(1024, Lan.hosts("10.0.5.5", 16).size)
        assertEquals("10.1.2.3", Lan.intToIp(Lan.ipToInt("10.1.2.3")))
    }

    @Test fun pingParsing() {
        assertEquals(23.4, Probe.parseTime("64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=23.4 ms")!!, 1e-9)
        assertEquals(0.5, Probe.parseTime("64 bytes from 1.1.1.1: icmp_seq=1 ttl=58 time<0.5 ms")!!, 1e-9)
        assertNull(Probe.parseTime("Request timeout for icmp_seq 1"))
        assertEquals("192.168.1.1", Probe.parseFrom("From 192.168.1.1: icmp_seq=1 Time to live exceeded"))
        assertEquals("10.0.0.1", Probe.parseFrom("From router.lan (10.0.0.1) icmp_seq=1 Time to live exceeded"))
        assertEquals("142.250.1.1", Probe.parseFrom("64 bytes from 142.250.1.1: icmp_seq=1 ttl=117 time=30 ms"))
        assertEquals(117, Probe.parseTtl("64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=23.4 ms"))
        val st = Probe.PingStats(4, 3, listOf(10.0, 20.0, 30.0))
        assertEquals(25.0, st.loss, 1e-9)
        assertEquals(20.0, st.avg, 1e-9)
        assertEquals(10.0, st.jitter, 1e-9)
    }

    @Test fun ports() {
        assertEquals(listOf(22, 80, 8000, 8001, 8002), Probe.parsePorts("22, 80, 8000-8002"))
        assertEquals(listOf(443), Probe.parsePorts("443, 70000"))
    }

    @Test fun dnsRoundTrip() {
        val q = Dns.buildQuery(0x1234, "example.com", 1)
        assertEquals(0x12, q[0].toInt() and 0xff)
        // build a reply: header + question + one compressed A answer
        val o = ByteArrayOutputStream()
        o.write(q, 0, 2)
        o.write(byteArrayOf(0x81.toByte(), 0x80.toByte(), 0, 1, 0, 2, 0, 0, 0, 0))
        o.write(q, 12, q.size - 12)
        // answer 1: CNAME www → pointer to question name at 12
        o.write(byteArrayOf(0xC0.toByte(), 12, 0, 5, 0, 1, 0, 0, 0x0E, 0x10))
        val target = byteArrayOf(3, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(), 0xC0.toByte(), 12)
        o.write(byteArrayOf(0, target.size.toByte()))
        o.write(target)
        // answer 2: A 93.184.216.34
        o.write(byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 93, 184.toByte(), 216.toByte(), 34))
        val (rc, recs) = Dns.parse(o.toByteArray(), 0x1234)
        assertEquals(0, rc)
        assertEquals(2, recs.size)
        assertEquals("CNAME", recs[0].type)
        assertEquals("www.example.com", recs[0].data)
        assertEquals(3600L, recs[0].ttl)
        assertEquals("93.184.216.34", recs[1].data)
        assertEquals("example.com", recs[1].name)
        assertEquals("4.3.2.1.in-addr.arpa", Dns.ptrName("1.2.3.4"))
    }

    @Test fun netbios() {
        val q = Dns.netbiosQuery()
        assertEquals(50, q.size)
        assertEquals('C'.code, q[13].toInt())   // '*' = 0x2A → "CK"
        assertEquals('K'.code, q[14].toInt())
        // fake reply with one name "DESKTOP-PC"
        val r = ByteArray(12 + 34 + 10 + 1 + 18 + 46)
        r[12 + 34 + 10] = 1
        val name = "DESKTOP-PC".padEnd(15).toByteArray()
        System.arraycopy(name, 0, r, 12 + 34 + 10 + 1, 15)
        assertEquals("DESKTOP-PC", Dns.parseNetbios(r))
    }

    @Test fun wifi() {
        assertEquals(6, NetInfo.channel(2437))
        assertEquals(14, NetInfo.channel(2484))
        assertEquals(36, NetInfo.channel(5180))
        assertEquals(149, NetInfo.channel(5745))
        assertEquals("5 GHz", NetInfo.band(5180))
        assertEquals("WPA3/WPA2 Personal", NetInfo.securityFromCaps("[WPA2-PSK-CCMP][RSN-SAE-CCMP][ESS]"))
        assertEquals("WPA2 Personal", NetInfo.securityFromCaps("[WPA2-PSK-CCMP][ESS]"))
        assertEquals("Open (no password)", NetInfo.securityFromCaps("[ESS]"))
        assertEquals("WEP (unsafe!)", NetInfo.securityFromCaps("[WEP][ESS]"))
        assertEquals("192.168.1.1", NetInfo.intIp(0x0101A8C0))
        assertEquals(100, quality(-40))
        assertEquals(0, quality(-100))
    }

    @Test fun passwords() {
        assertEquals(0, Calcs.strength("password").score)
        assertEquals(0, Calcs.strength("12345678").score)
        assertTrue(Calcs.strength("Tr7#kQ9!mZ2@vX4p").score >= 3)
        val g = Calcs.generate(16)
        assertEquals(16, g.length)
        assertTrue(g.any { it.isUpperCase() } && g.any { it.isLowerCase() } && g.any { it.isDigit() })
        assertTrue(g.none { it in "0O1lI" })
        assertTrue(Calcs.passphrase().split('-').size == 5)
        assertEquals("WIFI:T:WPA;S:My\\;Net;P:pa\\:ss;;", Calcs.wifiQrText("My;Net", "pa:ss", "WPA", false))
        assertEquals("WIFI:T:nopass;S:Cafe;;", Calcs.wifiQrText("Cafe", "", "Open", false))
    }

    @Test fun wakeOnLan() {
        val mac = Probe.parseMac("AA:BB:CC:11:22:33")
        assertArrayEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0x11, 0x22, 0x33), mac)
        val p = Probe.magicPacket(mac)
        assertEquals(102, p.size)
        assertEquals(0xFF.toByte(), p[5])
        assertEquals(0xAA.toByte(), p[6])
        assertEquals(0x33.toByte(), p[101])
    }

    @Test fun deviceGuess() {
        val d = Device("192.168.1.20", 3.0)
        d.ports.add(62078)
        assertTrue(d.kind().contains("iPhone"))
        val p = Device("192.168.1.30", 3.0)
        p.ports.add(9100)
        assertTrue(p.kind().contains("Printer"))
    }
}
