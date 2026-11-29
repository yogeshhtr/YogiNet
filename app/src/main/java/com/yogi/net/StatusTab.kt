package com.yogi.net

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** A small live line chart. */
@SuppressLint("ViewConstructor")
class SparkView(ctx: Context, private val color: Int, private val maxPoints: Int = 60) : View(ctx) {
    private val values = ArrayList<Double>()
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@SparkView.color; style = Paint.Style.STROKE; strokeWidth = 2.2f * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = (this@SparkView.color and 0x00FFFFFF) or 0x33000000; style = Paint.Style.FILL }
    var fixedMin: Double? = null
    var fixedMax: Double? = null

    fun add(v: Double) {
        values.add(v)
        while (values.size > maxPoints) values.removeAt(0)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (values.size < 2 || width == 0) return
        val lo = fixedMin ?: values.minOrNull() ?: 0.0
        var hi = fixedMax ?: values.maxOrNull() ?: 1.0
        if (hi - lo < 1e-9) hi = lo + 1
        val p = Path()
        val f = Path()
        values.forEachIndexed { i, v ->
            val x = i.toFloat() / (maxPoints - 1) * width
            val y = (height - (v.coerceIn(lo, hi) - lo) / (hi - lo) * (height - 4 * d) - 2 * d).toFloat()
            if (i == 0) { p.moveTo(x, y); f.moveTo(x, height.toFloat()); f.lineTo(x, y) } else { p.lineTo(x, y); f.lineTo(x, y) }
        }
        f.lineTo((values.size - 1).toFloat() / (maxPoints - 1) * width, height.toFloat())
        f.close()
        c.drawPath(f, fill)
        c.drawPath(p, line)
    }
}

/** Everything about the current connection, with a live speed meter. */
class StatusTab(private val a: MainActivity) {
    private var lastTraffic: LongArray? = null
    private var lastT = 0L

