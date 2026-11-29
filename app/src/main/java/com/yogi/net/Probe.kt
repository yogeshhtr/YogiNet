package com.yogi.net

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import kotlin.math.sqrt

/** Network tests: ping, TCP, traceroute, HTTP, TLS, whois, Wake-on-LAN, port scans. */
object Probe {

    // ------------------------------------------------------------ ping

    class PingStats(val sent: Int, val received: Int, val times: List<Double>) {
        val loss get() = if (sent == 0) 100.0 else 100.0 * (sent - received) / sent
        val avg get() = if (times.isEmpty()) -1.0 else times.average()
        val min get() = times.minOrNull() ?: -1.0
        val max get() = times.maxOrNull() ?: -1.0
        /** average change between one reply and the next */
        val jitter: Double get() = if (times.size < 2) 0.0 else (1 until times.size).map { Math.abs(times[it] - times[it - 1]) }.average()
        val sd: Double get() {
            if (times.size < 2) return 0.0
            val m = times.average()
            return sqrt(times.sumOf { (it - m) * (it - m) } / (times.size - 1))
        }
    }

    private val TIME = Regex("time[=<]\\s*([0-9.]+)\\s*ms")
    private val FROM = Regex("[Ff]rom\\s+([^\\s:]+)(?:\\s+\\(([^)]+)\\))?")

    /** "64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=23.4 ms" → 23.4 */
    fun parseTime(line: String): Double? = TIME.find(line)?.groupValues?.get(1)?.toDoubleOrNull()

    /** The address in a "From …" or "bytes from …" line (prefers the (ip) form). */
    fun parseFrom(line: String): String? {
        val m = FROM.find(line) ?: return null
        val inParens = m.groupValues.getOrNull(2)
        return (if (!inParens.isNullOrEmpty()) inParens else m.groupValues[1]).trimEnd(':')
    }

    fun parseTtl(line: String): Int? = Regex("ttl=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull()

    private fun pingBinary(): String? = listOf("/system/bin/ping", "/system/xbin/ping", "/bin/ping").firstOrNull { java.io.File(it).exists() }

    /**
     * Runs the system ping. [onLine] gets every output line as it arrives.
     * Falls back to timed TCP connections when ICMP ping isn't available.
     */
    fun ping(host: String, count: Int = 4, timeoutSec: Int = 2, intervalSec: Double = 0.5, size: Int = 56,
             stop: AtomicBoolean? = null, onLine: ((String) -> Unit)? = null): PingStats {
        val bin = if (host.contains(':')) null else pingBinary()
        if (bin != null) {
            try {
                val args = arrayListOf(bin, "-c", count.toString(), "-W", timeoutSec.toString(), "-s", size.toString())
                if (intervalSec >= 0.2) { args.add("-i"); args.add(intervalSec.toString()) }
                args.add(host)
                val p = ProcessBuilder(args).redirectErrorStream(true).start()
                val times = ArrayList<Double>()
                var received = 0
                BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                    while (true) {
                        if (stop?.get() == true) { p.destroy(); break }
                        val line = r.readLine() ?: break
                        if (line.isBlank()) continue
                        onLine?.invoke(line)
                        val t = parseTime(line)
                        if (t != null && line.contains("bytes from")) { times.add(t); received++ }
                    }
                }
                p.waitFor(2, TimeUnit.SECONDS)
                val exited = try { p.exitValue() } catch (_: Exception) { -1 }
                // exit 2 with no output usually means ping is not allowed: use TCP instead
                if (!(exited == 2 && received == 0 && times.isEmpty() && stop?.get() != true)) {
                    return PingStats(if (stop?.get() == true) received + 0 else count, received, times)
                }
            } catch (_: Exception) {}
        }
        onLine?.invoke("(ICMP ping not available — timing TCP connections instead)")
        val times = ArrayList<Double>()
        var sent = 0
        for (i in 0 until count) {
            if (stop?.get() == true) break
            sent++
            val r = tcpTime(host, 443, timeoutSec * 1000).let { if (it < 0) tcpTime(host, 80, timeoutSec * 1000) else it }
            if (r >= 0) { times.add(r); onLine?.invoke("reply from $host: tcp seq=${i + 1} time=${String.format(Locale.US, "%.1f", r)} ms") }
            else onLine?.invoke("no reply from $host: seq=${i + 1}")
            Thread.sleep((intervalSec * 1000).toLong().coerceAtLeast(100))
        }
        return PingStats(sent, times.size, times)
    }

