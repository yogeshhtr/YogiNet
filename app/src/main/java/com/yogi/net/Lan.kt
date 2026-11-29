package com.yogi.net

import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** A device found on the local network. */
class Device(val ip: String, val ms: Double) {
    var name: String? = null
    var netbios: String? = null
    val ports = ArrayList<Int>()
    var isGateway = false
    var isMe = false

    /** A guess from the open ports. */
    fun kind(): String = when {
        isMe -> "📱 This phone"
        isGateway -> "🛜 Router / gateway"
        62078 in ports -> "🍎 iPhone / iPad"
        8008 in ports || 8009 in ports -> "📺 Chromecast / Google TV"
        9100 in ports || 631 in ports || 515 in ports -> "🖨️ Printer"
        554 in ports || 37777 in ports -> "📷 IP camera"
        3389 in ports || 445 in ports || 139 in ports || 135 in ports || netbios != null -> "💻 Windows PC"
        548 in ports -> "🖥️ Mac"
        5000 in ports || 5001 in ports -> "🗄️ NAS / server"
        22 in ports -> "🐧 Linux / server"
        5555 in ports -> "🤖 Android (debug on)"
        1883 in ports -> "💡 Smart-home device"
        80 in ports || 443 in ports || 8080 in ports -> "🌐 Device with a web page"
        else -> "❔ Device"
    }

    fun title(): String = netbios ?: name ?: ip
}

object Lan {
    private val ALIVE_PORTS = intArrayOf(80, 443, 62078, 445, 22, 8080, 139, 554, 8008, 5000, 53, 9100)
    private val DETAIL_PORTS = intArrayOf(21, 22, 23, 53, 80, 135, 139, 443, 445, 515, 548, 554, 631, 1883, 3389, 5000, 5001, 5555,
        5900, 7547, 8008, 8009, 8080, 8443, 9100, 32400, 37777, 62078)

    fun ipToInt(ip: String): Long {
        val p = ip.split('.').map { it.toLong() }
        return (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
    }

    fun intToIp(v: Long): String = "${v shr 24 and 255}.${v shr 16 and 255}.${v shr 8 and 255}.${v and 255}"

    /** Host addresses of the subnet, at most [max] around our own address. */
    fun hosts(ip: String, prefix: Int, max: Int = 1024): List<String> {
        val p = prefix.coerceIn(8, 30)
        val mask = (0xFFFFFFFFL shl (32 - p)) and 0xFFFFFFFFL
        val net = ipToInt(ip) and mask
        val bcast = net or (mask.inv() and 0xFFFFFFFFL)
        val first = net + 1
        val last = bcast - 1
        val me = ipToInt(ip)
        val lo = maxOf(first, me - max / 2)
        val hi = minOf(last, lo + max - 1)
        return (lo..hi).map { intToIp(it) }
    }

    /** Is anybody at [ip]? ICMP if allowed, else TCP (a refused connection still means yes). */
    fun alive(ip: String, timeoutMs: Int): Double {
        val t0 = System.nanoTime()
        try {
            if (InetAddress.getByName(ip).isReachable(timeoutMs)) return (System.nanoTime() - t0) / 1e6
        } catch (_: Exception) {}
        for (port in ALIVE_PORTS) {
            val t = Probe.tcpTime(ip, port, 180)
            if (t >= 0) return t
        }
        return -1.0
    }

    /**
     * Sweeps the network. [onFound] runs for each device as soon as it is identified;
     * [onProgress] gets (checked, total).
     */
    fun scan(myIp: String, prefix: Int, gateway: String?, stop: AtomicBoolean,
             onProgress: (Int, Int) -> Unit, onFound: (Device) -> Unit) {
        val list = hosts(myIp, prefix)
        val pool = Executors.newFixedThreadPool(64)
        val done = AtomicInteger()
        try {
            val jobs = list.map { ip ->
                Callable {
                    if (!stop.get()) {
                        val t = if (ip == myIp) 0.0 else alive(ip, 350)
                        if (t >= 0) {
                            val d = Device(ip, t)
                            d.isMe = ip == myIp
                            d.isGateway = ip == gateway
                            if (!d.isMe) {
                                for (port in DETAIL_PORTS) if (!stop.get() && Probe.portOpen(ip, port, 250)) d.ports.add(port)
                                d.netbios = Dns.netbiosName(ip)
                                d.name = reverseName(ip, gateway)
                            }
                            onFound(d)
                        }
                    }
                    val n = done.incrementAndGet()
                    if (n % 8 == 0 || n == list.size) onProgress(n, list.size)
                }
            }
            pool.invokeAll(jobs)
        } finally {
            pool.shutdownNow()
        }
    }

    /** Name from the router's DNS (many routers know their DHCP clients), else the system resolver. */
    private fun reverseName(ip: String, gateway: String?): String? {
        if (gateway != null) {
            Dns.tryQuery(gateway, Dns.ptrName(ip), 12, 700)?.records?.firstOrNull { it.type == "PTR" }?.let { return it.data }
        }
        return try {
            val n = InetAddress.getByName(ip).canonicalHostName
            if (n == ip) null else n
        } catch (_: Exception) { null }
    }
}
