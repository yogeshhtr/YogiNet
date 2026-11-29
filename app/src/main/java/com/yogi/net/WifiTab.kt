package com.yogi.net

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.wifi.ScanResult
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.pow

/** Draws nearby networks on their channels: humps for 2.4 GHz, bars for 5/6 GHz. */
@SuppressLint("ViewConstructor")
class ChannelView(ctx: Context, private val nets: List<ScanResult>, private val band: String, private val mine: String?) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.SUB; textSize = 10 * d }
    private val grid = Paint().apply { color = 0x22FFFFFF }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9.5f * d }
    private val palette = intArrayOf(C.ACCENT2, C.PINK, C.GOLD, C.VIOLET, C.ORANGE, C.BLUE, C.GREEN)

    override fun onDraw(c: Canvas) {
        val list = nets.filter { NetInfo.band(it.frequency) == band }
        val lo: Int
        val hi: Int
        if (band == "2.4 GHz") { lo = -1; hi = 15 } else {
            val chs = list.map { NetInfo.channel(it.frequency) }
            lo = (chs.minOrNull() ?: 36) - 8
            hi = (chs.maxOrNull() ?: 165) + 8
        }
        val top = 8 * d
        val bottom = height - 18 * d
        fun x(ch: Double) = ((ch - lo) / (hi - lo) * width).toFloat()
        fun y(dbm: Int) = (bottom - ((dbm.coerceIn(-100, -20) + 100) / 80.0) * (bottom - top)).toFloat()
        for (dbm in intArrayOf(-90, -70, -50, -30)) {
            c.drawLine(0f, y(dbm), width.toFloat(), y(dbm), grid)
            c.drawText("$dbm", 2 * d, y(dbm) - 2 * d, axis)
        }
        val ticks = if (band == "2.4 GHz") (1..14).toList() else list.map { NetInfo.channel(it.frequency) }.distinct().sorted()
        for (ch in ticks) c.drawText("$ch", x(ch.toDouble()) - 4 * d, height - 4 * d, axis)
        list.sortedBy { it.level }.forEachIndexed { i, r ->
            val ch = NetInfo.channel(r.frequency).toDouble()
            val isMine = mine != null && r.BSSID.equals(mine, true)
            val col = if (isMine) C.ACCENT else palette[i % palette.size]
            stroke.color = col
            fill.color = (col and 0x00FFFFFF) or (if (isMine) 0x55000000 else 0x22000000)
            val half = when (r.channelWidth) {
                ScanResult.CHANNEL_WIDTH_40MHZ -> 4.0
                ScanResult.CHANNEL_WIDTH_80MHZ -> 8.0
                ScanResult.CHANNEL_WIDTH_160MHZ, ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 16.0
                else -> 2.0
            }
            val rect = RectF(x(ch - half), y(r.level), x(ch + half), bottom + (bottom - y(r.level)))
            c.drawArc(rect, 180f, 180f, true, fill)
            c.drawArc(rect, 180f, 180f, false, stroke)
            name.color = col
            val label = NetInfo.ssidOf(r).take(14)
            c.drawText(label, x(ch) - name.measureText(label) / 2, y(r.level) - 3 * d, name)
        }
    }
}

/** Nearby networks, channel map, best channel and a live signal meter. */
class WifiTab(private val a: MainActivity) {