    /** Time to open a TCP connection, in ms. A refused connection still proves the host is there. −1 = no answer. */
    fun tcpTime(host: String, port: Int, timeoutMs: Int): Double {
        val t0 = System.nanoTime()
        return try {
            Socket().use { s -> s.connect(InetSocketAddress(host, port), timeoutMs) }
            (System.nanoTime() - t0) / 1e6
        } catch (e: ConnectException) {
            val msg = e.message ?: ""
            if (msg.contains("ECONNREFUSED") || msg.contains("refused", true)) (System.nanoTime() - t0) / 1e6 else -1.0
        } catch (_: Exception) {
            -1.0
        }
    }

    /** true = port open (accepting), false = closed or filtered */
    fun portOpen(host: String, port: Int, timeoutMs: Int): Boolean = try {
        Socket().use { s -> s.connect(InetSocketAddress(host, port), timeoutMs) }
        true
    } catch (_: Exception) { false }

    // ------------------------------------------------------------ traceroute

    class Hop(val n: Int, val ip: String?, val ms: Double, val name: String?, val reached: Boolean)

    /** Follows the path hop by hop using ping's TTL. */
    fun traceroute(host: String, maxHops: Int = 30, stop: AtomicBoolean, onHop: (Hop) -> Unit) {
        val bin = pingBinary() ?: throw IllegalStateException("This phone has no ping tool, so traceroute can't run")
        val target = InetAddress.getByName(host).hostAddress
        for (ttl in 1..maxHops) {
            if (stop.get()) return
            var hopIp: String? = null
            var reached = false
            val t0 = System.nanoTime()
            try {
                val p = ProcessBuilder(bin, "-c", "1", "-W", "2", "-t", ttl.toString(), target).redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText()
                p.waitFor(3, TimeUnit.SECONDS)
                for (line in out.lines()) {
                    if (line.contains("bytes from")) { hopIp = parseFrom(line); reached = true; break }
                    if (line.contains("exceeded", true) || line.contains("unreachable", true)) { hopIp = parseFrom(line); break }
                }
            } catch (_: Exception) {}
            val ms = (System.nanoTime() - t0) / 1e6
            val name = hopIp?.let { ip -> try { InetAddress.getByName(ip).canonicalHostName.takeIf { it != ip } } catch (_: Exception) { null } }
            onHop(Hop(ttl, hopIp, if (hopIp == null) -1.0 else ms, name, reached))
            if (reached || hopIp == target) return
        }
    }

    // ------------------------------------------------------------ HTTP / TLS

    class HttpResult(
        val url: String, val code: Int, val message: String, val ms: Double, val headers: List<Pair<String, String>>,
        val redirects: List<String>, val cert: List<Pair<String, String>>, val bytes: Int
    )

