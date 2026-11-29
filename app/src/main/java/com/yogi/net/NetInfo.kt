package com.yogi.net

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.net.URL

class WifiDetails(
    val ssid: String,
    val bssid: String,
    val rssi: Int,
    val linkMbps: Int,
    val txMbps: Int,
    val rxMbps: Int,
    val maxTx: Int,
    val freq: Int,
    val standard: String,
    val security: String,
    val hidden: Boolean,
    val mac: String,
    val networkId: Int
) {
    val channel get() = NetInfo.channel(freq)
    val band get() = NetInfo.band(freq)
}

class Snapshot(
    val type: String,
    val connected: Boolean,
    val validated: Boolean,
    val captive: Boolean,
    val metered: Boolean,
    val vpn: Boolean,
    val iface: String,
    val ipv4: List<String>,      // "192.168.1.5/24"
    val ipv6: List<String>,
    val gateway: String?,
    val dns: List<String>,
    val privateDns: String,
    val dhcpServer: String?,
    val leaseSec: Int,
    val mtu: Int,
    val domains: String,
    val proxy: String,
    val downKbps: Int,
    val upKbps: Int,
    val wifiOn: Boolean,
    val wifi: WifiDetails?,
    val carrier: String,
    val simCarrier: String,
    val mobileType: String,
    val locationOk: Boolean
) {
    /** "192.168.1.5" without the prefix */
    val ip: String? get() = ipv4.firstOrNull()?.substringBefore('/')
    val prefix: Int get() = ipv4.firstOrNull()?.substringAfter('/', "24")?.toIntOrNull() ?: 24
    val apipa: Boolean get() = ip?.startsWith("169.254.") == true
}

class PublicInfo(val ip: String, val isp: String, val asn: String, val city: String, val country: String, val colo: String)

object NetInfo {

    fun channel(f: Int): Int = when {
        f == 2484 -> 14
        f in 2401..2483 -> (f - 2407) / 5
        f in 5150..5895 -> (f - 5000) / 5
        f in 5925..7125 -> (f - 5950) / 5
        else -> 0
    }

    fun band(f: Int): String = when {
        f in 2400..2500 -> "2.4 GHz"
        f in 4900..5900 -> "5 GHz"
        f in 5925..7125 -> "6 GHz"
        f > 50000 -> "60 GHz"
        else -> "—"
    }

    fun intIp(i: Int): String = "${i and 0xff}.${i shr 8 and 0xff}.${i shr 16 and 0xff}.${i shr 24 and 0xff}"

    fun hasLocation(c: Context) =
        c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** "[WPA2-PSK-CCMP][RSN-SAE-CCMP][ESS]" → "WPA2/WPA3 Personal" */
    fun securityFromCaps(caps: String): String {
        val c = caps.uppercase()
        val parts = ArrayList<String>()
        if (c.contains("SAE")) parts.add("WPA3")
        if (c.contains("WPA2") || c.contains("RSN-PSK") || (c.contains("RSN") && c.contains("PSK"))) parts.add("WPA2")
        if (c.contains("WPA-") && !c.contains("WPA2")) parts.add("WPA")
        if (c.contains("WEP")) return "WEP (unsafe!)"
        if (c.contains("OWE")) return "Enhanced Open (OWE)"
        val ent = c.contains("EAP")
        if (parts.isEmpty()) return if (ent) "Enterprise (802.1X)" else "Open (no password)"
        return parts.distinct().joinToString("/") + if (ent) " Enterprise" else " Personal"
    }

    private fun securityType(t: Int): String = when (t) {
        0 -> "Open (no password)"
        1 -> "WEP (unsafe!)"
        2 -> "WPA/WPA2 Personal"
        3 -> "WPA/WPA2 Enterprise"
        4 -> "WPA3 Personal (SAE)"
        5 -> "WPA3 Enterprise 192-bit"
        6 -> "Enhanced Open (OWE)"
        7, 8 -> "WAPI"
        9 -> "WPA3 Enterprise"
        10, 11, 12 -> "Passpoint / Hotspot 2.0"
        13 -> "Easy Connect (DPP)"
        else -> "Unknown"
    }

    fun standardName(s: Int): String = when (s) {
        1 -> "802.11a/b/g (legacy)"
        4 -> "Wi-Fi 4 (802.11n)"
        5 -> "Wi-Fi 5 (802.11ac)"
        6 -> "Wi-Fi 6 (802.11ax)"
        7 -> "WiGig (802.11ad)"
        8 -> "Wi-Fi 7 (802.11be)"
        else -> "—"
    }

