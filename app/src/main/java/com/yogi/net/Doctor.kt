package com.yogi.net

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

/** One result of the check-up: what we found, and what to do about it. */
class Finding(val level: Level, val area: String, val title: String, val detail: String, val fix: String = "")

/**
 * The one-tap check-up. Walks the path a packet takes — Wi-Fi signal → IP address → router → DNS → internet —
 * and explains in plain words where it breaks.
 */
object Doctor {
    class Report(val findings: List<Finding>, val score: Int, val verdict: String, val snap: Snapshot)

    private val PUBLIC_DNS = listOf("1.1.1.1" to "Cloudflare", "8.8.8.8" to "Google")

    fun run(c: Context, stop: AtomicBoolean, step: (String) -> Unit): Report {
        val f = ArrayList<Finding>()
        step("Reading connection…")
        val s = NetInfo.snapshot(c)

        // 1 — is there any connection at all?
        if (!s.connected) {
            f.add(Finding(Level.BAD, "Connection", "Not connected to any network",
                if (s.wifiOn) "Wi-Fi is on but not joined to a network." else "Wi-Fi is off and there is no mobile data.",
                "Turn on Wi-Fi and join your network, or switch on mobile data. Check that airplane mode is off."))
            return finish(f, s)
        }
        f.add(Finding(Level.OK, "Connection", "Connected by ${s.type}", "Interface ${s.iface}"))
        if (s.vpn) f.add(Finding(Level.INFO, "Connection", "A VPN is active",
            "All traffic goes through the VPN, which can slow things down or block local devices.",
            "If something fails, turn the VPN off and test again."))
        if (s.proxy.isNotEmpty()) f.add(Finding(Level.INFO, "Connection", "A proxy is set: ${s.proxy}",
            "Web traffic is sent through a proxy.", "Remove it in Wi-Fi settings → network → Advanced if you didn't set it."))

        // 2 — Wi-Fi radio
        s.wifi?.let { w ->
            val q = quality(w.rssi)
            when {
                w.rssi >= -67 -> f.add(Finding(Level.OK, "Wi-Fi", "Signal ${signalWord(w.rssi)} (${w.rssi} dBm, $q%)", "${w.band}, channel ${w.channel}"))
                w.rssi >= -78 -> f.add(Finding(Level.WARN, "Wi-Fi", "Signal is only ${signalWord(w.rssi).lowercase()} (${w.rssi} dBm)",
                    "Pages may load slowly and calls may break up.",
                    "Move closer to the router, remove obstacles (walls, metal, water tanks) or add a mesh/repeater."))
                else -> f.add(Finding(Level.BAD, "Wi-Fi", "Signal is very weak (${w.rssi} dBm)",
                    "The connection will drop often.", "Get much closer to the router or use a repeater/mesh point."))
            }
            if (w.band == "2.4 GHz" && w.rssi > -60) f.add(Finding(Level.INFO, "Wi-Fi", "You're on 2.4 GHz with a strong signal",
                "2.4 GHz is slower and more crowded.", "If your router also has 5 GHz, join that network for more speed."))
            if (w.linkMbps in 1..19) f.add(Finding(Level.WARN, "Wi-Fi", "Low link speed: ${w.linkMbps} Mbps",
                "The phone and router are only talking at ${w.linkMbps} Mbps.", "Usually caused by weak signal or interference; move closer."))
            if (w.security.startsWith("Open")) f.add(Finding(Level.WARN, "Security", "This Wi-Fi has no password",
                "Others nearby can see unencrypted traffic.", "Use a VPN on open networks, or set WPA2/WPA3 on your own router."))
            if (w.security.startsWith("WEP")) f.add(Finding(Level.BAD, "Security", "This Wi-Fi uses WEP",
                "WEP can be broken in minutes.", "Change the router to WPA2 or WPA3."))
            if (!s.locationOk) f.add(Finding(Level.INFO, "Wi-Fi", "Wi-Fi name hidden from the app",
                "Android only shares the network name and nearby networks after location permission.", "Allow location on the Status tab."))
        }

        // 3 — IP address
        val ip = s.ip
        when {
            ip == null && s.type == "Mobile data" -> f.add(Finding(Level.INFO, "Address", "No IPv4 address (IPv6-only mobile network)", s.ipv6.joinToString(", ")))
            ip == null -> {
                f.add(Finding(Level.BAD, "Address", "No IP address", "The network didn't give this phone an address.",
                    "Turn Wi-Fi off and on. If it keeps happening, restart the router."))
                return finish(f, s)
            }
            s.apipa -> {
                f.add(Finding(Level.BAD, "Address", "Router didn't give an address (DHCP failed)",
                    "This phone gave itself $ip, which means the router's DHCP service didn't answer.",
                    "Forget the network and join again; restart the router. A full DHCP list on the router also causes this."))
                return finish(f, s)
            }
            else -> f.add(Finding(Level.OK, "Address", "IP address $ip/${s.prefix}",
                (if (s.dhcpServer != null) "Given by DHCP server ${s.dhcpServer}" else "Set by hand (static) or unknown") +
                    if (s.leaseSec > 0) " · lease ${s.leaseSec / 3600} h" else ""))
        }

        // 4 — router / gateway
        var gwStats: Probe.PingStats? = null
        val gw = s.gateway
        if (gw != null && s.type != "Mobile data") {
            if (stop.get()) return finish(f, s)
            step("Pinging the router $gw…")
            val st = Probe.ping(gw, 8, 1, 0.25)
            gwStats = st
            when {
                st.received == 0 -> {
                    // some routers ignore ping: try its DNS and web ports before blaming it
                    val tcp = maxOf(Probe.tcpTime(gw, 53, 1500), Probe.tcpTime(gw, 80, 1500), Probe.tcpTime(gw, 443, 1500))
                    if (tcp >= 0) f.add(Finding(Level.OK, "Router", "Router $gw is reachable", "It ignores ping but answers on its ports (${ms(tcp)})."))
                    else f.add(Finding(Level.BAD, "Router", "Can't reach the router ($gw)",
                        "Connected to Wi-Fi but the router does not answer.",
                        "Restart the router (unplug 30 s). If only this phone fails, forget the network and rejoin — it can also mean an IP conflict."))
                }
                st.loss >= 25 -> f.add(Finding(Level.BAD, "Router", "Router drops ${st.loss.toInt()}% of packets",
                    "Average ${ms(st.avg)}, jitter ${ms(st.jitter)}.", "Interference or a busy router. Move closer, change the Wi-Fi channel, or restart the router."))
                st.loss > 0 || st.avg > 30 -> f.add(Finding(Level.WARN, "Router", "Router link is a bit unstable",
                    "Loss ${st.loss.toInt()}%, average ${ms(st.avg)}, jitter ${ms(st.jitter)}.", "Fine for browsing; video calls may stutter. Try 5 GHz or a better spot."))
                else -> f.add(Finding(Level.OK, "Router", "Router answers fast (${ms(st.avg)})", "0% loss, jitter ${ms(st.jitter)}"))
            }
        } else if (gw == null && s.type != "Mobile data") {
            f.add(Finding(Level.BAD, "Router", "No gateway (router) address", "The network gave no default route.", "Rejoin the network or restart the router."))
        }

        // 5 — IP conflict signs
        f.add(conflictCheck(s, gwStats))

        // 6 — DNS
        if (stop.get()) return finish(f, s)
        step("Testing DNS servers…")
        val sysDns = s.dns.filter { !it.contains(':') }.ifEmpty { s.dns }
        val sysAnswers = sysDns.map { it to Dns.tryQuery(it, "google.com", 1, 2500) }
        val pubAnswers = PUBLIC_DNS.map { it to Dns.tryQuery(it.first, "google.com", 1, 2500) }
        val sysOk = sysAnswers.filter { it.second?.ok == true }
        val pubOk = pubAnswers.any { it.second?.ok == true }
        when {
            s.privateDns.startsWith("On") && sysOk.isEmpty() && pubOk -> f.add(Finding(Level.WARN, "DNS", "Private DNS may be the problem",
                "${s.privateDns}. Normal DNS servers can't be checked separately while it's on.",
                "If sites don't open, set Private DNS to Automatic or to one.one.one.one."))
            sysDns.isEmpty() -> f.add(Finding(Level.WARN, "DNS", "No DNS servers given by the network", "", "Set Private DNS to one.one.one.one or dns.google."))
            sysOk.isEmpty() && pubOk -> f.add(Finding(Level.BAD, "DNS", "Your DNS servers don't answer",
                "${sysDns.joinToString(", ")} gave no answer, but Cloudflare/Google DNS work.",
                "Settings → Network → Private DNS → enter one.one.one.one (or dns.google). Or change DNS on the router."))
            sysOk.isEmpty() && !pubOk -> f.add(Finding(Level.BAD, "DNS", "No DNS server answers at all",
                "Neither your DNS nor public DNS replied.", "This points to no internet behind the router (see below)."))
            else -> {
                val best = sysOk.minByOrNull { it.second!!.ms }!!
                val slow = best.second!!.ms > 150
                f.add(Finding(if (slow) Level.WARN else Level.OK, "DNS",
                    if (slow) "DNS is slow (${ms(best.second!!.ms)})" else "DNS works (${ms(best.second!!.ms)} via ${best.first})",
                    sysAnswers.joinToString(" · ") { (srv, a) -> "$srv: ${if (a == null) "no reply" else if (a.ok) ms(a.ms) else a.rcodeText}" },
                    if (slow) "Faster DNS: Private DNS → one.one.one.one" else ""))
            }
        }

        // 7 — internet
        if (stop.get()) return finish(f, s)
        step("Checking the internet…")
        val chk = Probe.internetCheck()
        val https = Probe.httpsCheck()
        when {
            chk != null && chk.first == 204 -> f.add(Finding(Level.OK, "Internet", "Internet works", "Reply in ${ms(chk.second)}" +
                if (https >= 0) ", secure sites ${ms(https)}" else ""))
            chk != null -> f.add(Finding(Level.WARN, "Internet", "A sign-in page is blocking the internet",
                "The network answered with code ${chk.first} instead of passing traffic (hotel, college or ISP login page).",
                "Open the browser and sign in or accept the terms on that page."))
            https >= 0 -> f.add(Finding(Level.WARN, "Internet", "Internet works only for secure sites",
                "Plain HTTP is blocked or filtered.", "Usually harmless; a firewall or ISP filter may be in the way."))
            else -> {
                val ipOnly = Probe.tcpTime("1.1.1.1", 443, 3000)
                if (ipOnly >= 0) f.add(Finding(Level.BAD, "Internet", "Internet reachable by number but not by name",
                    "1.1.1.1 answers (${ms(ipOnly)}) but web checks fail: a DNS or filtering problem.",
                    "Set Private DNS to one.one.one.one and try again."))
                else f.add(Finding(Level.BAD, "Internet", "Connected to the router, but no internet",
                    "Nothing outside your network answers.",
                    "Restart the router and ONU/modem. Check the fibre/cable lights (LOS red = line problem). Then call your ISP."))
            }
        }

        // 8 — quality to the outside world
        if (stop.get()) return finish(f, s)
        step("Measuring latency and packet loss…")
        val ext = Probe.ping("1.1.1.1", 10, 2, 0.25)
        if (ext.received > 0) {
            val lvl = when { ext.loss >= 10 || ext.avg > 200 -> Level.BAD; ext.loss > 0 || ext.avg > 100 || ext.jitter > 30 -> Level.WARN; else -> Level.OK }
            f.add(Finding(lvl, "Quality", "Internet latency ${ms(ext.avg)}, loss ${ext.loss.toInt()}%, jitter ${ms(ext.jitter)}",
                when (lvl) { Level.OK -> "Good for games and video calls."; Level.WARN -> "OK for browsing; calls and games may lag."; else -> "Calls, games and video will struggle." },
                if (lvl == Level.OK) "" else "If the router link above is fine, the delay is in your ISP. Try again later or report it."))
        }

        // 9 — IPv6
        val v6 = s.ipv6.any { it.contains("global") }
        if (v6) {
            val t = Probe.tcpTime("2606:4700:4700::1111", 443, 3000)
            f.add(if (t >= 0) Finding(Level.OK, "IPv6", "IPv6 works (${ms(t)})", "Your network supports the newer internet protocol.")
            else Finding(Level.INFO, "IPv6", "IPv6 address but no IPv6 internet", "Harmless: apps fall back to IPv4."))
        } else f.add(Finding(Level.INFO, "IPv6", "No IPv6", "Your network uses IPv4 only. That's normal for many ISPs."))

        // 10 — crowded channel
        s.wifi?.let { w ->
            val scan = NetInfo.scan(c)
            if (scan.isNotEmpty()) {
                val near = scan.filter { NetInfo.band(it.frequency) == w.band && Math.abs(NetInfo.channel(it.frequency) - w.channel) <= (if (w.band == "2.4 GHz") 4 else 0) && !it.BSSID.equals(w.bssid, true) && it.level > -80 }
                if (near.size >= 6) f.add(Finding(Level.WARN, "Wi-Fi", "Crowded channel: ${near.size} other networks near channel ${w.channel}",
                    "They share the airtime with you.", "Open the Wi-Fi tab to see the best channel, then set it on your router."))
                else f.add(Finding(Level.OK, "Wi-Fi", "Channel ${w.channel} isn't crowded", "${near.size} other networks overlap."))
            }
        }

        if (s.metered) f.add(Finding(Level.INFO, "Connection", "This connection is metered", "Android saves data on it (updates may wait)."))
        return finish(f, s)
    }

