package com.yogi.net

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** The toolbox: ping, traceroute, DNS, LAN scan, ports, website, whois, Wake-on-LAN, subnet, password, more. */
class ToolsTab(private val a: MainActivity) {
    private val stop = AtomicBoolean(false)

    private class Tool(val icon: String, val name: String, val sub: String, val open: () -> Unit)

    fun build(): View {
        val (sv, col) = a.page()
        col.addView(a.header("Tools", "A full network toolbox"))
        val tools = listOf(
            Tool("📍", "Ping", "reply time & loss") { ping() },
            Tool("🗺️", "Traceroute", "every hop on the way") { trace() },
            Tool("🏠", "Devices on my Wi-Fi", "who's connected") { lan() },
            Tool("🔎", "DNS lookup", "A, AAAA, MX, TXT…") { dnsLookup() },
            Tool("🏁", "DNS speed test", "find the fastest DNS") { dnsBench() },
            Tool("🚪", "Port scanner", "open services") { ports() },
            Tool("🌐", "Website check", "status, headers, SSL") { website() },
            Tool("🔑", "Wi-Fi password", "view, QR, strength") { password() },
            Tool("🛜", "Router page", "open router settings") { router() },
            Tool("🧮", "Subnet calculator", "mask, range, hosts") { subnet() },
            Tool("🌍", "IP lookup", "where is an IP?") { ipLookup() },
            Tool("📇", "Whois", "who owns a domain") { whois() },
            Tool("⏰", "Wake-on-LAN", "switch on a PC") { wol() },
            Tool("📜", "Connection log", "drops & reconnects") { events() }
        )
        var row: LinearLayout? = null
        tools.forEachIndexed { i, t ->
            if (i % 2 == 0) row = a.hbox().also { it.setPadding(a.dp(10), 0, a.dp(10), 0); col.addView(it) }
            val c = a.vbox()
            c.background = a.ripple(C.CARD, 20f)
            c.setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14))
            c.addView(a.label(t.icon, 24f))
            c.addView(a.label(t.name, 16f, C.TEXT, true))
            c.addView(a.label(t.sub, 12f, C.SUB))
            c.setOnClickListener { c.tick(); t.open() }
            row!!.addView(c, LinearLayout.LayoutParams(0, WRAP, 1f).also { it.setMargins(a.dp(4), a.dp(4), a.dp(4), a.dp(4)) })
        }
        return sv
    }

    // ------------------------------------------------------------ frame

    private fun page(title: String, desc: String): Pair<ScrollView, LinearLayout> {
        val (sv, col) = a.page()
        val head = a.hbox()
        head.setPadding(a.dp(10), a.dp(10), a.dp(10), 0)
        val bk = a.label("←", 24f, C.ACCENT, true)
        bk.setPadding(a.dp(10), a.dp(2), a.dp(14), a.dp(2))
        bk.background = a.ripple(0x00000000, 12f)
        bk.setOnClickListener { stop.set(true); a.show(3) }
        head.addView(bk)
        head.addView(a.label(title, 22f, C.TEXT, true).lin(0, WRAP, 1f))
        col.addView(head)
        if (desc.isNotEmpty()) col.addView(a.note(desc))
        stop.set(false)
        a.openSub(sv) { stop.set(true); a.show(3) }
        a.onLeave = { stop.set(true) }
        return sv to col
    }

    private fun field(col: LinearLayout, hint: String, key: String, def: String, number: Boolean = false): EditText {
        val e = a.input(hint, number, Store.str(key, def))
        e.inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        e.setSingleLine(true)
        val wrap = a.vbox()
        wrap.setPadding(a.dp(16), 0, a.dp(16), 0)
        wrap.addView(a.fieldLabel(hint))
        wrap.addView(e)
        col.addView(wrap)
        return e
    }

    private fun EditText.v(key: String): String {
        val s = text.toString().trim()
        Store.setStr(key, s)
        return s
    }

    /** A Start/Stop button that runs [work] off the main thread. */
    private fun runner(col: LinearLayout, label: String, work: () -> Unit): TextView {
        val b = a.pill(label) {}
        var busy = false
        b.setOnClickListener {
            if (busy) { stop.set(true); return@setOnClickListener }
            busy = true
            stop.set(false)
            b.text = "■  Stop"
            Work.bg {
                try { work() } catch (e: Exception) {
                    Work.ui { a.toast(e.message ?: e.javaClass.simpleName) }
                } finally {
                    Work.ui { busy = false; b.text = label }
                }
            }
        }
        col.addView(b.lin(l = a.dp(16), t = a.dp(10), r = a.dp(16), b = a.dp(6)))
        return b
    }

    /** Output box; the caller adds `log.parent` to the page where it wants it. */
    @Suppress("UNUSED_PARAMETER")
    private fun logBox(col: LinearLayout): TextView {
        val c = a.card(0x33000000)
        val t = a.mono("", 12f)
        c.addView(t)
        return t
    }

    private fun append(t: TextView, s: String) = Work.ui {
        t.append(if (t.text.isEmpty()) s else "\n$s")
        if (t.lineCount > 400) t.text = t.text.toString().lines().takeLast(300).joinToString("\n")
    }

    private fun host(s: String) = s.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(' ')

    // ------------------------------------------------------------ ping

    private fun ping() {
        val (_, col) = page("📍 Ping", "Sends small packets and times the replies. Try your router, 1.1.1.1 or google.com.")
        val h = field(col, "Host or IP", "t_ping", NetInfo.snapshot(a).gateway ?: "1.1.1.1")
        val n = field(col, "How many", "t_ping_n", "10", true)
        val quick = a.hbox()
        quick.setPadding(a.dp(14), a.dp(4), a.dp(14), 0)
        for (q in listOfNotNull(NetInfo.snapshot(a).gateway, "1.1.1.1", "8.8.8.8", "google.com", "facebook.com")) {
            quick.addView(a.chip(q, false) { h.setText(q) })
        }
        col.addView(a.hscroll(quick))
        val sum = a.vbox()
        val log = logBox(col)
        runner(col, "▶  Start ping") {
            val target = host(h.v("t_ping"))
            val count = (n.v("t_ping_n").toIntOrNull() ?: 10).coerceIn(1, 1000)
            Work.ui { log.text = ""; sum.removeAllViews() }
            append(log, "PING $target")
            val st = Probe.ping(target, count, 2, 0.5, stop = stop) { line -> append(log, line) }
            Work.ui {
                sum.addView(a.infoCard("Result", listOf(
                    "Sent / received" to "${st.sent} / ${st.received}",
                    "Packet loss" to "${String.format(Locale.US, "%.0f", st.loss)} %",
                    "Average" to ms(st.avg),
                    "Fastest / slowest" to "${ms(st.min)} / ${ms(st.max)}",
                    "Jitter" to ms(st.jitter),
                    "Verdict" to when {
                        st.received == 0 -> "❌ No reply (host down, or it blocks ping)"
                        st.loss > 5 || st.avg > 150 -> "⚠️ Poor for calls and games"
                        st.avg > 60 -> "🙂 OK for browsing and video"
                        else -> "✅ Excellent"
                    }
                ), "📊"))
            }
        }
        col.addView(sum)
        col.addView(log.parent as View)
    }

    // ------------------------------------------------------------ traceroute

    private fun trace() {
        val (_, col) = page("🗺️ Traceroute", "Shows each router your data passes through. * means that hop doesn't answer (common, not an error).")
        val h = field(col, "Host or IP", "t_trace", "google.com")
        val log = logBox(col)
        runner(col, "▶  Start traceroute") {
            val target = host(h.v("t_trace"))
            Work.ui { log.text = "" }
            append(log, "Route to $target")
            var last = -1.0
            Probe.traceroute(target, 30, stop) { hop ->
                val jump = if (hop.ms > 0 && last > 0 && hop.ms - last > 80) "   ⚠️ +${ms(hop.ms - last)}" else ""
                append(log, String.format(Locale.US, "%2d  %-16s %8s  %s%s", hop.n, hop.ip ?: "*", if (hop.ms > 0) ms(hop.ms) else "", hop.name ?: "", jump))
                if (hop.ms > 0) last = hop.ms
                if (hop.reached) append(log, "✅ Reached $target in ${hop.n} hops")
            }
        }
        col.addView(log.parent as View)
    }

    // ------------------------------------------------------------ LAN devices

    private fun lan() {
        val (_, col) = page("🏠 Devices on my Wi-Fi", "Finds phones, PCs, TVs, cameras and printers on your network. Android hides other devices' MAC addresses from apps, so devices are named from their open services and network names.")
        val s = NetInfo.snapshot(a)
        val ip = s.ip
        if (ip == null || s.type == "Mobile data") {
            col.addView(a.errorCard("Join a Wi-Fi network first."))
            return
        }
        val info = a.note("Your phone: $ip/${s.prefix} · router ${s.gateway ?: "?"}")
        col.addView(info)
        val prog = a.label("", 14f, C.ACCENT2, true)
        prog.setPadding(a.dp(22), 0, a.dp(22), 0)
        val list = a.vbox()
        val found = ArrayList<Device>()
        runner(col, "▶  Scan my network") {
            found.clear()
            Work.ui { list.removeAllViews(); prog.text = "Starting…" }
            Lan.scan(ip, s.prefix, s.gateway, stop, { done, total ->
                Work.ui { prog.text = "Checked $done of $total · found ${found.size}" }
            }) { d ->
                synchronized(found) { found.add(d) }
                Work.ui {
                    list.removeAllViews()
                    val sorted = synchronized(found) { found.sortedBy { Lan.ipToInt(it.ip) } }
                    for (x in sorted) list.addView(deviceCard(x))
                }
            }
            Work.ui { prog.text = "✅ Done: ${found.size} devices" }
            Store.push("lan", "${now()}|${found.size}", 20)
        }
        col.addView(prog)
        col.addView(list)
    }

    private fun deviceCard(d: Device): View {
        val c = a.card(if (d.isMe || d.isGateway) 0x332EE6A6 else C.CARD)
        val top = a.hbox()
        top.addView(a.label(d.kind(), 14f, C.ACCENT, true).lin(0, WRAP, 1f))
        top.addView(a.label(if (d.isMe) "" else ms(d.ms), 12f, C.SUB))
        c.addView(top)
        c.addView(a.label(d.title(), 16f, C.TEXT, true))
        val extra = ArrayList<String>()
        if (d.title() != d.ip) extra.add(d.ip)
        if (d.netbios != null && d.name != null) extra.add(d.name!!)
        if (d.ports.isNotEmpty()) extra.add("open: " + d.ports.joinToString(", ") { "$it ${Probe.SERVICES[it]?.let { s -> "($s)" } ?: ""}".trim() })
        if (extra.isNotEmpty()) c.addView(a.label(extra.joinToString("\n"), 12f, C.SUB))
        val risky = d.ports.filter { it in Probe.RISKY }
        if (risky.isNotEmpty() && !d.isMe) c.addView(a.label("⚠️ Exposed: " + risky.joinToString(", ") { Probe.SERVICES[it] ?: it.toString() }, 12f, C.ORANGE))
        if (80 in d.ports || 443 in d.ports || 8080 in d.ports) {
            c.setOnClickListener {
                val url = if (443 in d.ports && 80 !in d.ports) "https://${d.ip}" else if (8080 in d.ports && 80 !in d.ports) "http://${d.ip}:8080" else "http://${d.ip}"
                openUrl(url)
            }
        }
        c.setOnLongClickListener { a.copy(d.ip); true }
        return c
    }

    private fun openUrl(u: String) {
        try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: Exception) { a.toast("No browser found") }
    }

    // ------------------------------------------------------------ DNS

    private fun dnsLookup() {
        val (_, col) = page("🔎 DNS lookup", "Asks a DNS server directly. Choose a record type and a server.")
        val h = field(col, "Domain (or IP for reverse lookup)", "t_dns", "google.com")
        var type = Store.str("t_dns_type", "A")
        var server = Store.str("t_dns_srv", "system")
        val types = a.hbox()
        types.setPadding(a.dp(14), a.dp(4), a.dp(14), 0)
        fun drawTypes() {
            types.removeAllViews()
            for (t in Dns.TYPES.keys + "ALL") types.addView(a.chip(t, t == type) { type = t; Store.setStr("t_dns_type", t); drawTypes() })
        }
        drawTypes()
        col.addView(a.hscroll(types))
        val sys = NetInfo.snapshot(a).dns.firstOrNull { !it.contains(':') } ?: "1.1.1.1"
        val servers = listOf("system" to "Your DNS ($sys)", "1.1.1.1" to "Cloudflare", "8.8.8.8" to "Google", "9.9.9.9" to "Quad9", "208.67.222.222" to "OpenDNS")
        val srvRow = a.hbox()
        srvRow.setPadding(a.dp(14), 0, a.dp(14), 0)
        fun drawSrv() {
            srvRow.removeAllViews()
            for ((k, n) in servers) srvRow.addView(a.chip(n, k == server) { server = k; Store.setStr("t_dns_srv", k); drawSrv() })
        }
        drawSrv()
        col.addView(a.hscroll(srvRow))
        val out = a.vbox()
        runner(col, "▶  Look up") {
            var name = host(h.v("t_dns"))
            val srv = if (server == "system") sys else server
            var types2 = if (type == "ALL") listOf("A", "AAAA", "CNAME", "MX", "NS", "TXT", "SOA", "CAA") else listOf(type)
            if (Calcs.validIp(name) || name.contains(':')) { name = Dns.ptrName(name); types2 = listOf("PTR") }
            Work.ui { out.removeAllViews() }
            for (t in types2) {
                if (stop.get()) break
                val ans = Dns.tryQuery(srv, name, Dns.TYPES[t]!!, 3000)
                Work.ui {
                    val rows = when {
                        ans == null -> listOf("Result" to "No reply from $srv")
                        !ans.ok -> listOf("Result" to ans.rcodeText, "Time" to ms(ans.ms))
                        ans.records.isEmpty() -> listOf("Result" to "No $t records", "Time" to ms(ans.ms))
                        else -> ans.records.map { r -> "${r.type} · TTL ${r.ttl}s" to r.data } + listOf("Answered by" to "$srv in ${ms(ans.ms)}")
                    }
                    out.addView(a.infoCard("$t records for $name", rows))
                }
            }
        }
        col.addView(out)
    }

    private fun dnsBench() {
        val (_, col) = page("🏁 DNS speed test", "Every website visit starts with a DNS lookup. A faster DNS makes pages start loading sooner.")
        val out = a.vbox()
        runner(col, "▶  Test DNS servers") {
            val sysList = NetInfo.snapshot(a).dns.filter { !it.contains(':') }
            val servers = sysList.map { it to "Your network ($it)" } + listOf(
                "1.1.1.1" to "Cloudflare", "8.8.8.8" to "Google", "9.9.9.9" to "Quad9 (blocks malware)",
                "208.67.222.222" to "OpenDNS", "94.140.14.14" to "AdGuard (blocks ads)", "1.1.1.3" to "Cloudflare Family"
            )
            val names = listOf("google.com", "facebook.com", "youtube.com", "wikipedia.org", "nepal.gov.np", "daraz.com.np")
            Work.ui { out.removeAllViews(); out.addView(a.note("Testing ${servers.size} servers × ${names.size} sites…")) }
            val results = ArrayList<Triple<String, String, Double>>()
            for ((srv, label) in servers) {
                if (stop.get()) break
                val times = names.mapNotNull { n -> Dns.tryQuery(srv, n, 1, 2000)?.takeIf { it.ok }?.ms }
                val avg = if (times.size < names.size / 2) -1.0 else times.sorted()[times.size / 2]
                results.add(Triple(srv, label, avg))
            }
            Work.ui {
                out.removeAllViews()
                val ok = results.filter { it.third >= 0 }.sortedBy { it.third }
                val c = a.card(C.CARD2)
                c.addView(a.label("Fastest first (median reply)", 13f, C.SUB, true))
                val max = ok.maxOfOrNull { it.third } ?: 1.0
                for ((i, r) in ok.withIndex()) {
                    c.addView(a.resultRow((if (i == 0) "🏆 " else "") + r.second, ms(r.third), if (i == 0) C.GREEN else C.TEXT))
                    c.addView(a.bar((r.third / max).toFloat(), if (i == 0) C.GREEN else C.ACCENT2, 6))
                }
                for (r in results.filter { it.third < 0 }) c.addView(a.resultRow(r.second, "no reply", C.RED))
                out.addView(c)
                ok.firstOrNull()?.let { best ->
                    val host = when (best.first) {
                        "1.1.1.1", "1.1.1.3" -> "one.one.one.one"
                        "8.8.8.8" -> "dns.google"
                        "9.9.9.9" -> "dns.quad9.net"
                        "94.140.14.14" -> "dns.adguard-dns.com"
                        else -> null
                    }
                    if (host != null) {
                        val tip = a.card(0x332EE6A6)
                        tip.addView(a.label("💡 Use ${best.second} on this phone", 15f, C.TEXT, true))
                        tip.addView(a.label("Settings → Network → Private DNS → Private DNS provider hostname → $host", 13f, C.SUB))
                        tip.addView(a.label("Tap to copy \"$host\" and open settings", 12f, C.ACCENT))
                        tip.setOnClickListener {
                            a.copy(host)
                            try { a.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) } catch (_: Exception) {}
                        }
                        out.addView(tip)
                    }
                }
            }
        }
        col.addView(out)
    }

    // ------------------------------------------------------------ ports

    private fun ports() {
        val (_, col) = page("🚪 Port scanner", "Checks which services a device offers. Only scan your own devices or ones you have permission to test.")
        val h = field(col, "Host or IP", "t_port", NetInfo.snapshot(a).gateway ?: "192.168.1.1")
        val p = field(col, "Ports (e.g. 1-1024, 8080)", "t_port_list", "common")
        val chips = a.hbox()
        chips.setPadding(a.dp(14), a.dp(4), a.dp(14), 0)
        chips.addView(a.chip("Common", false) { p.setText("common") })
        chips.addView(a.chip("1–1024", false) { p.setText("1-1024") })
        chips.addView(a.chip("All 65535", false) { p.setText("1-65535") })
        col.addView(a.hscroll(chips))
        val prog = a.label("", 14f, C.ACCENT2, true)
        prog.setPadding(a.dp(22), 0, a.dp(22), 0)
        val out = a.vbox()
        runner(col, "▶  Scan ports") {
            val target = host(h.v("t_port"))
            val spec = p.v("t_port_list")
            val list = if (spec.equals("common", true) || spec.isEmpty()) Probe.SERVICES.keys.toList() else Probe.parsePorts(spec)
            if (list.isEmpty()) throw IllegalArgumentException("No valid ports")
            val open = ArrayList<Int>()
            Work.ui { out.removeAllViews(); prog.text = "Scanning ${list.size} ports…" }
            val t0 = System.currentTimeMillis()
            Probe.scanPorts(target, list, if (list.size > 2000) 300 else 600, stop, { n ->
                Work.ui { prog.text = "Checked $n of ${list.size} · open: ${synchronized(open) { open.size }}" }
            }) { port -> synchronized(open) { open.add(port) } }
            val sorted = synchronized(open) { open.sorted() }
            Work.ui {
                prog.text = "✅ ${sorted.size} open of ${list.size} in ${(System.currentTimeMillis() - t0) / 1000.0} s"
                if (sorted.isEmpty()) out.addView(a.note("No open ports found (closed or filtered by a firewall)."))
                else out.addView(a.infoCard("Open ports on $target", sorted.map { port ->
                    "$port" to ((Probe.SERVICES[port] ?: "unknown") + if (port in Probe.RISKY) "  ⚠️" else "")
                }, "🚪"))
                if (sorted.any { it in Probe.RISKY }) out.addView(a.note("⚠️ marks services that are risky to leave open, especially to the internet (Telnet, SMB, RDP, ADB, databases, TR-069)."))
            }
        }
        col.addView(prog)
        col.addView(out)
    }

    // ------------------------------------------------------------ website

    private fun website() {
        val (_, col) = page("🌐 Website check", "Is a site up? Shows the status code, response time, redirects, server headers and the SSL certificate.")
        val h = field(col, "Website", "t_web", "https://www.google.com")
        val out = a.vbox()
        runner(col, "▶  Check") {
            val u = h.v("t_web")
            Work.ui { out.removeAllViews(); out.addView(a.note("Connecting…")) }
            val r = try { Probe.http(u) } catch (e: Exception) {
                Work.ui { out.removeAllViews(); out.addView(a.errorCard("Can't connect: ${e.message ?: e.javaClass.simpleName}")) }
                return@runner
            }
            Work.ui {
                out.removeAllViews()
                val ok = r.code in 200..399
                out.addView(a.infoCard(if (ok) "✅ Site is up" else "⚠️ Site answered with an error", listOf(
                    "Status" to "${r.code} ${r.message}",
                    "Response time" to ms(r.ms),
                    "Final address" to r.url,
                    "Page size" to bytesText(r.bytes.toDouble()) + if (r.bytes >= 2_000_000) "+" else "",
                    "Redirects" to (r.redirects.joinToString("\n").ifEmpty { "none" })
                )))
                if (r.cert.isNotEmpty()) out.addView(a.infoCard("🔒 SSL certificate", r.cert))
                else if (r.url.startsWith("http://")) out.addView(a.errorCard("Not encrypted (HTTP). Don't type passwords on this site."))
                val keep = setOf("Server", "Content-Type", "Cache-Control", "Strict-Transport-Security", "Content-Security-Policy", "X-Frame-Options",
                    "CF-RAY", "Via", "X-Powered-By", "Set-Cookie", "Date", "Alt-Svc")
                out.addView(a.infoCard("Headers", r.headers.filter { it.first in keep }.map { it.first to it.second.take(180) }))
            }
        }
        col.addView(out)
    }

    // ------------------------------------------------------------ Wi-Fi password

    private fun password() {
        val (_, col) = page("🔑 Wi-Fi password", "")
        val s = NetInfo.snapshot(a)

        val how = a.card(C.CARD2)
        how.addView(a.label("👁️ See the saved password", 16f, C.ACCENT, true))
        how.addView(a.label(
            "Since Android 10, apps are not allowed to read saved Wi-Fi passwords (only rooted phones can). " +
                "But Android itself will show it to you:\n\n" +
                "1. Tap the button below.\n2. Tap your network (${s.wifi?.ssid ?: "the one you're on"}) or the ⚙️ next to it.\n" +
                "3. Tap \"Share\" (or the QR icon) and confirm with your fingerprint/PIN.\n" +
                "4. The password is printed under the QR code.", 14f, C.TEXT))
        how.addView(a.pill("Open Wi-Fi settings") {
            try { a.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Exception) { a.toast("Can't open settings") }
        }.lin(t = a.dp(10)))
        how.addView(a.label("Forgot it and Android can't share it? It's printed on the router's sticker, or set a new one on the router page (Tools → Router page).", 12f, C.SUB).lin(t = a.dp(8)))
        col.addView(how)

        // QR maker
        col.addView(a.section("SHARE BY QR CODE"))
        col.addView(a.note("Type the name and password. Other phones join by scanning the code with their camera — no typing."))
        val ssid = field(col, "Network name (SSID)", "t_qr_ssid", s.wifi?.ssid?.takeIf { !it.startsWith("(") } ?: "")
        val pass = field(col, "Password", "t_qr_pass", "")
        var sec = Store.str("t_qr_sec", "WPA")
        val secRow = a.hbox()
        secRow.setPadding(a.dp(14), a.dp(4), a.dp(14), 0)
        fun drawSec() {
            secRow.removeAllViews()
            for (x in listOf("WPA", "WEP", "Open")) secRow.addView(a.chip(if (x == "WPA") "WPA/WPA2/WPA3" else x, x == sec) { sec = x; Store.setStr("t_qr_sec", x); drawSec() })
        }
        drawSec()
        col.addView(secRow)
        val img = ImageView(a)
        img.setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
        val strength = a.vbox()
        col.addView(a.pill("Make QR code") {
            val name = ssid.v("t_qr_ssid")
            val pw = pass.text.toString()
            if (name.isEmpty()) { a.toast("Type the network name"); return@pill }
            try {
                img.setImageBitmap(qr(Calcs.wifiQrText(name, pw, sec, false), 720))
                img.setBackgroundColor(Color.WHITE)
            } catch (e: Exception) { a.toast("Couldn't make the code") }
            showStrength(strength, pw)
        }.lin(l = a.dp(16), t = a.dp(10), r = a.dp(16)))
        col.addView(img, LinearLayout.LayoutParams(a.dp(260), a.dp(260)).also { it.gravity = Gravity.CENTER_HORIZONTAL; it.setMargins(0, a.dp(10), 0, 0) })
        col.addView(strength)

        // strength + generator
        col.addView(a.section("PASSWORD STRENGTH & GENERATOR"))
        val test = field(col, "Test any password", "t_pw_test", "")
        val res = a.vbox()
        test.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(p0: CharSequence?, p1: Int, p2: Int, p3: Int) {}
            override fun onTextChanged(p0: CharSequence?, p1: Int, p2: Int, p3: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { showStrength(res, e?.toString() ?: "") }
        })
        col.addView(res)
        val gen = a.hbox()
        gen.setPadding(a.dp(16), a.dp(6), a.dp(16), 0)
        gen.addView(a.pill("🎲 Strong", C.KEY_OP) { val p = Calcs.generate(16); test.setText(p); pass.setText(p) }.lin(0, WRAP, 1f, r = a.dp(6)))
        gen.addView(a.pill("🧠 Easy to remember", C.KEY_OP) { val p = Calcs.passphrase(); test.setText(p); pass.setText(p) }.lin(0, WRAP, 1f))
        col.addView(gen)
        col.addView(a.note("Generated passwords skip look-alike characters (0/O, 1/l) so they're easy to type on a TV. Nothing is saved or sent."))
    }

    private fun showStrength(box: LinearLayout, p: String) {
        box.removeAllViews()
        if (p.isEmpty()) return
        val st = Calcs.strength(p)
        val color = listOf(C.RED, C.ORANGE, C.GOLD, C.GREEN, C.ACCENT)[st.score]
        val c = a.card()
        c.addView(a.label("${st.word} · ${st.bits.toInt()} bits", 16f, color, true))
        c.addView(a.bar((st.score + 1) / 5f, color, 8))
        c.addView(a.label("A powerful attacker would need about ${st.crack} to guess it.", 13f, C.SUB).lin(t = a.dp(6)))
        for (t in st.tips.take(4)) c.addView(a.label("• $t", 13f, C.TEXT))
        box.addView(c)
    }

    private fun qr(text: String, size: Int): Bitmap {
        val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 1)
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.RGB_565)
        val px = IntArray(m.width * m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) px[y * m.width + x] = if (m.get(x, y)) Color.BLACK else Color.WHITE
        bmp.setPixels(px, 0, m.width, 0, 0, m.width, m.height)
        return bmp
    }

    // ------------------------------------------------------------ router

    private fun router() {
        val (_, col) = page("🛜 Router page", "Your router's settings page: change the Wi-Fi password, see connected devices, set the channel, reserve IPs.")
        val gw = NetInfo.snapshot(a).gateway
        if (gw == null) { col.addView(a.errorCard("No router found. Join a Wi-Fi network first.")); return }
        val out = a.vbox()
        col.addView(a.infoCard("Your router", listOf("Address" to gw, "Open in browser" to "http://$gw")))
        col.addView(a.pill("Open http://$gw") { openUrl("http://$gw") }.lin(l = a.dp(16), t = a.dp(8), r = a.dp(16)))
        col.addView(a.pill("Open https://$gw", C.KEY_OP) { openUrl("https://$gw") }.lin(l = a.dp(16), t = a.dp(8), r = a.dp(16)))
        col.addView(out)
        col.addView(a.note("The login is usually on the sticker under the router. If you never changed it, change it now — anyone on your Wi-Fi could log in with the factory password."))
        Work.bg {
            val open = listOf(80, 443, 8080, 22, 23, 53, 7547, 1900, 5000).filter { Probe.portOpen(gw, it, 500) }
            Work.ui {
                out.addView(a.infoCard("Services on the router", open.map { "$it" to ((Probe.SERVICES[it] ?: "") + if (it in Probe.RISKY) "  ⚠️" else "") }
                    .ifEmpty { listOf("—" to "No common ports answered") }))
                if (23 in open) out.addView(a.errorCard("Telnet (port 23) is open on the router. Turn it off in the router settings if you can."))
            }
        }
    }

    // ------------------------------------------------------------ subnet

    private fun subnet() {
        val (_, col) = page("🧮 Subnet calculator", "Type an address with /prefix or a mask: 192.168.1.10/24 or 10.0.0.5 255.255.252.0")
        val s = NetInfo.snapshot(a)
        val h = field(col, "Address", "t_sub", s.ip?.let { "$it/${s.prefix}" } ?: "192.168.1.10/24")
        val out = a.vbox()
        fun calc() {
            out.removeAllViews()
            try {
                val r = Calcs.subnet(h.v("t_sub"))
                out.addView(a.infoCard("Subnet", listOf(
                    "Address" to "${r.ip}/${r.prefix}",
                    "Subnet mask" to r.mask,
                    "Wildcard mask" to r.wildcard,
                    "Network" to r.network,
                    "Broadcast" to r.broadcast,
                    "First usable" to r.first,
                    "Last usable" to r.last,
                    "Usable hosts" to String.format(Locale.US, "%,d", r.hosts),
                    "Class" to r.cls,
                    "Private range" to if (r.private) "Yes (not on the internet)" else "No (public)",
                    "Mask in binary" to r.binaryMask
                ), "🧮"))
            } catch (e: Exception) {
                out.addView(a.errorCard(e.message ?: "Can't read that"))
            }
        }
        col.addView(a.pill("Calculate") { calc() }.lin(l = a.dp(16), t = a.dp(10), r = a.dp(16)))
        col.addView(out)
        calc()
    }

    // ------------------------------------------------------------ IP lookup

    private fun ipLookup() {
        val (_, col) = page("🌍 IP lookup", "Where is an IP address or website hosted? (Uses the free ip-api.com service.)")
        val h = field(col, "IP or domain (empty = you)", "t_ipl", "")
        val out = a.vbox()
        runner(col, "▶  Look up") {
            val q = host(h.v("t_ipl"))
            val j = JSONObject(NetInfo.get("http://ip-api.com/json/$q?fields=status,message,query,country,regionName,city,isp,org,as,timezone,lat,lon,mobile,proxy,hosting,reverse", 8000))
            Work.ui {
                out.removeAllViews()
                if (j.optString("status") != "success") out.addView(a.errorCard(j.optString("message", "Not found")))
                else out.addView(a.infoCard(j.optString("query"), listOf(
                    "Place" to listOf(j.optString("city"), j.optString("regionName"), j.optString("country")).filter { it.isNotEmpty() }.joinToString(", "),
                    "Provider" to j.optString("isp"),
                    "Organisation" to j.optString("org").ifEmpty { "—" },
                    "Network" to j.optString("as"),
                    "Reverse name" to j.optString("reverse").ifEmpty { "—" },
                    "Time zone" to j.optString("timezone"),
                    "Mobile network" to if (j.optBoolean("mobile")) "Yes" else "No",
                    "VPN / proxy" to if (j.optBoolean("proxy")) "Yes" else "No",
                    "Data centre" to if (j.optBoolean("hosting")) "Yes" else "No",
                    "Map" to "${j.optDouble("lat")}, ${j.optDouble("lon")}"
                ), "🌍").also { c -> c.setOnClickListener { openUrl("https://www.openstreetmap.org/?mlat=${j.optDouble("lat")}&mlon=${j.optDouble("lon")}#map=10/${j.optDouble("lat")}/${j.optDouble("lon")}") } })
            }
        }
        col.addView(out)
        col.addView(a.note("Locations are approximate (city level). Tap the result to open the map."))
    }

    // ------------------------------------------------------------ whois

    private fun whois() {
        val (_, col) = page("📇 Whois", "Who registered a domain, when it expires, and its name servers. Works for .com, .np, IPs and more.")
        val h = field(col, "Domain or IP", "t_whois", "google.com")
        val log = logBox(col)
        runner(col, "▶  Look up") {
            val q = host(h.v("t_whois"))
            Work.ui { log.text = "Asking…" }
            val r = Probe.whois(q)
            Work.ui { log.text = r.take(20000) }
        }
        col.addView(log.parent as View)
    }

    // ------------------------------------------------------------ Wake-on-LAN

    private fun wol() {
        val (_, col) = page("⏰ Wake-on-LAN", "Switches on a computer on your network. Wake-on-LAN must be enabled in the PC's BIOS and network adapter settings.")
        val s = NetInfo.snapshot(a)
        val mac = field(col, "PC's MAC address (AA:BB:CC:11:22:33)", "t_wol", "")
        val bc = field(col, "Broadcast address", "t_wol_bc", s.ip?.let { try { Calcs.subnet("$it/${s.prefix}").broadcast } catch (_: Exception) { null } } ?: "255.255.255.255")
        runner(col, "⏰  Send wake-up packet") {
            Probe.wake(mac.v("t_wol"), bc.v("t_wol_bc"))
            Work.ui { a.toast("Magic packet sent ✓") }
        }
        col.addView(a.note("Find the MAC on the PC: Windows → cmd → ipconfig /all → Physical Address."))
    }

    // ------------------------------------------------------------ events

    private fun events() {
        val (_, col) = page("📜 Connection log", "Every time the connection dropped or came back while Yogi Net was open, plus your earlier tests.")
        val ev = Store.list("events")
        val c = a.card()
        if (ev.isEmpty()) c.addView(a.label("Nothing logged yet.", 14f, C.SUB))
        for (e in ev.take(150)) {
            val p = e.split('|')
            val r = a.hbox()
            r.setPadding(0, a.dp(4), 0, a.dp(4))
            r.addView(a.label(p.getOrElse(1) { "" }, 14f, C.TEXT).lin(0, WRAP, 1f))
            r.addView(a.label(p[0], 11f, C.SUB))
            c.addView(r)
        }
        col.addView(c)
        val sp = Store.list("speed")
        if (sp.isNotEmpty()) {
            col.addView(a.section("SPEED TESTS"))
            col.addView(a.infoCard("History", sp.take(30).map { s -> val p = s.split('|'); p[0] to p.drop(1).joinToString("  ") }))
        }
        col.addView(a.pill("Clear log", C.KEY_OP) { Store.setList("events", emptyList()); events() }.lin(l = a.dp(16), t = a.dp(10), r = a.dp(16)))
    }
}
