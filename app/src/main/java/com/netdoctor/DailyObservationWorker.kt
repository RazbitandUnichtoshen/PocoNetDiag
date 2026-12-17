package com.netdoctor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Calendar
import java.util.UUID

/**
 * Best-effort coarse daily snapshot. WorkManager schedules it about every 15 minutes,
 * but Android may delay or skip runs under Doze, battery restrictions or OEM policies.
 */
class DailyObservationWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        return try {
            val now = System.currentTimeMillis()
            val dayStart = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

            val (transport, vpn) = currentTransport()
            val preferences = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val previousTransport = preferences.getString(KEY_TRANSPORT, null)
            val previousVpn = if (preferences.contains(KEY_VPN)) preferences.getBoolean(KEY_VPN, false) else null
            val previousSession = preferences.getString(KEY_SESSION, null)
            val changed = previousTransport != null &&
                (previousTransport != transport || previousVpn != vpn)
            val sessionId = if (previousSession == null || previousTransport != transport) {
                UUID.randomUUID().toString()
            } else {
                previousSession
            }

            val log = DiagnosticLog(applicationContext)
            if (changed) {
                log.append(JSONObject()
                    .put("record_type", "daily_transition")
                    .put("timestamp_epoch_ms", now)
                    .put("detection_mode", "periodic_snapshot_approximate")
                    .put("previous_transport", previousTransport)
                    .put("transport", transport)
                    .put("previous_vpn_active", previousVpn)
                    .put("vpn_active", vpn)
                    .put("previous_session_id", previousSession)
                    .put("session_id", sessionId))
            }

            preferences.edit()
                .putString(KEY_TRANSPORT, transport)
                .putBoolean(KEY_VPN, vpn)
                .putString(KEY_SESSION, sessionId)
                .apply()

            val traffic = AppTrafficSampler(applicationContext).sample(now, dayStart)
            val record = JSONObject()
                .put("record_type", "daily_snapshot")
                .put("timestamp_epoch_ms", now)
                .put("elapsed_realtime_ms", android.os.SystemClock.elapsedRealtime())
                .put("sampling_mode", "workmanager_periodic_15m_best_effort")
                .put("session_id", sessionId)
                .put("transport", transport)
                .put("vpn_active", vpn)
                .put("tcp_cloudflare_443_ms", tcpProbe("1.1.1.1", 443, 1800) ?: JSONObject.NULL)
                .put("dns_example_ms", dnsProbe("example.com") ?: JSONObject.NULL)
                .put("app_traffic_available", traffic.available)
                .put("app_traffic_reason", traffic.reason ?: JSONObject.NULL)
                .put("window_start_epoch_ms", traffic.windowStartMs)
                .put("window_end_epoch_ms", traffic.windowEndMs)
                .put("accounting_note", "day_to_date_totals_not_interval_deltas")

            if (traffic.available) {
                record.put("wifi_by_uid", traffic.wifi.toJsonArray())
                record.put("mobile_by_uid", traffic.mobile.toJsonArray())
            }
            AppTrafficSnapshotStore(applicationContext).save(record)
            log.append(record)
            DiagnosticReportBuilder.buildAndSave(applicationContext)
            Result.success()
        } catch (e: Exception) {
            try {
                DiagnosticLog(applicationContext).append(JSONObject()
                    .put("record_type", "daily_worker_error")
                    .put("timestamp_epoch_ms", System.currentTimeMillis())
                    .put("error", e.javaClass.simpleName))
            } catch (_: Exception) {
                // Keep WorkManager's failure handling independent from log-write failures.
            }
            Result.retry()
        }
    }

    private fun currentTransport(): Pair<String, Boolean> {
        val manager = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = manager.activeNetwork
        val activeCaps = active?.let { manager.getNetworkCapabilities(it) }
        val vpn = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val vpnTransports = if (vpn && activeCaps != null) {
            listOf(
                "wifi" to NetworkCapabilities.TRANSPORT_WIFI,
                "cellular" to NetworkCapabilities.TRANSPORT_CELLULAR,
                "ethernet" to NetworkCapabilities.TRANSPORT_ETHERNET
            ).filter { activeCaps.hasTransport(it.second) }.map { it.first }
        } else emptyList()
        val physical = if (activeCaps != null && !vpn) {
            activeCaps
        } else if (vpn && vpnTransports.size == 1) {
            activeCaps
        } else if (vpn && vpnTransports.size > 1) {
            null
        } else if (vpn) {
            val candidates = manager.allNetworks.mapNotNull { network ->
                manager.getNetworkCapabilities(network)?.takeIf { caps ->
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                        (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                         caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                         caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
                }
            }
            candidates.singleOrNull()
        } else null
        val transport = when {
            vpn && vpnTransports.size > 1 -> "vpn_underlying_multiple"
            vpn && physical == null -> "vpn_underlying_unknown"
            physical?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            physical?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            physical?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "unknown"
        }
        return transport to vpn
    }

    private fun dnsProbe(host: String): Long? {
        val started = android.os.SystemClock.elapsedRealtime()
        return try {
            java.net.InetAddress.getAllByName(host)
            android.os.SystemClock.elapsedRealtime() - started
        } catch (_: Exception) {
            null
        }
    }

    private fun tcpProbe(host: String, port: Int, timeoutMs: Int): Long? {
        val started = android.os.SystemClock.elapsedRealtime()
        return try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            android.os.SystemClock.elapsedRealtime() - started
        } catch (_: Exception) {
            null
        }
    }

    private fun List<AppTrafficSampler.UidTraffic>.toJsonArray(): org.json.JSONArray {
        val array = org.json.JSONArray()
        forEach { item ->
            array.put(JSONObject()
                .put("uid", item.uid)
                .put("rx_bytes", item.rxBytes)
                .put("tx_bytes", item.txBytes))
        }
        return array
    }

    companion object {
        private const val PREFS_NAME = "netdoctor_daily_observation"
        private const val KEY_TRANSPORT = "last_transport"
        private const val KEY_VPN = "last_vpn"
        private const val KEY_SESSION = "last_session"
    }
}
