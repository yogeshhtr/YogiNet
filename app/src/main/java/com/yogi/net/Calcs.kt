package com.yogi.net

import java.security.SecureRandom
import kotlin.math.log2
import kotlin.math.pow

/** Pure helpers: subnet maths and password strength. */
object Calcs {

    class Subnet(
        val ip: String, val prefix: Int, val mask: String, val wildcard: String, val network: String, val broadcast: String,
        val first: String, val last: String, val hosts: Long, val cls: String, val private: Boolean, val binaryMask: String
    )

    /** "192.168.1.10/24", "192.168.1.10 255.255.255.0" or just "192.168.1.10" (/24). */
    fun subnet(text: String): Subnet {
        val t = text.trim()
        val ip: String
        var prefix: Int
        when {
            t.contains('/') -> { ip = t.substringBefore('/').trim(); prefix = t.substringAfter('/').trim().toInt() }
            t.contains(' ') -> {
                ip = t.substringBefore(' ').trim()
                prefix = maskToPrefix(t.substringAfter(' ').trim())
            }
            else -> { ip = t; prefix = 24 }
        }
        if (!validIp(ip)) throw IllegalArgumentException("'$ip' is not an IPv4 address")
        if (prefix !in 0..32) throw IllegalArgumentException("Prefix must be 0–32")
        val v = Lan.ipToInt(ip)
        val m = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val net = v and m
        val bc = net or (m.inv() and 0xFFFFFFFFL)
        val hosts = when (prefix) { 32 -> 1L; 31 -> 2L; else -> (bc - net - 1) }
        val first = if (prefix >= 31) net else net + 1
        val last = if (prefix >= 31) bc else bc - 1
        val a = (v shr 24).toInt()
        val cls = when {
            a < 128 -> "A"; a < 192 -> "B"; a < 224 -> "C"; a < 240 -> "D (multicast)"; else -> "E (reserved)"
        }
        val b = (v shr 16 and 255).toInt()
        val private = a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127)
        val bin = (0 until 32).joinToString("") { if ((m shr (31 - it)) and 1L == 1L) "1" else "0" }.chunked(8).joinToString(".")
        return Subnet(ip, prefix, Lan.intToIp(m), Lan.intToIp(m.inv() and 0xFFFFFFFFL), Lan.intToIp(net), Lan.intToIp(bc),
            Lan.intToIp(first), Lan.intToIp(last), hosts, cls, private, bin)
    }

    fun validIp(s: String): Boolean {
        val p = s.split('.')
        return p.size == 4 && p.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) && it.toInt() in 0..255 }
    }

    fun maskToPrefix(mask: String): Int {
        if (!validIp(mask)) throw IllegalArgumentException("'$mask' is not a mask")
        val v = Lan.ipToInt(mask)
        val n = java.lang.Long.bitCount(v)
        val expect = if (n == 0) 0L else (0xFFFFFFFFL shl (32 - n)) and 0xFFFFFFFFL
        if (v != expect) throw IllegalArgumentException("'$mask' is not a valid mask (ones must come first)")
        return n
    }

    /** Is [ip] inside the subnet [net]/[prefix]? */
    fun sameSubnet(a: String, b: String, prefix: Int): Boolean {
        val m = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        return (Lan.ipToInt(a) and m) == (Lan.ipToInt(b) and m)
    }

    // ------------------------------------------------------------ passwords

    class Strength(val bits: Double, val score: Int, val word: String, val crack: String, val tips: List<String>)

    private val COMMON = setOf(
        "password", "12345678", "123456789", "1234567890", "qwerty123", "11111111", "00000000", "password1",
        "iloveyou", "admin123", "nepal123", "kathmandu", "welcome1", "abc12345", "88888888", "asdfghjk", "qwertyui",
        "987654321", "1q2w3e4r", "internet", "wifi1234", "admin", "12345", "123456", "qwerty"
    )

    fun strength(p: String): Strength {
        val tips = ArrayList<String>()
        var pool = 0
        if (p.any { it.isLowerCase() }) pool += 26 else tips.add("Add small letters")
        if (p.any { it.isUpperCase() }) pool += 26 else tips.add("Add CAPITAL letters")
        if (p.any { it.isDigit() }) pool += 10 else tips.add("Add numbers")
        if (p.any { !it.isLetterOrDigit() }) pool += 33 else tips.add("Add symbols like ! @ # %")
        if (p.length < 12) tips.add("Use 12 or more characters (yours: ${p.length})")
        var bits = if (pool == 0) 0.0 else p.length * log2(pool.toDouble())
        // repeated characters and patterns are weaker than they look
        val unique = p.toSet().size
        if (unique < p.length / 2) { bits *= 0.6; tips.add("Too many repeated characters") }
        if (Regex("(0123|1234|2345|3456|4567|5678|6789|abcd|qwer|asdf|zxcv)", RegexOption.IGNORE_CASE).containsMatchIn(p)) {
            bits *= 0.7; tips.add("Avoid sequences like 1234 or qwer")
        }
        if (p.lowercase() in COMMON || COMMON.any { p.lowercase().contains(it) && it.length >= 6 }) {
            bits = minOf(bits, 10.0); tips.add(0, "This is one of the most common passwords!")
        }
        val score = when { bits < 28 -> 0; bits < 40 -> 1; bits < 60 -> 2; bits < 80 -> 3; else -> 4 }
        val word = listOf("Very weak", "Weak", "OK", "Strong", "Very strong")[score]
        // offline guessing at 10 billion tries per second (a strong GPU attacking a captured Wi-Fi handshake)
        val seconds = 2.0.pow(bits) / 2 / 1e10
        return Strength(bits, score, word, duration(seconds), tips)
    }

    fun duration(s: Double): String = when {
        s < 1 -> "instantly"
        s < 60 -> "${s.toInt()} seconds"
        s < 3600 -> "${(s / 60).toInt()} minutes"
        s < 86400 -> "${(s / 3600).toInt()} hours"
        s < 86400 * 365.0 -> "${(s / 86400).toInt()} days"
        s < 86400 * 365.0 * 1000 -> "${(s / 86400 / 365).toInt()} years"
        s < 86400 * 365.0 * 1e6 -> "${(s / 86400 / 365 / 1000).toInt()} thousand years"
        else -> "millions of years+"
    }

    private val rnd = SecureRandom()

    /** A random password; avoids look-alike characters (0/O, 1/l/I) so it's easy to type on a TV. */
    fun generate(len: Int = 16, symbols: Boolean = true): String {
        val lower = "abcdefghijkmnopqrstuvwxyz"
        val upper = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        val digits = "23456789"
        val sym = "!@#\$%&*?-_+="
        val all = lower + upper + digits + if (symbols) sym else ""
        val chars = ArrayList<Char>()
        chars.add(lower[rnd.nextInt(lower.length)])
        chars.add(upper[rnd.nextInt(upper.length)])
        chars.add(digits[rnd.nextInt(digits.length)])
        if (symbols) chars.add(sym[rnd.nextInt(sym.length)])
        while (chars.size < len) chars.add(all[rnd.nextInt(all.length)])
        chars.shuffle(rnd)
        return chars.joinToString("")
    }

    /** Easy-to-remember passphrase: four words and a number. */
    fun passphrase(): String {
        val words = listOf("mountain", "river", "tiger", "momo", "cloud", "temple", "yak", "rhino", "lake", "summit", "garden",
            "silver", "monsoon", "tea", "lotus", "falcon", "valley", "thunder", "bamboo", "copper", "stone", "maple", "ocean",
            "rocket", "pepper", "bridge", "candle", "forest", "planet", "ginger", "orange", "panda", "violet", "comet")
        return (0 until 4).joinToString("-") { words[rnd.nextInt(words.size)].replaceFirstChar { c -> c.uppercase() } } + "-" + (10 + rnd.nextInt(90))
    }

    /** The text inside a Wi-Fi QR code: WIFI:T:WPA;S:name;P:pass;; with the special characters escaped. */
    fun wifiQrText(ssid: String, pass: String, security: String, hidden: Boolean): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")
        val t = when (security) { "WEP" -> "WEP"; "Open" -> "nopass"; else -> "WPA" }
        val p = if (t == "nopass") "" else "P:${esc(pass)};"
        return "WIFI:T:$t;S:${esc(ssid)};$p${if (hidden) "H:true;" else ""};"
    }
}