    fun build(): View {
        val (sv, col) = a.page()
        col.addView(a.header("Wi-Fi", "Nearby networks, channels and signal"))
        if (!NetInfo.hasLocation(a)) {
            col.addView(a.errorCard("Android only shows nearby networks to apps with location permission. Tap Status → allow, or tap here."))
            (col.getChildAt(col.childCount - 1)).setOnClickListener { a.askPermissions() }
        }
        val snap = NetInfo.snapshot(a)
        val w = snap.wifi

        // live signal meter
        if (w != null) {
            val meter = a.card(C.CARD2)
            meter.addView(a.label("🎯 Signal meter: walk around to find the best spot", 14f, C.ACCENT, true))
            val big = a.label("${w.rssi} dBm", 40f, C.TEXT, true)
            big.gravity = Gravity.CENTER
            val word = a.label("", 15f, C.SUB)
            word.gravity = Gravity.CENTER
            meter.addView(big, LinearLayout.LayoutParams(MATCH, WRAP))
            meter.addView(word, LinearLayout.LayoutParams(MATCH, WRAP))
            val bar = a.vbox()
            meter.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            val spark = SparkView(a, C.ACCENT, 90)
            spark.fixedMin = -95.0
            spark.fixedMax = -30.0
            meter.addView(spark, LinearLayout.LayoutParams(MATCH, a.dp(60)).also { it.setMargins(0, a.dp(6), 0, 0) })
            var best = w.rssi
            fun upd(r: Int) {
                big.text = "$r dBm"
                big.setTextColor(when { r >= -60 -> C.GREEN; r >= -72 -> C.GOLD; else -> C.RED })
                if (r > best) best = r
                word.text = "${signalWord(r)} · ${quality(r)}% · best here so far $best dBm"
                bar.removeAllViews()
                bar.addView(a.bar(quality(r) / 100f, when { r >= -60 -> C.GREEN; r >= -72 -> C.GOLD; else -> C.RED }, 10))
                spark.add(r.toDouble())
            }
            upd(w.rssi)
            a.ticker = { NetInfo.snapshot(a).wifi?.let { upd(it.rssi) } }
            col.addView(meter)
        }

        val listBox = a.vbox()
        val chartBox = a.vbox()
        var band = Store.str("wifi_band", "2.4 GHz")
        val bands = a.hbox()
        bands.setPadding(a.dp(14), 0, a.dp(14), 0)
        val status = a.note("")

        fun render() {
            val nets = NetInfo.scan(a).sortedByDescending { it.level }
            listBox.removeAllViews()
            chartBox.removeAllViews()
            bands.removeAllViews()
            for (b in listOf("2.4 GHz", "5 GHz", "6 GHz")) {
                val n = nets.count { NetInfo.band(it.frequency) == b }
                if (n == 0 && b == "6 GHz") continue
                bands.addView(a.chip("$b ($n)", b == band) { band = b; Store.setStr("wifi_band", b); render() })
            }
            status.text = if (nets.isEmpty()) "No networks found yet. Tap Scan (location must be on)." else "${nets.size} networks · Android allows about 4 scans every 2 minutes"
            val chart = a.card(C.CARD2)
            chart.addView(a.label("Channel map · $band", 14f, C.ACCENT, true))
            chart.addView(ChannelView(a, nets, band, w?.bssid), LinearLayout.LayoutParams(MATCH, a.dp(200)))
            chart.addView(a.label(bestChannel(nets, band, w?.bssid), 14f, C.TEXT).lin(t = a.dp(6)))
            chartBox.addView(chart)
            for (r in nets) listBox.addView(netRow(r, w?.bssid))
        }

        val scanBtn = a.pill("📡  Scan now") {}
        scanBtn.setOnClickListener {
            val ok = NetInfo.startScan(a)
            status.text = if (ok) "Scanning…" else "Android limited scans right now; showing the last results."
            a.handler.postDelayed({ if (a.current == 2) render() }, 3500)
        }
        col.addView(scanBtn.lin(l = a.dp(16), t = a.dp(8), r = a.dp(16)))
        col.addView(status)
        col.addView(a.hscroll(bands))
        col.addView(chartBox)
        col.addView(a.section("NEARBY NETWORKS"))
        col.addView(listBox)
        col.addView(a.note("Tip: for your own router, pick the suggested channel in its Wi-Fi settings. On 2.4 GHz use only 1, 6 or 11 so you don't overlap neighbours."))
        render()
        NetInfo.startScan(a)
        a.handler.postDelayed({ if (a.current == 2) render() }, 3500)
        return sv
    }

