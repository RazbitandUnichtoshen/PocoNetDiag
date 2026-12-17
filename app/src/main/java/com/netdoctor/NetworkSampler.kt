package com.netdoctor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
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

/** Bounded multi-layer probes. No probe captures or stores packet contents. */
class NetworkSampler(
    context: Context,
    private val tracker: NetworkSessionTracker,
    private val log: DiagnosticLog,
    private val foregroundApps: ForegroundAppSampler
) {
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val tcpDnsRunning = AtomicBoolean(false)
    private val tlsHttpsRunning = AtomicBoolean(false)
    private val throughputRunning = AtomicBoolean(false)

    @Volatile private var lastProbeSummary = "Проверки ещё не завершены"

    suspend fun run(durationMillis: Long, onSample: (String) -> Unit) = coroutineScope {
        val started = SystemClock.elapsedRealtime()
        var nextTcpDnsAt = started
        var nextTlsHttpsAt = started + 30_000L
        var nextThroughputAt = started + THROUGHPUT_INTERVAL_MS
        var nextBurstAt = started
        var burstUntil = started + TRANSITION_BURST_DURATION_MS
        var lastVpnState: Boolean? = null
        var lastSessionId: String? = null
        var transitionReason = "initial_baseline"
        var nextEnvironmentAt = started
        var throughputEndpointIndex = 0

        while (SystemClock.elapsedRealtime() - started < durationMillis) {
            val elapsed = SystemClock.elapsedRealtime()
            val session = tracker.snapshot()
            val active = connectivity.activeNetwork
            val caps = active?.let { connectivity.getNetworkCapabilities(it) }
            val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            val sessionId = session?.sessionId
            if (lastVpnState != null && lastVpnState != vpn) {
                burstUntil = elapsed + TRANSITION_BURST_DURATION_MS
                nextBurstAt = elapsed
                nextThroughputAt = elapsed + THROUGHPUT_INTERVAL_MS
                transitionReason = "vpn_state_changed"
                log.append(JSONObject()
                    .put("record_type", "measurement_burst_started")
                    .put("timestamp_epoch_ms", System.currentTimeMillis())
                    .put("elapsed_realtime_ms", elapsed)
                    .put("reason", transitionReason)
                    .put("vpn_active", vpn)
                    .put("transport", session?.transport ?: "unknown")
                    .put("session_id", sessionId ?: JSONObject.NULL))
            } else if (lastSessionId != null && lastSessionId != sessionId) {
                burstUntil = elapsed + TRANSITION_BURST_DURATION_MS
                nextBurstAt = elapsed
                nextThroughputAt = elapsed + THROUGHPUT_INTERVAL_MS
                transitionReason = "physical_network_session_changed"
                log.append(JSONObject()
                    .put("record_type", "measurement_burst_started")
                    .put("timestamp_epoch_ms", System.currentTimeMillis())
                    .put("elapsed_realtime_ms", elapsed)
                    .put("reason", transitionReason)
                    .put("vpn_active", vpn)
                    .put("transport", session?.transport ?: "unknown")
                    .put("session_id", sessionId ?: JSONObject.NULL))
            }
            lastVpnState = vpn
            lastSessionId = sessionId

            log.append(JSONObject()
                .put("record_type", "sample")
                .put("timestamp_epoch_ms", System.currentTimeMillis())
                .put("elapsed_realtime_ms", elapsed)
                .put("session_id", session?.sessionId ?: JSONObject.NULL)
                .put("transport", session?.transport ?: "unknown")
                .put("vpn_active", vpn))

            if (elapsed >= nextEnvironmentAt) {
                nextEnvironmentAt = elapsed + ENVIRONMENT_INTERVAL_MS
                val environment = JSONObject()
                    .put("record_type", "network_environment")
                    .put("timestamp_epoch_ms", System.currentTimeMillis())
                    .put("session_id", session?.sessionId ?: JSONObject.NULL)
                    .put("transport", session?.transport ?: "unknown")
                    .put("vpn_active", vpn)
                if (caps != null) {
                    environment.put("validated", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                    environment.put("captive_portal", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL))
                    environment.put("not_metered", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
                    environment.put("not_congested", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED))
                    environment.put("not_suspended", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED))
                    environment.put("transport_wifi", caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                    environment.put("transport_cellular", caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
                    environment.put("transport_vpn", caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
                    environment.put("estimated_downstream_kbps", caps.linkDownstreamBandwidthKbps)
                    environment.put("estimated_upstream_kbps", caps.linkUpstreamBandwidthKbps)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        caps.signalStrength != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) {
                        environment.put("network_signal_dbm", caps.signalStrength)
                    }
                }
                log.append(environment)
            }

            foregroundApps.poll()?.let { log.append(it) }
            val foregroundUid = foregroundApps.currentUid()

            if (elapsed >= nextTcpDnsAt) {
                nextTcpDnsAt = elapsed + TCP_DNS_INTERVAL_MS
                if (tcpDnsRunning.compareAndSet(false, true)) {
                    val probeSession = session
                    launch(Dispatchers.IO) {
                        try {
                            val probeStarted = System.currentTimeMillis()
                            val cf = tcpProbe("1.1.1.1", 443, 1800)
                            val googleDns = tcpProbe("8.8.8.8", 53, 1800)
                            val googleHttps = tcpProbe("142.250.72.196", 443, 1800)
                            val dnsExample = dnsProbe("example.com")
                            val dnsCloudflare = dnsProbe("www.cloudflare.com")
                            val result = JSONObject()
                                .put("record_type", "tcp_dns_probe")
                                .put("timestamp_epoch_ms", System.currentTimeMillis())
                                .put("probe_started_epoch_ms", probeStarted)
                                .put("session_id", probeSession?.sessionId ?: JSONObject.NULL)
                                .put("transport", probeSession?.transport ?: "unknown")
                                .put("vpn_active", vpn)
                                .put("foreground_uid", foregroundUid ?: JSONObject.NULL)
                                .put("tcp_cloudflare_443_ms", cf ?: JSONObject.NULL)
                                .put("tcp_google_dns_53_ms", googleDns ?: JSONObject.NULL)
                                .put("tcp_google_443_ms", googleHttps ?: JSONObject.NULL)
                                .put("dns_example_ms", dnsExample ?: JSONObject.NULL)
                                .put("dns_cloudflare_ms", dnsCloudflare ?: JSONObject.NULL)
                            log.append(result)
                            lastProbeSummary = "TCP443=${cf ?: "×"} ms · DNS=${dnsExample ?: "×"} ms"
                        } catch (e: Exception) {
                            log.append(errorRecord("tcp_dns", e))
                        } finally {
                            tcpDnsRunning.set(false)
                        }
                    }
                } else {
                    log.append(skippedRecord("tcp_dns"))
                }
            }

            if (elapsed >= nextTlsHttpsAt) {
                nextTlsHttpsAt = elapsed + TLS_HTTPS_INTERVAL_MS
                if (tlsHttpsRunning.compareAndSet(false, true)) {
                    val probeSession = session
                    launch(Dispatchers.IO) {
                        try {
                            val tls = tlsHandshakeProbe("www.cloudflare.com", 443, 3000)
                            val httpsCloudflare = httpsProbe("https://www.cloudflare.com/cdn-cgi/trace", 4000)
                            val httpsGoogle = httpsProbe("https://www.google.com/generate_204", 4000)
                            log.append(JSONObject()
                                .put("record_type", "tls_https_probe")
                                .put("timestamp_epoch_ms", System.currentTimeMillis())
                                .put("session_id", probeSession?.sessionId ?: JSONObject.NULL)
                                .put("transport", probeSession?.transport ?: "unknown")
                                .put("vpn_active", vpn)
                                .put("foreground_uid", foregroundUid ?: JSONObject.NULL)
                                .put("tls_cloudflare_tcp_connect_ms", tls?.connectMs ?: JSONObject.NULL)
                                .put("tls_cloudflare_handshake_ms", tls?.handshakeMs ?: JSONObject.NULL)
                                .put("tls_cloudflare_error", tls?.error ?: JSONObject.NULL)
                                .put("https_cloudflare_ms", httpsCloudflare?.first ?: JSONObject.NULL)
                                .put("https_cloudflare_status", httpsCloudflare?.second ?: JSONObject.NULL)
                                .put("https_google_204_ms", httpsGoogle?.first ?: JSONObject.NULL)
                                .put("https_google_status", httpsGoogle?.second ?: JSONObject.NULL))
                            lastProbeSummary = "TLS=${tls?.handshakeMs ?: "×"} ms · HTTP=${httpsGoogle?.second ?: "×"}"
                        } catch (e: Exception) {
                            log.append(errorRecord("tls_https", e))
                        } finally {
                            tlsHttpsRunning.set(false)
                        }
                    }
                } else {
                    log.append(skippedRecord("tls_https"))
                }
            }

            val burstActive = elapsed < burstUntil && elapsed >= nextBurstAt
            val periodicThroughputDue = elapsed >= nextThroughputAt
            if (burstActive || periodicThroughputDue) {
                val probeMode = if (burstActive) "transition_burst" else "periodic"
                val trigger = if (burstActive) transitionReason else "periodic_interval"
                val elapsedSinceTrigger = if (burstActive) elapsed - (burstUntil - TRANSITION_BURST_DURATION_MS) else JSONObject.NULL
                if (burstActive) nextBurstAt = elapsed + TRANSITION_BURST_INTERVAL_MS
                else nextThroughputAt = elapsed + THROUGHPUT_INTERVAL_MS
                if (throughputRunning.compareAndSet(false, true)) {
                    val probeSession = session
                    launch(Dispatchers.IO) {
                        try {
                            val endpoint = THROUGHPUT_ENDPOINTS[throughputEndpointIndex % THROUGHPUT_ENDPOINTS.size]
                            throughputEndpointIndex++
                            val result = throughputProbe(MAX_THROUGHPUT_BYTES, endpoint.second)
                            log.append(JSONObject()
                                .put("record_type", "throughput_probe")
                                .put("timestamp_epoch_ms", System.currentTimeMillis())
                                .put("session_id", probeSession?.sessionId ?: JSONObject.NULL)
                                .put("transport", probeSession?.transport ?: "unknown")
                                .put("vpn_active", vpn)
                                .put("foreground_uid", foregroundUid ?: JSONObject.NULL)
                                .put("probe_mode", probeMode)
                                .put("trigger_reason", trigger)
                                .put("elapsed_since_trigger_ms", elapsedSinceTrigger)
                                .put("bytes_received", result?.bytes ?: JSONObject.NULL)
                                .put("duration_ms", result?.durationMs ?: JSONObject.NULL)
                                .put("download_kbps", result?.kbps ?: JSONObject.NULL)
                                .put("http_status", result?.httpStatus ?: JSONObject.NULL)
                                .put("content_length", result?.contentLength ?: JSONObject.NULL)
                                .put("target_bytes", MAX_THROUGHPUT_BYTES)
                                .put("transfer_state", result?.state ?: "connection_failed")
                                .put("transfer_error", result?.error ?: JSONObject.NULL)
                                .put("endpoint", endpoint.first))
                            lastProbeSummary = "DL=${result?.kbps?.let { String.format(java.util.Locale.US, "%.0f", it) } ?: "×"} kbps"
                        } catch (e: Exception) {
                            log.append(errorRecord("throughput", e))
                        } finally {
                            throughputRunning.set(false)
                        }
                    }
                } else {
                    log.append(skippedRecord("throughput"))
                }
            }

            onSample("[${session?.transport ?: "нет сети"}] VPN=${if (vpn) "вкл" else "выкл"} · $lastProbeSummary")
            delay(1000)
        }
    }

    private fun errorRecord(probe: String, error: Exception) = JSONObject()
        .put("record_type", "probe_error")
        .put("timestamp_epoch_ms", System.currentTimeMillis())
        .put("probe", probe)
        .put("error", error.javaClass.simpleName)

    private fun skippedRecord(probe: String) = JSONObject()
        .put("record_type", "probe_skipped")
        .put("timestamp_epoch_ms", System.currentTimeMillis())
        .put("probe", probe)
        .put("reason", "previous_probe_still_running")

    private fun dnsProbe(host: String): Long? {
        val started = SystemClock.elapsedRealtime()
        return try {
            java.net.InetAddress.getAllByName(host)
            SystemClock.elapsedRealtime() - started
        } catch (_: Exception) { null }
    }

    private fun tcpProbe(host: String, port: Int, timeoutMs: Int): Long? {
        val started = SystemClock.elapsedRealtime()
        return try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            SystemClock.elapsedRealtime() - started
        } catch (_: Exception) { null }
    }

    private data class TlsResult(val connectMs: Long?, val handshakeMs: Long?, val error: String?)

    private fun tlsHandshakeProbe(host: String, port: Int, timeoutMs: Int): TlsResult {
        var connectMs: Long? = null
        var handshakeMs: Long? = null
        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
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
            TlsResult(connectMs, handshakeMs, null)
        } catch (e: Exception) {
            TlsResult(connectMs, handshakeMs, e.javaClass.simpleName)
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
                setRequestProperty("Connection", "close")
                setRequestProperty("Cache-Control", "no-cache")
            }
        } catch (_: Exception) { return null }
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

    private data class ThroughputResult(
        val bytes: Long, val durationMs: Long, val kbps: Double?,
        val httpStatus: Int?, val contentLength: Long?, val state: String, val error: String?
    )

    /** Retain partial bytes on timeout; a 16 KiB plateau alone is not proof of DPI. */
    private fun throughputProbe(maxBytes: Long, endpointUrl: String): ThroughputResult? {
        val connection = try {
            (URL("$endpointUrl$maxBytes").openConnection() as HttpsURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                requestMethod = "GET"
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Connection", "close")
                setRequestProperty("Cache-Control", "no-cache")
            }
        } catch (_: Exception) { return null }
        return try {
            val started = SystemClock.elapsedRealtime()
            val status = connection.responseCode
            val contentLength = connection.contentLengthLong.takeIf { it >= 0L }
            if (status !in 200..299) {
                val duration = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
                return ThroughputResult(0L, duration, null, status, contentLength, "http_error", null)
            }
            var total = 0L
            var readError: String? = null
            val buffer = ByteArray(8192)
            try {
                connection.inputStream.use { input ->
                    while (total < maxBytes) {
                        val remaining = (maxBytes - total).coerceAtMost(buffer.size.toLong()).toInt()
                        val count = input.read(buffer, 0, remaining)
                        if (count < 0) break
                        total += count
                    }
                }
            } catch (e: Exception) {
                readError = e.javaClass.simpleName
            }
            val duration = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
            val state = when {
                total >= maxBytes -> "complete"
                total == 16_384L && readError == "SocketTimeoutException" -> "stalled_at_16k"
                readError != null -> "read_error"
                else -> "early_eof"
            }
            val speed = if (total > 0L) total * 8.0 / duration else null
            ThroughputResult(total, duration, speed, status, contentLength, state, readError)
        } catch (e: Exception) {
            ThroughputResult(0L, 1L, null, null, null, "connection_error", e.javaClass.simpleName)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val TCP_DNS_INTERVAL_MS = 10_000L
        private const val TLS_HTTPS_INTERVAL_MS = 30_000L
        private const val ENVIRONMENT_INTERVAL_MS = 30_000L
        private const val THROUGHPUT_INTERVAL_MS = 5 * 60_000L
        private const val TRANSITION_BURST_DURATION_MS = 70_000L
        private const val TRANSITION_BURST_INTERVAL_MS = 10_000L
        private const val MAX_THROUGHPUT_BYTES = 256L * 1024L
        // Alternate independent providers: one probe per interval keeps data use bounded.
        private val THROUGHPUT_ENDPOINTS = listOf(
            "cloudflare" to "https://speed.cloudflare.com/__down?bytes=",
            "httpbin" to "https://httpbin.org/bytes/"
        )
    }
}
