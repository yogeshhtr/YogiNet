package com.yogi.net

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Internet speed test against Cloudflare's speed servers (speed.cloudflare.com). */
object Speed {
    class Result(val pingMs: Double, val jitterMs: Double, val downBps: Double, val upBps: Double, val server: String)

    private const val BASE = "https://speed.cloudflare.com"

    /** Latency: time to the first byte of tiny requests. */
    fun latency(stop: AtomicBoolean, n: Int = 10): Pair<Double, Double> {
        val times = ArrayList<Double>()
        for (i in 0 until n) {
            if (stop.get()) break
            try {
                val t0 = System.nanoTime()
                val c = URL("$BASE/__down?bytes=0").openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 5000
                c.useCaches = false
                c.inputStream.use { it.read() }
                val t = (System.nanoTime() - t0) / 1e6
                c.disconnect()
                if (i > 0) times.add(t)   // first one includes the TLS handshake
            } catch (_: Exception) {}
        }
        if (times.isEmpty()) return -1.0 to 0.0
        val sorted = times.sorted()
        val ping = sorted[sorted.size / 2]
        val jitter = if (times.size < 2) 0.0 else (1 until times.size).map { Math.abs(times[it] - times[it - 1]) }.average()
        return ping to jitter
    }

    /** Downloads with [streams] connections for [seconds]; [onRate] gets live bits/second. */
    fun download(stop: AtomicBoolean, seconds: Double = 10.0, streams: Int = 4, onRate: (Double) -> Unit): Double =
        transfer(stop, seconds, streams, onRate) { counter, end ->
            while (System.nanoTime() < end && !stop.get()) {
                val c = URL("$BASE/__down?bytes=25000000").openConnection() as HttpURLConnection
                c.connectTimeout = 6000
                c.readTimeout = 6000
                c.useCaches = false
                try {
                    c.inputStream.use { s ->
                        val buf = ByteArray(64 * 1024)
                        while (System.nanoTime() < end && !stop.get()) {
                            val n = s.read(buf)
                            if (n < 0) break
                            counter.addAndGet(n.toLong())
                        }
                    }
                } finally {
                    c.disconnect()
                }
            }
        }

    fun upload(stop: AtomicBoolean, seconds: Double = 8.0, streams: Int = 3, onRate: (Double) -> Unit): Double {
        val chunk = ByteArray(1024 * 1024) { (it * 31).toByte() }
        return transfer(stop, seconds, streams, onRate) { counter, end ->
            while (System.nanoTime() < end && !stop.get()) {
                val c = URL("$BASE/__up").openConnection() as HttpURLConnection
                c.connectTimeout = 6000
                c.readTimeout = 10000
                c.doOutput = true
                c.requestMethod = "POST"
                c.setFixedLengthStreamingMode(chunk.size * 4)
                c.setRequestProperty("Content-Type", "application/octet-stream")
                try {
                    c.outputStream.use { o ->
                        for (k in 0 until 4) {
                            if (System.nanoTime() >= end || stop.get()) break
                            // write in slices so the count grows smoothly
                            var off = 0
                            while (off < chunk.size) {
                                val len = minOf(64 * 1024, chunk.size - off)
                                o.write(chunk, off, len)
                                counter.addAndGet(len.toLong())
                                off += len
                            }
                        }
                    }
                    c.responseCode
                } catch (_: Exception) {
                } finally {
                    c.disconnect()
                }
            }
        }
    }

    private fun transfer(stop: AtomicBoolean, seconds: Double, streams: Int, onRate: (Double) -> Unit,
                         work: (AtomicLong, Long) -> Unit): Double {
        val counter = AtomicLong()
        val start = System.nanoTime()
        val end = start + (seconds * 1e9).toLong()
        val threads = (0 until streams).map {
            Thread { try { work(counter, end) } catch (_: Exception) {} }.also { it.start() }
        }
        // skip the first 1.5 s (TCP slow start) when measuring the final speed
        val warm = start + 1_500_000_000L
        var warmBytes = -1L
        var lastBytes = 0L
        var lastT = start
        while (System.nanoTime() < end && !stop.get()) {
            Thread.sleep(250)
            val t = System.nanoTime()
            val b = counter.get()
            if (warmBytes < 0 && t >= warm) warmBytes = b
            onRate((b - lastBytes) * 8 / ((t - lastT) / 1e9))
            lastBytes = b
            lastT = t
        }
        threads.forEach { it.join(3000) }
        val total = counter.get()
        val t = System.nanoTime()
        return if (warmBytes >= 0 && t > warm) (total - warmBytes) * 8 / ((t - warm) / 1e9) else total * 8 / ((t - start) / 1e9)
    }
}
