package com.yogi.net

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Small saved settings and lists. */
object Store {
    private lateinit var sp: SharedPreferences

    fun init(c: Context) {
        sp = c.getSharedPreferences("yoginet", Context.MODE_PRIVATE)
    }

    fun int(k: String, d: Int = 0) = sp.getInt(k, d)
    fun setInt(k: String, v: Int) = sp.edit().putInt(k, v).apply()
    fun str(k: String, d: String = "") = sp.getString(k, d) ?: d
    fun setStr(k: String, v: String) = sp.edit().putString(k, v).apply()
    fun bool(k: String, d: Boolean = false) = sp.getBoolean(k, d)
    fun setBool(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    fun list(k: String): MutableList<String> {
        val out = ArrayList<String>()
        try {
            val a = JSONArray(sp.getString(k, "[]"))
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (_: Exception) {}
        return out
    }

    fun setList(k: String, v: List<String>) {
        val a = JSONArray()
        v.forEach { a.put(it) }
        sp.edit().putString(k, a.toString()).apply()
    }

    /** Adds to the front of a saved list, keeping at most [max]. */
    fun push(k: String, v: String, max: Int = 100) {
        val l = list(k)
        l.add(0, v)
        setList(k, l.take(max))
    }
}

/** Background work and posting back to the screen. */
object Work {
    val pool = Executors.newCachedThreadPool()
    val main = Handler(Looper.getMainLooper())

    fun bg(block: () -> Unit) {
        pool.execute {
            try { block() } catch (_: Throwable) {}
        }
    }

    fun ui(block: () -> Unit) {
        main.post(block)
    }
}

fun now(): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date())
fun clock(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

fun Context.note(s: String): TextView = label(s, 13f, C.SUB).apply { setPadding(dp(22), dp(2), dp(22), dp(6)) }

fun Context.fieldLabel(s: String): TextView = label(s, 13f, C.SUB, true).apply { setPadding(dp(4), dp(8), 0, 0) }

/** Monospace text for tool output. */
fun Context.mono(s: String, size: Float = 13f, color: Int = C.TEXT): TextView = label(s, size, color).apply {
    typeface = Typeface.MONOSPACE
    setTextIsSelectable(true)
}

fun Context.errorCard(msg: String): View {
    val c = card(0x33FF8A8A)
    c.addView(label("⚠️  $msg", 15f, C.TEXT))
    return c
}

/** A card with a title and (name, value) rows. Long-press copies everything. */
fun Context.infoCard(title: String, rows: List<Pair<String, String>>, icon: String = ""): LinearLayout {
    val c = card(C.CARD2)
    c.addView(label(if (icon.isEmpty()) title else "$icon  $title", 15f, C.ACCENT, true))
    for ((k, v) in rows) {
        val r = hbox()
        r.setPadding(0, dp(5), 0, dp(5))
        r.gravity = Gravity.TOP
        r.addView(label(k, 13f, C.SUB).lin(0, WRAP, 0.9f))
        val vt = label(v, 14f, C.TEXT, true)
        vt.gravity = Gravity.END
        vt.setTextIsSelectable(true)
        r.addView(vt.lin(0, WRAP, 1.3f))
        c.addView(r)
    }
    c.setOnLongClickListener {
        copy(title + "\n" + rows.joinToString("\n") { "${it.first}: ${it.second}" }, "Copied $title")
        true
    }
    return c
}

/** ✅ ⚠️ ❌ status row used by the Doctor. */
enum class Level(val icon: String, val color: Int) {
    OK("✅", 0xFF8EE3A1.toInt()), WARN("⚠️", 0xFFFFD27F.toInt()), BAD("❌", 0xFFFF8A8A.toInt()), INFO("ℹ️", 0xFF7FB2FF.toInt())
}

/** Signal bars from dBm. */
fun bars(rssi: Int): String = when {
    rssi >= -55 -> "▂▄▆█"
    rssi >= -67 -> "▂▄▆_"
    rssi >= -75 -> "▂▄__"
    rssi >= -85 -> "▂___"
    else -> "____"
}

/** 0–100 % quality from dBm (−100 → 0 %, −50 → 100 %). */
fun quality(rssi: Int): Int = ((rssi + 100) * 2).coerceIn(0, 100)

fun signalWord(rssi: Int): String = when {
    rssi >= -55 -> "Excellent"
    rssi >= -67 -> "Good"
    rssi >= -75 -> "Fair"
    rssi >= -85 -> "Weak"
    else -> "Very weak"
}

fun bytesText(b: Double): String = when {
    b >= 1e9 -> String.format(Locale.US, "%.2f GB", b / 1e9)
    b >= 1e6 -> String.format(Locale.US, "%.1f MB", b / 1e6)
    b >= 1e3 -> String.format(Locale.US, "%.0f KB", b / 1e3)
    else -> String.format(Locale.US, "%.0f B", b)
}

fun mbpsText(bitsPerSec: Double): String = when {
    bitsPerSec >= 1e9 -> String.format(Locale.US, "%.2f Gbps", bitsPerSec / 1e9)
    bitsPerSec >= 1e6 -> String.format(Locale.US, "%.1f Mbps", bitsPerSec / 1e6)
    else -> String.format(Locale.US, "%.0f kbps", bitsPerSec / 1e3)
}

fun ms(v: Double): String = if (v < 0 || v.isNaN()) "—" else if (v < 10) String.format(Locale.US, "%.1f ms", v) else String.format(Locale.US, "%.0f ms", v)