    private fun mobileTypeName(t: Int): String = when (t) {
        TelephonyManager.NETWORK_TYPE_GPRS -> "2G (GPRS)"
        TelephonyManager.NETWORK_TYPE_EDGE -> "2G (EDGE)"
        TelephonyManager.NETWORK_TYPE_CDMA, TelephonyManager.NETWORK_TYPE_1xRTT -> "2G (CDMA)"
        TelephonyManager.NETWORK_TYPE_UMTS -> "3G (UMTS)"
        TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_HSPA -> "3G (HSPA)"
        TelephonyManager.NETWORK_TYPE_HSPAP -> "3G+ (HSPA+)"
        TelephonyManager.NETWORK_TYPE_EVDO_0, TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B -> "3G (EVDO)"
        TelephonyManager.NETWORK_TYPE_LTE -> "4G (LTE)"
        TelephonyManager.NETWORK_TYPE_NR -> "5G (NR)"
        TelephonyManager.NETWORK_TYPE_IWLAN -> "Wi-Fi calling (IWLAN)"
        else -> "—"
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun snapshot(c: Context): Snapshot {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wm = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val net = cm.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        val lp = net?.let { cm.getLinkProperties(it) }

        val type = when {
            caps == null -> "None"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth tether"
            else -> "Other"
        }
        val vpn = cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }

        val v4 = ArrayList<String>()
        val v6 = ArrayList<String>()
        lp?.linkAddresses?.forEach { la ->
            val a = la.address
            if (a is Inet4Address) v4.add("${a.hostAddress}/${la.prefixLength}")
            else if (a is Inet6Address) {
                val scope = when {
                    a.isLinkLocalAddress -> "link-local"
                    a.hostAddress?.startsWith("fd") == true || a.hostAddress?.startsWith("fc") == true -> "private"
                    else -> "global"
                }
                v6.add("${a.hostAddress?.substringBefore('%')} ($scope)")
            }
        }
        val gw = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            ?: lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway != null && !it.gateway!!.isAnyLocalAddress }?.gateway?.hostAddress?.substringBefore('%')
        val dns = lp?.dnsServers?.mapNotNull { it.hostAddress?.substringBefore('%') } ?: emptyList()
        val privateDns = if (Build.VERSION.SDK_INT >= 28 && lp != null) {
            when {
                lp.privateDnsServerName != null -> "On: ${lp.privateDnsServerName}"
                lp.isPrivateDnsActive -> "Automatic (active)"
                else -> "Off"
            }
        } else "—"

        val wifiOn = try { wm.isWifiEnabled } catch (_: Exception) { false }
        var wifi: WifiDetails? = null
        var dhcp: String? = null
        var lease = 0
        if (type == "Wi-Fi" || (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)) {
            val wi: WifiInfo? = try { wm.connectionInfo } catch (_: Exception) { null }
            if (wi != null) {
                var ssid = wi.ssid?.removeSurrounding("\"") ?: ""
                if (ssid == "<unknown ssid>" || ssid.isEmpty()) ssid = if (hasLocation(c)) "(hidden)" else "(needs location permission)"
                val bssid = wi.bssid ?: "—"
                var sec = "—"
                if (Build.VERSION.SDK_INT >= 31) sec = securityType(wi.currentSecurityType)
                if (sec == "—" || sec == "Unknown") {
                    val scan: List<ScanResult> = try { wm.scanResults } catch (_: Exception) { emptyList() }
                    scan.firstOrNull { it.BSSID.equals(bssid, true) }?.let { sec = securityFromCaps(it.capabilities) }
                }
                wifi = WifiDetails(
                    ssid = ssid,
                    bssid = if (bssid == "02:00:00:00:00:00") "(needs location permission)" else bssid,
                    rssi = wi.rssi,
                    linkMbps = wi.linkSpeed,
                    txMbps = if (Build.VERSION.SDK_INT >= 29) wi.txLinkSpeedMbps else -1,
                    rxMbps = if (Build.VERSION.SDK_INT >= 29) wi.rxLinkSpeedMbps else -1,
                    maxTx = if (Build.VERSION.SDK_INT >= 30) wi.maxSupportedTxLinkSpeedMbps else -1,
                    freq = wi.frequency,
                    standard = if (Build.VERSION.SDK_INT >= 30) standardName(wi.wifiStandard) else "—",
                    security = sec,
                    hidden = wi.hiddenSSID,
                    mac = wi.macAddress ?: "—",
                    networkId = wi.networkId
                )
            }
            try {
                val d = wm.dhcpInfo
                if (d != null) {
                    if (d.serverAddress != 0) dhcp = intIp(d.serverAddress)
                    lease = d.leaseDuration
                }
            } catch (_: Exception) {}
        }
        if (Build.VERSION.SDK_INT >= 30) lp?.dhcpServerAddress?.hostAddress?.let { dhcp = it }