    private fun netRow(r: ScanResult, mine: String?): View {
        val isMine = mine != null && r.BSSID.equals(mine, true)
        val c = a.card(if (isMine) 0x332EE6A6 else C.CARD)
        val top = a.hbox()
        top.addView(a.label(bars(r.level), 15f, when { r.level >= -60 -> C.GREEN; r.level >= -72 -> C.GOLD; else -> C.RED }, true).lin(WRAP, WRAP, r = a.dp(10)))
        top.addView(a.label((if (isMine) "✓ " else "") + NetInfo.ssidOf(r), 16f, C.TEXT, true).lin(0, WRAP, 1f))
        top.addView(a.label("${r.level} dBm", 14f, C.SUB, true))
        c.addView(top)
        val sec = NetInfo.securityFromCaps(r.capabilities)
        val wps = r.capabilities.contains("WPS")
        c.addView(a.label("${NetInfo.band(r.frequency)} · ch ${NetInfo.channel(r.frequency)} · ${NetInfo.widthName(r)} · $sec" + if (wps) " · WPS on" else "", 13f,
            if (sec.startsWith("Open") || sec.startsWith("WEP")) C.ORANGE else C.SUB))
        c.addView(a.label("${r.BSSID} · about ${distance(r.level, r.frequency)}", 12f, C.SUB))
        c.setOnLongClickListener { a.copy("${NetInfo.ssidOf(r)}  ${r.BSSID}  ${r.level} dBm  ch ${NetInfo.channel(r.frequency)}  $sec"); true }
        return c
    }

    /** Free-space estimate; walls make the real distance shorter. */
    private fun distance(dbm: Int, mhz: Int): String {
        val m = 10.0.pow((27.55 - 20 * kotlin.math.log10(mhz.toDouble()) + abs(dbm)) / 20.0)
        return if (m < 1) "< 1 m away" else if (m > 200) "far away" else "${m.toInt()} m away (open air)"
    }

    private fun weight(dbm: Int) = 10.0.pow((dbm + 100) / 20.0)

    private fun bestChannel(nets: List<ScanResult>, band: String, mine: String?): String {
        val others = nets.filter { NetInfo.band(it.frequency) == band && !it.BSSID.equals(mine ?: "", true) }
        if (others.isEmpty()) return "✅ No other networks here: any channel is fine."
        val candidates = when (band) {
            "2.4 GHz" -> listOf(1, 6, 11)
            "5 GHz" -> listOf(36, 40, 44, 48, 149, 153, 157, 161, 165)
            else -> listOf(5, 21, 37, 53, 69, 85, 101, 117)
        }
        val reach = if (band == "2.4 GHz") 5.0 else 4.0
        val load = candidates.associateWith { ch ->
            others.sumOf { r ->
                val dist = abs(NetInfo.channel(r.frequency) - ch).toDouble()
                val overlap = (1 - dist / reach).coerceAtLeast(0.0)
                weight(r.level) * overlap
            }
        }
        val best = load.minByOrNull { it.value }!!.key
        val worst = load.maxByOrNull { it.value }!!.key
        val cur = mine?.let { m -> nets.firstOrNull { it.BSSID.equals(m, true) } }
        val curCh = cur?.let { NetInfo.channel(it.frequency) }
        val sb = StringBuilder("💡 Best channel for a router here: $best")
        if (band == "5 GHz") sb.append("  (36–48 and 149–165 avoid radar/DFS delays)")
        sb.append("\nBusiest: $worst")
        if (cur != null && curCh != null && NetInfo.band(cur.frequency) == band) {
            sb.append(if (curCh == best) "\n✅ Your network already uses the best channel." else "\nYour network uses channel $curCh.")
        }
        return sb.toString()
    }

    @Suppress("unused")
    private fun tv(s: String): TextView = a.label(s)
}
