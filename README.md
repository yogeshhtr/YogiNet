# Yogi Net 🩺📶

<img src="icon_preview.png" width="120" align="right" />

**Network Doctor in your pocket.** One tap finds what's wrong with your Wi-Fi or internet and tells you how to fix
it in plain words. It also shows everything about your connection and includes a full network toolbox. No ads, no
account, and nothing about your network is stored anywhere else.

## 🩺 Doctor: one-tap check-up
Follows the path your data takes and finds where it breaks:
1. Is there a connection at all (Wi-Fi, mobile data, VPN, proxy)?
2. **Wi-Fi signal** strength, band, link speed, open/WEP security warnings
3. **IP address**: missing, or a self-assigned 169.254 address (DHCP failed)
4. **Gateway/router**: 8 pings for reachability, loss and jitter (and a TCP fallback for routers that ignore ping)
5. **IP conflict signs**: static IP, gateway outside your subnet, replies that come and go, your address equal to the router's
6. **DNS**: tests each of *your* DNS servers directly, compares them with Cloudflare/Google, and checks Private DNS
7. **Internet**: works / sign-in (captive) page / HTTPS only / reachable by IP but not by name / no internet behind the router
8. **Quality**: latency, packet loss and jitter to the internet
9. **IPv6** support
10. **Crowded channel** detection

You get a score out of 100, a verdict, a 💡 fix for every problem, a shareable report and a history of check-ups.

## 📶 Status: everything about your connection
* Live download/upload speed meter, a live signal graph, and data used since the phone started.
* **Wi-Fi**: name (SSID), router MAC (BSSID), signal (dBm, %, bars), link speed (send/receive/maximum),
  frequency, band, channel, Wi-Fi standard (4/5/6/7), security type (WPA2/WPA3…), hidden network, MAC randomisation.
* **IP**: IPv4 with mask, network, broadcast and usable range, gateway, DNS servers, Private DNS, DHCP server,
  lease time, MTU, search domain, IPv6 addresses (global/link-local/private).
* **Public IP**: ISP, ASN, approximate city/country, nearest Cloudflare data centre, and a CGNAT check.
* Mobile operator, SIM and 4G/5G type, every network interface, and phone model and Android version.
* Long-press any card to copy it, or copy everything at once.

## 📡 Wi-Fi
* Nearby networks with signal, band, channel, width, security, WPS and approximate distance.
* **Channel map** for 2.4/5/6 GHz showing which networks overlap.
* **Best channel** recommendation for your router (1/6/11 on 2.4 GHz, non-radar channels on 5 GHz).
* **Signal meter**: walk around the house to find the best spot, with your best reading remembered.

## 🛠️ Tools (14)
| Tool | |
|---|---|
| 📍 Ping | live replies, loss, jitter, min/avg/max, verdict |
| 🗺️ Traceroute | every hop, names, flags big jumps in delay |
| 🏠 Devices on my Wi-Fi | scans the network: phones, PCs (with Windows names), iPhones, TVs/Chromecast, cameras, printers, NAS, with open services and risky ports |
| 🔎 DNS lookup | A, AAAA, MX, TXT, NS, CNAME, SOA, CAA, PTR (reverse), against any server |
| 🏁 DNS speed test | your DNS vs Cloudflare, Google, Quad9, OpenDNS, AdGuard; tells you how to switch |
| 🚪 Port scanner | common ports, ranges, or all 65535, with service names and risk warnings |
| 🌐 Website check | status code, response time, redirects, headers, **SSL certificate** and expiry |
| 🔑 Wi-Fi password | how to view the saved password, **QR code to share Wi-Fi**, strength meter, generator |
| 🛜 Router page | opens your router's admin page and lists the services it exposes |
| 🧮 Subnet calculator | mask, wildcard, network, broadcast, range, hosts, class, binary |
| 🌍 IP lookup | where any IP or website is hosted |
| 📇 Whois | domain owner, dates and name servers (via IANA referral) |
| ⏰ Wake-on-LAN | switch on a PC by its MAC address |
| 📜 Connection log | when the connection dropped or came back, and past speed tests |

## ⚡ Speed
Ping, jitter, download (4 streams) and upload (3 streams) against Cloudflare, shown on a live speedometer. It then
tells you what the speed is good for (HD/4K video, calls, games) and keeps a history.

## About the Wi-Fi password
Since **Android 10**, apps are not allowed to read saved Wi-Fi passwords; only rooted phones can. Yogi Net doesn't
pretend otherwise. It opens Android's own **Wi-Fi → Share** screen, which shows the password and a QR code after your
fingerprint. It can also make a QR code so guests can join without typing.

## Permissions
* **Location**: Android requires it before any app can see the Wi-Fi name, BSSID or nearby networks.
  Your location itself is never read, stored or sent.
* **Phone state**: only to show 4G/5G. **Nearby Wi-Fi devices** (Android 13+): for scanning.
* The Status tab contacts Cloudflare (or ip-api.com) to learn your public IP. The speed test uses speed.cloudflare.com.

## Building
Put this folder in its own GitHub repository. **Actions** runs the unit tests (`NetTest.kt`), builds **YogiNet.apk**
and publishes it as Release `vNN`.
* Package `com.yogi.net`, Android 6.0+. Signed with the same key as the other Yogi apps.
* Libraries: AndroidX core/appcompat and ZXing core (for the QR code). The DNS client, NetBIOS lookup, LAN scanner,
  traceroute and speed test are written from scratch in this repo.
