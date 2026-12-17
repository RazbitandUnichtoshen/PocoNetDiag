package com.netdoctor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket

class NetworkSampler(
    context: Context,
    private val tracker: NetworkSessionTracker,
    private val log: DiagnosticLog
) {
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    suspend fun run(durationMillis: Long, onSample: (String) -> Unit) {
        val started = SystemClock.elapsedRealtime()
        var nextProbeAt = started
        while (SystemClock.elapsedRealtime() - started < durationMillis) {
            val elapsed = SystemClock.elapsedRealtime()
            val session = tracker.snapshot()
            val active = connectivity.activeNetwork
            val caps = active?.let { connectivity.getNetworkCapabilities(it) }
            val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            val record = JSONObject()
                .put("record_type", "sample")
                .put("timestamp_epoch_ms", System.currentTimeMillis())
                .put("elapsed_realtime_ms", elapsed)
                .put("session_id", session?.sessionId ?: JSONObject.NULL)
                .put("transport", session?.transport ?: "unknown")
                .put("vpn_active", vpn)

            if (elapsed >= nextProbeAt) {
                val probes = withContext(Dispatchers.IO) {
                    listOf(
                        tcpProbe("1.1.1.1", 443, 1800),
                        tcpProbe("8.8.8.8", 53, 1800),
                        dnsProbe("example.com")
                    )
                }
                record.put("tcp_cloudflare_443_ms", probes[0] ?: JSONObject.NULL)
                record.put("tcp_google_dns_53_ms", probes[1] ?: JSONObject.NULL)
                record.put("dns_example_ms", probes[2] ?: JSONObject.NULL)
                nextProbeAt = elapsed + 10_000L
            }
            log.append(record)
            val first = record.opt("tcp_cloudflare_443_ms").let { if (it == JSONObject.NULL) "—" else it.toString() }
            val second = record.opt("tcp_google_dns_53_ms").let { if (it == JSONObject.NULL) "—" else it.toString() }
            val dns = record.opt("dns_example_ms").let { if (it == JSONObject.NULL) "—" else it.toString() }
            onSample("[${session?.transport ?: "нет сети"}] VPN=${if (vpn) "вкл" else "выкл"} · CF443=${first} ms · DNS53=${second} ms · resolve=${dns} ms")
            delay(1000)
        }
    }

    private fun dnsProbe(host: String): Long? {
        val started = SystemClock.elapsedRealtime()
        return try {
            withContext(Dispatchers.IO) { java.net.InetAddress.getAllByName(host) }
            SystemClock.elapsedRealtime() - started
        } catch (_: Exception) {
            null
        }
    }

    private fun tcpProbe(host: String, port: Int, timeoutMs: Int): Long? {
        val started = SystemClock.elapsedRealtime()
        return try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            SystemClock.elapsedRealtime() - started
        } catch (_: Exception) {
            null
        }
    }
}
