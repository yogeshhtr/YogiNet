package com.yogi.net

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/** A speedometer: 0 → 1000 Mbps on a log scale. */
@SuppressLint("ViewConstructor")
class GaugeView(ctx: Context) : View(ctx) {
    var mbps = 0.0
        set(v) { field = v; invalidate() }
    var color = C.ACCENT
    var caption = ""
    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 14 * d; color = 0x22FFFFFF; strokeCap = Paint.Cap.ROUND }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 14 * d; strokeCap = Paint.Cap.ROUND }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 44 * d; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.SUB; textSize = 13 * d; textAlign = Paint.Align.CENTER }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.SUB; textSize = 10 * d; textAlign = Paint.Align.CENTER }

    private fun frac(v: Double) = (ln(1 + v.coerceAtLeast(0.0)) / ln(1001.0)).coerceIn(0.0, 1.0)

    override fun onDraw(c: Canvas) {
        val size = minOf(width, (height * 1.6).toInt()).toFloat()
        val r = size / 2 - 20 * d
        val cx = width / 2f
        val cy = height * 0.62f
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)
        c.drawArc(rect, 150f, 240f, false, track)
        arc.color = color
        c.drawArc(rect, 150f, (240 * frac(mbps)).toFloat(), false, arc)
        for (t in intArrayOf(0, 1, 5, 10, 50, 100, 500, 1000)) {
            val ang = Math.toRadians(150 + 240 * frac(t.toDouble()))
            val tx = cx + (r - 26 * d) * cos(ang).toFloat()
            val ty = cy + (r - 26 * d) * sin(ang).toFloat() + 4 * d
            c.drawText("$t", tx, ty, tick)
        }
        c.drawText(if (mbps >= 100) String.format(Locale.US, "%.0f", mbps) else String.format(Locale.US, "%.1f", mbps), cx, cy + 8 * d, big)
        c.drawText("Mbps $caption", cx, cy + 30 * d, small)
    }
}

/** Download / upload / ping test, with a verdict for what the speed is good for. */
class SpeedTab(private val a: MainActivity) {
    private val stop = AtomicBoolean(false)
    private var running = false

