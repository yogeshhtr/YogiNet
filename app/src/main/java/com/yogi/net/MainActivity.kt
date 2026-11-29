package com.yogi.net

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/** Five tabs: Doctor, Status, Wi-Fi, Tools, Speed. */
class MainActivity : AppCompatActivity() {
    val handler = Work.main

    private lateinit var content: FrameLayout
    private val nav = mutableListOf<Pair<TextView, TextView>>()
    var current = -1
        private set
    private val tabs = listOf("🩺" to "Doctor", "📶" to "Status", "📡" to "Wi-Fi", "🛠️" to "Tools", "⚡" to "Speed")

    private var subBack: (() -> Unit)? = null

    /** Runs when the tab is left (stops running tests). */
    var onLeave: (() -> Unit)? = null

    /** Called once a second while the app is open. */
    var ticker: (() -> Unit)? = null

    private var netCallback: ConnectivityManager.NetworkCallback? = null

    private val tick = object : Runnable {
        override fun run() {
            try { ticker?.invoke() } catch (_: Exception) {}
            handler.postDelayed(this, 1000)
        }
    }

    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val sb = subBack
            when {
                sb != null -> { subBack = null; sb() }
                current != 0 -> show(0)
                else -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        window.statusBarColor = C.BG
        window.navigationBarColor = C.NAV

        val root = vbox()
        root.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(C.BG, C.BG2, C.NAV))
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val bar = hbox()
        bar.setBackgroundColor(C.NAV)
        bar.setPadding(0, dp(5), 0, dp(5))
        tabs.forEachIndexed { i, (icon, name) ->
            val item = vbox()
            item.gravity = Gravity.CENTER
            item.background = ripple(0x00000000, 14f)
            item.setPadding(0, dp(3), 0, dp(3))
            item.setOnClickListener { if (i != current || subBack != null) { item.tick(); show(i) } }
            val ic = label(icon, 20f)
            ic.gravity = Gravity.CENTER
            val tx = label(name, 11f, C.SUB, true)
            tx.gravity = Gravity.CENTER
            item.addView(ic)
            item.addView(tx)
            bar.addView(item, LinearLayout.LayoutParams(0, WRAP, 1f))
            nav.add(ic to tx)
        }
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, back)
        watchNetwork()
        show(Store.int("tab", 0).coerceIn(0, tabs.size - 1))
        if (Store.int("asked_perm") == 0) {
            Store.setInt("asked_perm", 1)
            askPermissions()
        }
    }

    fun missingPermissions(): List<String> {
        val want = arrayListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= 33) want.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        return want.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    fun askPermissions() {
        val miss = missingPermissions()
        if (miss.isNotEmpty()) requestPermissions(miss.toTypedArray(), 7)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (current >= 0) show(current)
    }

    fun show(i: Int) {
        onLeave?.invoke()
        onLeave = null
        ticker = null
        subBack = null
        current = i
        Store.setInt("tab", i)
        val v: View = when (i) {
            0 -> DoctorTab(this).build()
            1 -> StatusTab(this).build()
            2 -> WifiTab(this).build()
            3 -> ToolsTab(this).build()
            else -> SpeedTab(this).build()
        }
        setPage(v)
        nav.forEachIndexed { j, (ic, tx) ->
            val on = j == i
            tx.setTextColor(if (on) C.ACCENT else C.SUB)
            ic.alpha = if (on) 1f else 0.5f
            ic.scaleX = if (on) 1.15f else 1f
            ic.scaleY = if (on) 1.15f else 1f
        }
    }

    private fun setPage(v: View) {
        content.removeAllViews()
        content.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    /** Opens [v] inside the current tab; back runs [onBack]. */
    fun openSub(v: View, onBack: () -> Unit) {
        onLeave?.invoke()
        onLeave = null
        ticker = null
        setPage(v)
        subBack = onBack
    }

    /** Logs network changes (connect, lost, switch) while the app runs. */
    private fun watchNetwork() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = cm.getNetworkCapabilities(network)
                val kind = when {
                    caps == null -> "network"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                    else -> "network"
                }
                Store.push("events", "${now()}|🟢 Connected to $kind", 200)
            }

            override fun onLost(network: Network) {
                Store.push("events", "${now()}|🔴 Connection lost", 200)
            }
        }
        try {
            cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb)
            netCallback = cb
        } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        back.isEnabled = true
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        onLeave?.invoke()
        netCallback?.let {
            try { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) } catch (_: Exception) {}
        }
        super.onDestroy()
    }
}