    /**
     * Android doesn't let apps read the ARP table, so a true duplicate-address test isn't possible.
     * These are the tell-tale signs instead.
     */
    fun conflictCheck(s: Snapshot, gw: Probe.PingStats?): Finding {
        val signs = ArrayList<String>()
        if (s.apipa) signs.add("self-assigned 169.254 address")
        if (s.wifi != null && s.dhcpServer == null) signs.add("IP set by hand (static) — the router may give the same address to another device")
        if (gw != null && gw.received in 1 until gw.sent && gw.loss >= 25) signs.add("router replies come and go (${gw.loss.toInt()}% loss)")
        if (gw != null && gw.received == 0) signs.add("router does not answer at all")
        val ip = s.ip
        if (ip != null && s.gateway != null && !s.gateway.contains(':') && !Calcs.sameSubnet(ip, s.gateway, s.prefix))
            signs.add("router ${s.gateway} is outside your subnet $ip/${s.prefix}")
        if (ip != null && ip == s.gateway) signs.add("your address equals the router's address!")
        return when {
            signs.isEmpty() -> Finding(Level.OK, "IP conflict", "No signs of an IP address conflict",
                "Address from DHCP, router answers steadily.")
            signs.size == 1 && signs[0].startsWith("IP set by hand") -> Finding(Level.INFO, "IP conflict", "Static IP: conflicts possible",
                signs[0], "Prefer DHCP, or reserve this address for your phone in the router's DHCP settings.")
            else -> Finding(Level.WARN, "IP conflict", "Possible IP conflict", signs.joinToString("; ") + ".",
                "Forget the network and rejoin. If you use a static IP, pick one outside the router's DHCP range. Check the router's device list for the same address twice.")
        }
    }

    private fun finish(f: List<Finding>, s: Snapshot): Report {
        var score = 100
        for (x in f) score -= when (x.level) { Level.BAD -> 30; Level.WARN -> 10; else -> 0 }
        score = score.coerceIn(0, 100)
        val bad = f.firstOrNull { it.level == Level.BAD }
        val warn = f.firstOrNull { it.level == Level.WARN }
        val verdict = when {
            bad != null -> "Problem found: ${bad.title}"
            warn != null -> "Working, with a warning: ${warn.title}"
            else -> "Everything looks healthy 🎉"
        }
        return Report(f, score, verdict, s)
    }
}