    fun build(): View {
        val (sv, col) = a.page()
        col.addView(a.header("Speed test", "Download, upload, ping and jitter"))
        val gauge = GaugeView(a)
        col.addView(gauge, LinearLayout.LayoutParams(MATCH, a.dp(230)))
        val phase = a.label("Ready", 15f, C.ACCENT2, true)
        phase.gravity = Gravity.CENTER
        col.addView(phase, LinearLayout.LayoutParams(MATCH, WRAP))

        val row = a.hbox()
        row.setPadding(a.dp(14), a.dp(10), a.dp(14), 0)
        val pingBox = a.statBox("📍", "—", "ping") as LinearLayout
        val jitBox = a.statBox("〰️", "—", "jitter") as LinearLayout
        val downBox = a.statBox("⬇️", "—", "download", C.ACCENT) as LinearLayout
        val upBox = a.statBox("⬆️", "—", "upload", C.ACCENT2) as LinearLayout
        for (b in listOf(pingBox, jitBox, downBox, upBox)) row.addView(b)
        col.addView(row)
        fun set(box: LinearLayout, s: String) { (box.getChildAt(1) as android.widget.TextView).text = s }

        val verdict = a.vbox()
        val snap = NetInfo.snapshot(a)
        val btn = a.pill("⚡  Start test") {}
        btn.setOnClickListener {
            if (running) { stop.set(true); return@setOnClickListener }
            running = true
            stop.set(false)
            btn.text = "■  Stop"
            verdict.removeAllViews()
            for (b in listOf(pingBox, jitBox, downBox, upBox)) set(b, "—")
            Work.bg {
                try {
                    Work.ui { phase.text = "Measuring ping…"; gauge.mbps = 0.0 }
                    val (ping, jit) = Speed.latency(stop)
                    if (ping < 0) throw IllegalStateException("Can't reach the speed test server. Is the internet working? (Doctor tab)")
                    Work.ui { set(pingBox, ms(ping)); set(jitBox, ms(jit)); phase.text = "Download…"; gauge.color = C.ACCENT; gauge.caption = "⬇" }
                    val dn = Speed.download(stop) { r -> Work.ui { gauge.mbps = r / 1e6 } }
                    if (stop.get()) throw InterruptedException()
                    Work.ui { set(downBox, mbpsText(dn)); phase.text = "Upload…"; gauge.color = C.ACCENT2; gauge.caption = "⬆"; gauge.mbps = 0.0 }
                    val upl = Speed.upload(stop) { r -> Work.ui { gauge.mbps = r / 1e6 } }
                    if (stop.get()) throw InterruptedException()
                    Work.ui {
                        set(upBox, mbpsText(upl))
                        gauge.mbps = dn / 1e6
                        gauge.color = C.ACCENT
                        gauge.caption = "⬇"
                        phase.text = "✅ Done"
                        verdictCard(verdict, dn, upl, ping, jit)
                    }
                    Store.push("speed", "${now()}|⬇ ${mbpsText(dn)}|⬆ ${mbpsText(upl)}|📍 ${ms(ping)}|${snap.type}${snap.wifi?.let { " " + it.ssid } ?: ""}", 50)
                } catch (_: InterruptedException) {
                    Work.ui { phase.text = "Stopped" }
                } catch (e: Exception) {
                    Work.ui { phase.text = ""; verdict.addView(a.errorCard(e.message ?: "Test failed")) }
                } finally {
                    Work.ui { running = false; btn.text = "⚡  Test again" }
                }
            }
        }
        col.addView(btn.lin(l = a.dp(16), t = a.dp(12), r = a.dp(16), b = a.dp(4)))
        if (snap.metered) col.addView(a.note("⚠️ You're on a metered connection: a test uses about 50–400 MB depending on your speed."))
        else col.addView(a.note("Uses Cloudflare's speed servers. A test moves 50–400 MB depending on your speed."))
        col.addView(verdict)

        val hist = Store.list("speed")
        if (hist.isNotEmpty()) {
            col.addView(a.section("EARLIER TESTS"))
            val c = a.card()
            for (h in hist.take(12)) {
                val p = h.split('|')
                c.addView(a.label(p.drop(1).dropLast(1).joinToString("   "), 14f, C.TEXT, true).lin(t = a.dp(4)))
                c.addView(a.label("${p[0]} · ${p.last()}", 11f, C.SUB))
            }
            col.addView(c)
        }
        a.onLeave = { stop.set(true) }
        return sv
    }

    private fun verdictCard(box: LinearLayout, down: Double, up: Double, ping: Double, jitter: Double) {
        val d = down / 1e6
        val u = up / 1e6
        fun ok(b: Boolean) = if (b) "✅" else "❌"
        val c = a.infoCard("What this speed is good for", listOf(
            "Browsing & WhatsApp" to ok(d >= 1),
            "HD video (YouTube 1080p)" to ok(d >= 5),
            "4K video" to ok(d >= 25),
            "Video calls (Zoom/Meet)" to ok(d >= 3 && u >= 2 && ping < 150),
            "Online games" to ok(ping < 60 && jitter < 20 && d >= 3),
            "Uploading big files" to ok(u >= 10),
            "Several people streaming" to ok(d >= 50)
        ), "🎯")
        box.addView(c)
        val tip = when {
            d < 5 && NetInfo.snapshot(a).wifi?.let { it.rssi < -70 } == true -> "Your Wi-Fi signal is weak; much of the slowness may be the Wi-Fi, not the internet. Test again next to the router."
            ping > 100 -> "High ping: the delay is probably in your ISP's network. Check the Doctor tab."
            else -> ""
        }
        if (tip.isNotEmpty()) box.addView(a.note("💡 $tip"))
    }
}
