package com.netdoctor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class NetworkSampler(
    context: Context,
    private val tracker: NetworkSessionTracker,
    private val log: DiagnosticLog
) {
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val tcpDnsRunning = AtomicBoolean(false)
    private val tlsHttpsRunning = AtomicBoolean(false)

    @Volatile
    private var lastProbeSummary = "Проверки ещё не завершены"

    suspend fun run(durationMillis: Long, onSample: (String) -> Unit) = coroutineScope {
        val started = SystemClock.elapsedRealtime()
        var nextTcpDnsAt = started
        var nextTlsHttpsAt = started + 30_000L

        while (SystemClock.elapsedRealtime() - started < durationMillis) {
            val elapsed = SystemClock.elapsedRealtime()
            val session = tracker.snapshot()
            val active = connectivity.activeNetwork
            val caps = active?.let { connectivity.getNetworkCapabilities(it) }
            val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

            log.append(JSONObject()
                .put("record_type", "sample")
                .put("timestamp_epoch_ms", System.currentTimeMillis())
                .put("elapsed_realtime_ms", elapsed)
                .put("session_id", session?.sessionId ?: JSONObject.NULL)
                .put("transport", session?.transport ?: "unknown")
                .put("vpn_active", vpn))

            if (elapsed >= nextTcpDnsAt) {
                nextTcpDnsAt = elapsed + TCP_DNS_INTERVAL_MS
                if (tcpDnsRunning.compareAndSet(false, true)) {
                    val probeSession = session
                    launch(Dispatchers.IO) {
                        try {
                            val probeStarted = System.currentTimeMillis()
                            val cf = tcpProbe("1.1.1.1", 443, 1800)
                            val googleDns = tcpProbe("8.8.8.8", 53, 1800)
                            val dns = dnsProbe("example.com")
                            val result = JSONObject()
                                .put("record_type", "tcp_dns_probe")
                                .put("timestamp_epoch_ms", System.currentTimeMillis())
                                .put("probe_started_epoch_ms", probeStarted)
                                .put("session_id", probeSession?.sessionId ?: JSONObject.NULL)
                                .put("transport", probeSession?.transport ?: "unknown")
                                .put("tcp_cloudflare_443_ms", cf ?: JSONObject.NULL)
                                .put("tcp_google_dns_53_ms", googleDns ?: JSONObject.NULL)
                                .put("dns_example_ms", dns ?: JSONObject.NULL)
                            log.append(result)
                            lastProbeSummary = "CF443=${cf ?: "—"} ms · DNS53=${googleDns ?: "—"} ms · DNS=${dns ?: "—"} ms"
                        } catch (e: Exception) {
                            log.append(JSONObject()
                                .put("record_type", "probe_error")
                                .put("timestamp_epoch_ms", System.currentTimeMillis())
                                .put("probe", "tcp_dns")
                                .put("error", e.javaClass.simpleName))
                        } finally {
                            tcpDnsRunning.set(false)
                        }
                    }
                } else {
                    log.append(JSONObject()
                        .put("record_type", "probe_skipped")
                        .put("timestamp_epoch_ms", System.currentTimeMillis())
                        .put("probe", "tcp_dns")
                        .put("reason", "previous_probe_still_running"))
                }
            }

            if (elapsed >= nextTlsHttpsAt) {
                nextTlsHttpsAt = elapsed + TLS_HTTPS_INTERVAL_MS
                if (tlsHttpsRunning.compareAndSet(false, true)) {
                    val probeSession = session
                    launch(Dispatchers.IO) {
                        try {
                            val tls = tlsHandshakeProbe("www.cloudflare.com", 443, 2500)
                            val https = httpsProbe("https://www.google.com/generate_204", 3000)
                            log.append(JSONObject()
                                .put("record_type", "tls_https_probe")
                                .put("timestamp_epoch_ms", System.currentTimeMillis())
                                .put("session_id", probeSession?.sessionId ?: JSONObject.NULL)
                                .put("transport", probeSession?.transport ?: "unknown")
                                .put("tls_cloudflare_tcp_connect_ms", tls?.first ?: JSONObject.NULL)
                                .put("tls_cloudflare_handshake_ms", tls?.second ?: JSONObject.NULL)
                                .put("https_google_204_ms", https?.first ?: JSONObject.NULL)
                                .put("https_google_status", https?.second ?: JSONObject.NULL))
                            lastProbeSummary += " · TLS=${tls?.second ?: "—"} ms · HTTPS=${https?.second ?: "—"}"
                        } catch (e: Exception) {
                            log.append(JSONObject()
                                .put("record_type", "probe_error")
                                .put("timestamp_epoch_ms", System.currentTimeMillis())
                                .put("probe", "tls_https")
                                .put("error", e.javaClass.simpleName))
                        } finally {
                            tlsHttpsRunning.set(false)
                        }
                    }
                } else {
                    log.append(JSONObject()
                        .put("record_type", "probe_skipped")
                        .put("timestamp_epoch_ms", System.currentTimeMillis())
                        .put("probe", "tls_https")
                        .put("reason", "previous_probe_still_running"))
                }
            }

            onSample("[${session?.transport ?: "нет сети"}] VPN=${if (vpn) "вкл" else "выкл"} · $lastProbeSummary")
            delay(1000)
        }
    }

    private fun dnsProbe(host: String): Long? {
        val started = SystemClock.elapsedRealtime()
        return try {
            java.net.InetAddress.getAllByName(host)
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

    private fun tlsHandshakeProbe(host: String, port: Int, timeoutMs: Int): Pair<Long, Long>? {
        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            var connectMs = 0L
            var handshakeMs = 0L
            (factory.createSocket() as SSLSocket).use { socket ->
                var started = SystemClock.elapsedRealtime()
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                connectMs = SystemClock.elapsedRealtime() - started
                socket.soTimeout = timeoutMs
                val parameters = socket.sslParameters
                parameters.serverNames = listOf(SNIHostName(host))
                parameters.endpointIdentificationAlgorithm = "HTTPS"
                socket.sslParameters = parameters
                started = SystemClock.elapsedRealtime()
                socket.startHandshake()
                handshakeMs = SystemClock.elapsedRealtime() - started
            }
            connectMs to handshakeMs
        } catch (_: Exception) {
            null
        }
    }

    private fun httpsProbe(url: String, timeoutMs: Int): Pair<Long, Int>? {
        val started = SystemClock.elapsedRealtime()
        val connection = try {
            (URL(url).openConnection() as HttpsURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
                instanceFollowRedirects = false
                useCaches = false
            }
        } catch (_: Exception) {
            return null
        }
        return try {
            val status = connection.responseCode
            if (status in 200..299) connection.inputStream?.close()
            else connection.errorStream?.close()
            (SystemClock.elapsedRealtime() - started) to status
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val TCP_DNS_INTERVAL_MS = 10_000L
        private const val TLS_HTTPS_INTERVAL_MS = 30_000L
    }
}