    fun build(): View {
        val (sv, col) = a.page()
        col.addView(a.header("Status", "Everything about your connection"))
        val s = NetInfo.snapshot(a)

        if (a.missingPermissions().isNotEmpty()) {
            val p = a.card(0x332EE6A6)
            p.addView(a.label("🔓 Allow permissions to see everything", 15f, C.TEXT, true))
            p.addView(a.label("Location: Wi-Fi name, router MAC (BSSID) and nearby networks. Phone: mobile network type (4G/5G). Nothing is stored or sent.", 13f, C.SUB))
            p.setOnClickListener { a.askPermissions() }
            col.addView(p)
        }

        // live meter
        val live = a.card(C.CARD2)
        live.addView(a.label("⏱️  Live", 15f, C.ACCENT, true))
        val rates = a.hbox()
        val down = a.statBox("⬇️", "—", "download now", C.ACCENT) as LinearLayout
        val up = a.statBox("⬆️", "—", "upload now", C.ACCENT2) as LinearLayout
        val sig = a.statBox("📶", s.wifi?.let { "${it.rssi} dBm" } ?: "—", "Wi-Fi signal") as LinearLayout
        rates.addView(down); rates.addView(up); rates.addView(sig)
        live.addView(rates)
        val spark = SparkView(a, C.ACCENT)
        live.addView(spark, LinearLayout.LayoutParams(MATCH, a.dp(60)).also { it.setMargins(0, a.dp(8), 0, 0) })
        val sigSpark = SparkView(a, C.ACCENT2)
        sigSpark.fixedMin = -95.0
        sigSpark.fixedMax = -30.0
        if (s.wifi != null) live.addView(sigSpark, LinearLayout.LayoutParams(MATCH, a.dp(40)).also { it.setMargins(0, a.dp(4), 0, 0) })
        val since = a.label("", 12f, C.SUB)
        live.addView(since)
        col.addView(live)
        a.ticker = {
            val t = NetInfo.traffic()
            val now = System.nanoTime()
            val prev = lastTraffic
            if (prev != null && t[0] >= 0) {
                val dt = (now - lastT) / 1e9
                val dRate = (t[0] - prev[0]) * 8 / dt
                val uRate = (t[1] - prev[1]) * 8 / dt
                (down.getChildAt(1) as TextView).text = mbpsText(dRate)
                (up.getChildAt(1) as TextView).text = mbpsText(uRate)
                spark.add(dRate)
            }
            lastTraffic = t
            lastT = now
            since.text = "Since the phone started: ⬇ ${bytesText(t[0].toDouble())} · ⬆ ${bytesText(t[1].toDouble())}" +
                if (t[2] > 0) "   (mobile ⬇ ${bytesText(t[2].toDouble())})" else ""
            if (s.wifi != null) {
                val w = NetInfo.snapshot(a).wifi
                if (w != null) {
                    (sig.getChildAt(1) as TextView).text = "${w.rssi} dBm"
                    sigSpark.add(w.rssi.toDouble())
                }
            }
        }

        col.addView(a.infoCard("Connection", listOf(
            "Type" to s.type,
            "Internet verified" to if (s.validated) "Yes ✅" else "No ❌",
            "Sign-in page" to if (s.captive) "Yes — open the browser" else "No",
            "Metered" to if (s.metered) "Yes (data saver rules)" else "No",
            "VPN" to if (s.vpn) "Active" else "Off",
            "Interface" to s.iface,
            "Bandwidth estimate" to if (s.downKbps > 0) "⬇ ${mbpsText(s.downKbps * 1000.0)}  ⬆ ${mbpsText(s.upKbps * 1000.0)}" else "—",
            "Proxy" to s.proxy.ifEmpty { "None" }
        ), "🌐"))

        s.wifi?.let { w ->
            col.addView(a.infoCard("Wi-Fi", listOf(
                "Network name (SSID)" to w.ssid,
                "Router MAC (BSSID)" to w.bssid,
                "Signal" to "${bars(w.rssi)}  ${w.rssi} dBm · ${quality(w.rssi)}% · ${signalWord(w.rssi)}",
                "Link speed" to "${w.linkMbps} Mbps" + if (w.txMbps > 0) "  (send ${w.txMbps} / receive ${if (w.rxMbps > 0) w.rxMbps.toString() else "—"})" else "",
                "Best possible" to if (w.maxTx > 0) "${w.maxTx} Mbps" else "—",
                "Frequency" to "${w.freq} MHz · ${w.band}",
                "Channel" to w.channel.toString(),
                "Wi-Fi standard" to w.standard,
                "Security" to w.security,
                "Hidden network" to if (w.hidden) "Yes" else "No",
                "Phone's Wi-Fi MAC" to if (w.mac == "02:00:00:00:00:00") "Private (randomised) MAC" else w.mac,
                "Password" to "🔒 Tools → Wi-Fi password"
            ), "📶"))
        }

        val sub = s.ip?.let { try { Calcs.subnet("$it/${s.prefix}") } catch (_: Exception) { null } }
        col.addView(a.infoCard("IP addresses", listOf(
            "IPv4" to (s.ipv4.joinToString("\n").ifEmpty { "none" }),
            "Subnet mask" to (sub?.mask ?: "—"),
            "Network" to (sub?.let { "${it.network}/${it.prefix}" } ?: "—"),
            "Broadcast" to (sub?.broadcast ?: "—"),
            "Usable addresses" to (sub?.let { "${it.first} – ${it.last} (${it.hosts})" } ?: "—"),
            "Gateway (router)" to (s.gateway ?: "—"),
            "DNS servers" to (s.dns.joinToString("\n").ifEmpty { "—" }),
            "Private DNS" to s.privateDns,
            "DHCP server" to (s.dhcpServer ?: "— (static IP?)"),
            "DHCP lease" to if (s.leaseSec > 0) "${s.leaseSec / 3600} h ${(s.leaseSec % 3600) / 60} min" else "—",
            "MTU" to if (s.mtu > 0) s.mtu.toString() else "—",
            "Search domain" to s.domains.ifEmpty { "—" },
            "IPv6" to (s.ipv6.joinToString("\n").ifEmpty { "none" })
        ), "🔢"))

        val pub = a.infoCard("Public internet address", listOf("Public IP" to "loading…"), "🌍")
        col.addView(pub)
        Work.bg {
            val p = NetInfo.publicInfo()
            Work.ui {
                val i = col.indexOfChild(pub)
                if (i < 0) return@ui
                col.removeViewAt(i)
                col.addView(a.infoCard("Public internet address", if (p == null) listOf("Public IP" to "Couldn't reach the internet") else listOf(
                    "Public IP" to p.ip,
                    "Provider (ISP)" to p.isp.ifEmpty { "—" },
                    "Network (ASN)" to p.asn,
                    "Location (approx.)" to listOf(p.city, p.country).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { "—" },
                    "Nearest Cloudflare" to p.colo.ifEmpty { "—" },
                    "Behind CGNAT?" to if (s.ip != null && p.ip != s.ip && (s.ip?.startsWith("100.") == true)) "Yes (ISP shares your public IP)" else if (p.ip == s.ip) "No — you have a public IP" else "Probably (router NAT)"
                ), "🌍"), i)
            }
        }

        if (s.carrier.isNotEmpty() || s.simCarrier.isNotEmpty()) col.addView(a.infoCard("Mobile network", listOf(
            "Operator" to s.carrier.ifEmpty { "—" },
            "SIM" to s.simCarrier.ifEmpty { "—" },
            "Data network" to s.mobileType
        ), "📱"))

        val ifs = NetInfo.interfaces()
        if (ifs.isNotEmpty()) col.addView(a.infoCard("Network interfaces", ifs, "🔌"))

        col.addView(a.infoCard("This phone", listOf(
            "Model" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        ), "📱"))

        col.addView(a.pill("📋 Copy everything", C.KEY_OP) {
            val sb = StringBuilder("Yogi Net status — ${now()}\n")
            for (i in 0 until col.childCount) {
                val v = col.getChildAt(i)
                if (v is LinearLayout && v.childCount > 1) {
                    for (k in 0 until v.childCount) {
                        val r = v.getChildAt(k)
                        if (r is TextView) sb.append("\n").append(r.text).append("\n")
                        else if (r is LinearLayout && r.childCount == 2 && r.getChildAt(0) is TextView && r.getChildAt(1) is TextView)
                            sb.append((r.getChildAt(0) as TextView).text).append(": ").append((r.getChildAt(1) as TextView).text).append("\n")
                    }
                }
            }
            a.copy(sb.toString(), "Copied the full status")
        }.lin(l = a.dp(16), t = a.dp(8), r = a.dp(16), b = a.dp(8)))
        col.addView(a.note("Long-press any card to copy it."))
        return sv
    }
}
