package com.yogi.net

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.util.concurrent.atomic.AtomicBoolean

/** One tap: a full check-up with plain-language fixes. */
class DoctorTab(private val a: MainActivity) {
    private val stop = AtomicBoolean(false)
    private var running = false

    fun build(): View {
        val (sv, col) = a.page()
        col.addView(a.header("Network Doctor", "One tap finds what's wrong and how to fix it"))

        val big = a.card(C.CARD2)
        big.gravity = Gravity.CENTER_HORIZONTAL
        val scoreTx = a.label("🩺", 54f, C.ACCENT, true)
        scoreTx.gravity = Gravity.CENTER
        val verdict = a.label("Checks Wi-Fi signal, IP address, router, IP conflicts, DNS, internet, latency, IPv6 and channel crowding.", 15f, C.TEXT)
        verdict.gravity = Gravity.CENTER
        val step = a.label("", 13f, C.ACCENT2)
        step.gravity = Gravity.CENTER
        big.addView(scoreTx, LinearLayout.LayoutParams(MATCH, WRAP))
        big.addView(verdict, LinearLayout.LayoutParams(MATCH, WRAP))
        big.addView(step, LinearLayout.LayoutParams(MATCH, WRAP).also { it.setMargins(0, a.dp(6), 0, 0) })
        col.addView(big)

        val out = a.vbox()
        val btn = a.pill("🩺  Run check-up") {}
        btn.setOnClickListener {
            if (running) { stop.set(true); return@setOnClickListener }
            running = true
            stop.set(false)
            btn.text = "■  Stop"
            out.removeAllViews()
            scoreTx.text = "…"
            verdict.text = "Checking…"
            Work.bg {
                try {
                    val r = Doctor.run(a, stop) { s -> Work.ui { step.text = s } }
                    Work.ui {
                        running = false
                        btn.text = "🩺  Run again"
                        step.text = ""
                        scoreTx.text = "${r.score}"
                        scoreTx.setTextColor(when { r.score >= 80 -> C.GREEN; r.score >= 50 -> C.GOLD; else -> C.RED })
                        verdict.text = r.verdict
                        show(out, r)
                        Store.push("doctor", "${now()}|${r.score}|${r.verdict}", 40)
                    }
                } catch (e: Exception) {
                    Work.ui {
                        running = false
                        btn.text = "🩺  Run check-up"
                        step.text = ""
                        out.addView(a.errorCard("Check-up failed: ${e.message ?: e.javaClass.simpleName}"))
                    }
                }
            }
        }
        col.addView(btn.lin(l = a.dp(16), t = a.dp(10), r = a.dp(16), b = a.dp(6)))
        col.addView(out)

        if (a.missingPermissions().contains(android.Manifest.permission.ACCESS_FINE_LOCATION)) {
            val p = a.card(0x332EE6A6)
            p.addView(a.label("📍 Allow location for the full check", 15f, C.TEXT, true))
            p.addView(a.label("Android only tells apps the Wi-Fi name and nearby networks when location is allowed. Yogi Net never stores or sends your location.", 13f, C.SUB))
            p.setOnClickListener { a.askPermissions() }
            col.addView(p)
        }

        val hist = Store.list("doctor")
        if (hist.isNotEmpty()) {
            col.addView(a.section("EARLIER CHECK-UPS"))
            val c = a.card()
            for (h in hist.take(15)) {
                val p = h.split('|')
                if (p.size < 3) continue
                val sc = p[1].toIntOrNull() ?: 0
                val r = a.hbox()
                r.setPadding(0, a.dp(5), 0, a.dp(5))
                r.addView(a.label(p[1], 18f, when { sc >= 80 -> C.GREEN; sc >= 50 -> C.GOLD; else -> C.RED }, true).lin(a.dp(44), WRAP))
                val t = a.vbox()
                t.addView(a.label(p[2], 14f, C.TEXT))
                t.addView(a.label(p[0], 11f, C.SUB))
                r.addView(t.lin(0, WRAP, 1f))
                c.addView(r)
            }
            col.addView(c)
        }
        a.onLeave = { stop.set(true) }
        return sv
    }

    private fun show(out: LinearLayout, r: Doctor.Report) {
        val order = listOf(Level.BAD, Level.WARN, Level.INFO, Level.OK)
        for (lvl in order) {
            val items = r.findings.filter { it.level == lvl }
            if (items.isEmpty()) continue
            out.addView(a.section(when (lvl) { Level.BAD -> "PROBLEMS"; Level.WARN -> "WARNINGS"; Level.INFO -> "GOOD TO KNOW"; Level.OK -> "WORKING FINE" }))
            for (f in items) out.addView(findingCard(f))
        }
        val share = a.pill("📤 Share this report", C.KEY_OP) {
            val sb = StringBuilder("Yogi Net check-up — ${now()}\nScore ${r.score}/100: ${r.verdict}\n\n")
            for (f in r.findings) {
                sb.append("${f.level.icon} [${f.area}] ${f.title}\n")
                if (f.detail.isNotEmpty()) sb.append("   ${f.detail}\n")
                if (f.fix.isNotEmpty()) sb.append("   Fix: ${f.fix}\n")
            }
            a.shareText(sb.toString())
        }
        out.addView(share.lin(l = a.dp(16), t = a.dp(10), r = a.dp(16), b = a.dp(4)))
    }

    private fun findingCard(f: Finding): View {
        val c = a.card(if (f.level == Level.BAD) 0x33FF8A8A else if (f.level == Level.WARN) 0x22FFD27F else C.CARD)
        val top = a.hbox()
        top.gravity = Gravity.TOP
        top.addView(a.label(f.level.icon, 18f).lin(WRAP, WRAP, r = a.dp(10)))
        val t = a.vbox()
        t.addView(a.label(f.area.uppercase(), 11f, f.level.color, true))
        t.addView(a.label(f.title, 16f, C.TEXT, true))
        if (f.detail.isNotEmpty()) t.addView(a.label(f.detail, 13f, C.SUB).lin(t = a.dp(2)))
        if (f.fix.isNotEmpty()) t.addView(a.label("💡 " + f.fix, 14f, C.ACCENT).lin(t = a.dp(6)))
        top.addView(t.lin(0, WRAP, 1f))
        c.addView(top)
        return c
    }
}