        val tm = c.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val carrier = try { tm?.networkOperatorName ?: "" } catch (_: Exception) { "" }
        val simCarrier = try { tm?.simOperatorName ?: "" } catch (_: Exception) { "" }
        val mobileType = try {
            if (tm != null && Build.VERSION.SDK_INT >= 24 && c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED)
                mobileTypeName(tm.dataNetworkType) else "—"
        } catch (_: Exception) { "—" }

        return Snapshot(
            type = type,
            connected = net != null,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            captive = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true,
            metered = caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            vpn = vpn,
            iface = lp?.interfaceName ?: "—",
            ipv4 = v4,
            ipv6 = v6,
            gateway = gw,
            dns = dns,
            privateDns = privateDns,
            dhcpServer = dhcp,
            leaseSec = lease,
            mtu = if (Build.VERSION.SDK_INT >= 29) (lp?.mtu ?: 0) else 0,
            domains = lp?.domains ?: "",
            proxy = lp?.httpProxy?.let { "${it.host}:${it.port}" } ?: "",
            downKbps = caps?.linkDownstreamBandwidthKbps ?: 0,
            upKbps = caps?.linkUpstreamBandwidthKbps ?: 0,
            wifiOn = wifiOn,
            wifi = wifi,
            carrier = carrier,
            simCarrier = simCarrier,
            mobileType = mobileType,
            locationOk = hasLocation(c)
        )
    }

    /** Every network interface the phone has (wlan0, rmnet, tun0…), with addresses. */
    fun interfaces(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp) continue
                val addrs = ni.inetAddresses.toList().mapNotNull { it.hostAddress?.substringBefore('%') }
                if (addrs.isEmpty()) continue
                out.add(ni.name to addrs.joinToString("\n"))
            }
        } catch (_: Exception) {}
        return out
    }

    /** Your public IP and provider, from Cloudflare (falls back to ip-api.com). Run off the main thread. */
    fun publicInfo(): PublicInfo? {
        try {
            val j = JSONObject(get("https://speed.cloudflare.com/meta", 6000))
            return PublicInfo(
                j.optString("clientIp"), j.optString("asOrganization"), "AS" + j.optString("asn"),
                j.optString("city"), j.optString("country"), j.optString("colo")
            )
        } catch (_: Exception) {}
        try {
            val j = JSONObject(get("http://ip-api.com/json/", 6000))
            return PublicInfo(j.optString("query"), j.optString("isp"), j.optString("as"), j.optString("city"), j.optString("country"), "")
        } catch (_: Exception) {}
        return null
    }

    fun get(url: String, timeout: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        c.setRequestProperty("User-Agent", "YogiNet")
        try {
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }

    /** Bytes moved since the phone started: (total down, total up, mobile down, mobile up). */
    fun traffic(): LongArray = longArrayOf(
        TrafficStats.getTotalRxBytes(), TrafficStats.getTotalTxBytes(),
        TrafficStats.getMobileRxBytes(), TrafficStats.getMobileTxBytes()
    )

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun scan(c: Context): List<ScanResult> {
        val wm = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        return try { wm.scanResults ?: emptyList() } catch (_: Exception) { emptyList() }
    }

    @Suppress("DEPRECATION")
    fun startScan(c: Context): Boolean {
        val wm = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        return try { wm.startScan() } catch (_: Exception) { false }
    }

    @Suppress("DEPRECATION")
    fun ssidOf(r: ScanResult): String {
        val s = if (Build.VERSION.SDK_INT >= 33) r.wifiSsid?.toString()?.removeSurrounding("\"") ?: "" else r.SSID ?: ""
        return if (s.isEmpty() || s == "<unknown ssid>") "(hidden network)" else s
    }

    fun widthName(r: ScanResult): String = when (r.channelWidth) {
        ScanResult.CHANNEL_WIDTH_20MHZ -> "20 MHz"
        ScanResult.CHANNEL_WIDTH_40MHZ -> "40 MHz"
        ScanResult.CHANNEL_WIDTH_80MHZ -> "80 MHz"
        ScanResult.CHANNEL_WIDTH_160MHZ -> "160 MHz"
        ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> "80+80 MHz"
        else -> if (Build.VERSION.SDK_INT >= 33 && r.channelWidth == 5) "320 MHz" else "—"
    }
}