    fun http(url0: String, timeoutMs: Int = 8000, follow: Int = 5): HttpResult {
        var url = if (url0.startsWith("http://") || url0.startsWith("https://")) url0 else "https://$url0"
        val redirects = ArrayList<String>()
        val t0 = System.nanoTime()
        for (k in 0..follow) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", "YogiNet/1.0")
            try {
                val code = c.responseCode
                if (code in 300..399 && k < follow) {
                    val loc = c.getHeaderField("Location")
                    if (loc != null) {
                        redirects.add("$code → $loc")
                        url = URL(URL(url), loc).toString()
                        continue
                    }
                }
                val ms = (System.nanoTime() - t0) / 1e6
                val headers = ArrayList<Pair<String, String>>()
                for ((key, vals) in c.headerFields) if (key != null) headers.add(key to vals.joinToString(", "))
                val cert = ArrayList<Pair<String, String>>()
                if (c is HttpsURLConnection) {
                    try {
                        cert.add("Cipher" to c.cipherSuite)
                        val x = c.serverCertificates.firstOrNull() as? X509Certificate
                        if (x != null) cert.addAll(certRows(x))
                    } catch (_: Exception) {}
                }
                var bytes = 0
                try {
                    val s = if (code >= 400) c.errorStream else c.inputStream
                    if (s != null) {
                        val buf = ByteArray(8192)
                        while (bytes < 2_000_000) { val n = s.read(buf); if (n < 0) break; bytes += n }
                        s.close()
                    }
                } catch (_: Exception) {}
                return HttpResult(url, code, c.responseMessage ?: "", ms, headers.sortedBy { it.first }, redirects, cert, bytes)
            } finally {
                c.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects")
    }

    fun certRows(x: X509Certificate): List<Pair<String, String>> {
        val f = SimpleDateFormat("d MMM yyyy", Locale.US)
        val days = (x.notAfter.time - System.currentTimeMillis()) / 86_400_000L
        val sans = try { x.subjectAlternativeNames?.mapNotNull { it.getOrNull(1)?.toString() }?.take(8)?.joinToString(", ") ?: "" } catch (_: Exception) { "" }
        return listOf(
            "Issued to" to cn(x.subjectX500Principal.name),
            "Issued by" to cn(x.issuerX500Principal.name),
            "Valid from" to f.format(x.notBefore),
            "Expires" to f.format(x.notAfter) + if (days < 0) "  (EXPIRED!)" else "  ($days days left)",
            "Also valid for" to sans.ifEmpty { "—" },
            "Signature" to x.sigAlgName
        )
    }

    private fun cn(dn: String): String = Regex("CN=([^,]+)").find(dn)?.groupValues?.get(1) ?: dn

    /** 204 = internet works · other code = sign-in page (captive portal) · null = no internet. */
    fun internetCheck(timeoutMs: Int = 5000): Pair<Int, Double>? = try {
        val t0 = System.nanoTime()
        val c = URL("http://connectivitycheck.gstatic.com/generate_204").openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.useCaches = false
        val code = c.responseCode
        c.disconnect()
        code to (System.nanoTime() - t0) / 1e6
    } catch (_: Exception) { null }

    fun httpsCheck(timeoutMs: Int = 6000): Double = try {
        val t0 = System.nanoTime()
        val c = URL("https://www.google.com/generate_204").openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        val code = c.responseCode
        c.disconnect()
        if (code in 200..399) (System.nanoTime() - t0) / 1e6 else -1.0
    } catch (_: Exception) { -1.0 }

    // ------------------------------------------------------------ whois

    private fun whoisRaw(server: String, q: String): String =
        Socket().use { s ->
            s.connect(InetSocketAddress(server, 43), 6000)
            s.soTimeout = 8000
            s.getOutputStream().write("$q\r\n".toByteArray())
            s.getInputStream().bufferedReader().readText()
        }

    /** Asks IANA which server knows, then asks that server. */
    fun whois(q0: String): String {
        val q = q0.trim().removePrefix("http://").removePrefix("https://").substringBefore('/')
        val iana = whoisRaw("whois.iana.org", q)
        val refer = Regex("(?im)^\\s*(refer|whois):\\s*(\\S+)").find(iana)?.groupValues?.get(2)
        if (refer.isNullOrBlank()) return iana
        val r = whoisRaw(refer, q)
        return "— from $refer —\n\n" + r.lines().filter { !it.startsWith("%") && !it.startsWith("#") }.joinToString("\n").trim()
    }

    // ------------------------------------------------------------ Wake-on-LAN

    fun parseMac(mac: String): ByteArray {
        val hex = mac.replace(Regex("[^0-9A-Fa-f]"), "")
        if (hex.length != 12) throw IllegalArgumentException("A MAC address has 12 hex digits, like AA:BB:CC:11:22:33")
        return ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun magicPacket(mac: ByteArray): ByteArray {
        val p = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) p[i] = 0xFF.toByte()
        for (k in 0 until 16) System.arraycopy(mac, 0, p, 6 + k * 6, 6)
        return p
    }

    fun wake(mac: String, broadcast: String) {
        val p = magicPacket(parseMac(mac))
        DatagramSocket().use { s ->
            s.broadcast = true
            for (addr in listOf(broadcast, "255.255.255.255").distinct()) for (port in intArrayOf(9, 7)) {
                s.send(DatagramPacket(p, p.size, InetAddress.getByName(addr), port))
            }
        }
    }

    // ------------------------------------------------------------ ports

    val SERVICES = linkedMapOf(
        20 to "FTP data", 21 to "FTP", 22 to "SSH", 23 to "Telnet (unsafe)", 25 to "SMTP mail", 53 to "DNS", 67 to "DHCP",
        80 to "Web (HTTP)", 110 to "POP3 mail", 123 to "NTP time", 135 to "Windows RPC", 139 to "Windows sharing (NetBIOS)",
        143 to "IMAP mail", 161 to "SNMP", 443 to "Web (HTTPS)", 445 to "Windows file sharing (SMB)", 465 to "SMTPS",
        515 to "Printer (LPD)", 548 to "Apple file sharing", 554 to "Camera stream (RTSP)", 587 to "Mail submit",
        631 to "Printer (IPP)", 993 to "IMAPS", 995 to "POP3S", 1080 to "SOCKS proxy", 1433 to "SQL Server", 1723 to "PPTP VPN",
        1883 to "MQTT (IoT)", 1900 to "UPnP", 2049 to "NFS", 3000 to "Dev web server", 3306 to "MySQL", 3389 to "Remote Desktop",
        5000 to "UPnP / Synology", 5001 to "Synology HTTPS", 5060 to "VoIP (SIP)", 5353 to "mDNS", 5432 to "PostgreSQL",
        5555 to "Android debug (ADB)", 5900 to "VNC remote", 6379 to "Redis", 7547 to "ISP remote management (TR-069)",
        8000 to "Web (alt)", 8008 to "Chromecast", 8009 to "Chromecast", 8080 to "Web proxy / admin", 8081 to "Web (alt)",
        8443 to "Web HTTPS (alt)", 8888 to "Web (alt)", 9000 to "Web (alt)", 9100 to "Printer (raw)", 27017 to "MongoDB",
        32400 to "Plex", 37777 to "Dahua camera", 49152 to "UPnP", 62078 to "Apple iPhone/iPad sync"
    )

    val RISKY = setOf(23, 135, 139, 445, 1433, 3306, 3389, 5555, 5900, 6379, 7547, 27017)

    /** Scans [ports] on [host] in parallel; [onOpen] is called for every open port. */
    fun scanPorts(host: String, ports: List<Int>, timeoutMs: Int, stop: AtomicBoolean, onProgress: (Int) -> Unit, onOpen: (Int) -> Unit) {
        val pool = Executors.newFixedThreadPool(48)
        var done = 0
        val lock = Any()
        val jobs = ports.map { port ->
            Callable {
                if (!stop.get() && portOpen(host, port, timeoutMs)) onOpen(port)
                synchronized(lock) { done++; if (done % 16 == 0 || done == ports.size) onProgress(done) }
            }
        }
        try {
            pool.invokeAll(jobs)
        } finally {
            pool.shutdownNow()
        }
    }

    /** "22, 80, 8000-8100" → list */
    fun parsePorts(s: String): List<Int> {
        val out = LinkedHashSet<Int>()
        for (part in s.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }) {
            if (part.contains('-')) {
                val (a, b) = part.split('-').map { it.trim().toInt() }
                for (p in minOf(a, b)..maxOf(a, b)) if (p in 1..65535) out.add(p)
            } else part.toIntOrNull()?.let { if (it in 1..65535) out.add(it) }
        }
        return out.toList()
    }

    fun stamp(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
}
