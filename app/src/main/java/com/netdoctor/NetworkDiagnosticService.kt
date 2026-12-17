package com.netdoctor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** User-started foreground session so Android is less likely to stop sampling in background. */
class NetworkDiagnosticService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val appTrafficSampling = AtomicBoolean(false)
    private lateinit var tracker: NetworkSessionTracker
    private lateinit var log: DiagnosticLog
    private lateinit var appTrafficSampler: AppTrafficSampler
    private lateinit var appTrafficStore: AppTrafficSnapshotStore
    private var lastNotificationAt = 0L
    private var lastAppTrafficAt = 0L
    private var appTrafficUnavailableLogged = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        log = DiagnosticLog(this)
        tracker = NetworkSessionTracker(this) { event -> log.append(event) }
        appTrafficSampler = AppTrafficSampler(this)
        appTrafficStore = AppTrafficSnapshotStore(this)
        tracker.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val duration = intent?.getLongExtra(EXTRA_DURATION_MS, DEFAULT_DURATION_MS) ?: DEFAULT_DURATION_MS
        startForeground(NOTIFICATION_ID, buildNotification("Подготовка диагностики"))
        scope.launch {
            try {
                NetworkSampler(this@NetworkDiagnosticService, tracker, log).run(duration) { sample ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastNotificationAt >= 10_000L) {
                        lastNotificationAt = now
                        getSystemService(NotificationManager::class.java)
                            .notify(NOTIFICATION_ID, buildNotification(sample))
                    }
                    if (now - lastAppTrafficAt >= APP_TRAFFIC_INTERVAL_MS) {
                        lastAppTrafficAt = now
                        // NetworkStatsManager queries can take seconds. Run them separately
                        // so app-accounting work cannot create artificial gaps in probe timing.
                        if (appTrafficSampling.compareAndSet(false, true)) {
                            scope.launch {
                                try {
                                    recordAppTrafficWindow()
                                } finally {
                                    appTrafficSampling.set(false)
                                }
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                // User stopped the service.
            } catch (e: Exception) {
                log.append(JSONObject()
                    .put("record_type", "service_error")
                    .put("timestamp_epoch_ms", System.currentTimeMillis())
                    .put("error", e.javaClass.simpleName))
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun recordAppTrafficWindow() {
        val sampleStartedAt = System.currentTimeMillis()
        val sessionAtStart = tracker.snapshot()
        val result = appTrafficSampler.sample()
        val sessionAtEnd = tracker.snapshot()
        if (!result.available) {
            if (!appTrafficUnavailableLogged) {
                val unavailable = JSONObject()
                    .put("record_type", "app_traffic_status")
                    .put("timestamp_epoch_ms", System.currentTimeMillis())
                    .put("sample_started_epoch_ms", sampleStartedAt)
                    .put("session_id_start", sessionAtStart?.sessionId ?: JSONObject.NULL)
                    .put("session_id_end", sessionAtEnd?.sessionId ?: JSONObject.NULL)
                    .put("transport_start", sessionAtStart?.transport ?: "unknown")
                    .put("transport_end", sessionAtEnd?.transport ?: "unknown")
                    .put("vpn_active_start", sessionAtStart?.vpnActive ?: false)
                    .put("vpn_active_end", sessionAtEnd?.vpnActive ?: false)
                    .put("app_traffic_available", false)
                    .put("reason", result.reason ?: "unknown")
                log.append(unavailable)
                appTrafficStore.save(unavailable)
                appTrafficUnavailableLogged = true
            }
            return
        }
        appTrafficUnavailableLogged = false
        val record = JSONObject()
            .put("record_type", "app_traffic_window")
            .put("timestamp_epoch_ms", System.currentTimeMillis())
            .put("sample_started_epoch_ms", sampleStartedAt)
            .put("session_id_start", sessionAtStart?.sessionId ?: JSONObject.NULL)
            .put("session_id_end", sessionAtEnd?.sessionId ?: JSONObject.NULL)
            .put("transport_start", sessionAtStart?.transport ?: "unknown")
            .put("transport_end", sessionAtEnd?.transport ?: "unknown")
            .put("vpn_active_start", sessionAtStart?.vpnActive ?: false)
            .put("vpn_active_end", sessionAtEnd?.vpnActive ?: false)
            .put("window_start_epoch_ms", result.windowStartMs)
            .put("window_end_epoch_ms", result.windowEndMs)
            .put("window_duration_ms", result.windowEndMs - result.windowStartMs)
            .put("accounting_note", "rolling_window_totals_not_interval_deltas")
            .put("wifi_by_uid", result.wifi.toJsonArray())
            .put("mobile_by_uid", result.mobile.toJsonArray())
        log.append(record)
        appTrafficStore.save(record)
    }

    private fun List<AppTrafficSampler.UidTraffic>.toJsonArray(): JSONArray {
        val array = JSONArray()
        forEach { item ->
            array.put(JSONObject()
                .put("uid", item.uid)
                .put("rx_bytes", item.rxBytes)
                .put("tx_bytes", item.txBytes))
        }
        return array
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        try {
            log.append(JSONObject()
                .put("record_type", "service_timeout")
                .put("timestamp_epoch_ms", System.currentTimeMillis())
                .put("foreground_service_type", fgsType))
        } finally {
            // Android 15 requires a dataSync service to stop promptly at its time limit.
            stopSelf(startId)
        }
    }

    override fun onDestroy() {
        tracker.stop()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "NetDoctor diagnostics", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Visible status while a network test is running" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("NetDoctor · диагностика")
                .setContentText(text.take(120))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("NetDoctor · диагностика")
                .setContentText(text.take(120))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setOngoing(true)
                .build()
        }
    }

    companion object {
        const val EXTRA_DURATION_MS = "duration_ms"
        const val DEFAULT_DURATION_MS = 10 * 60 * 1000L
        private const val APP_TRAFFIC_INTERVAL_MS = 60_000L
        private const val CHANNEL_ID = "netdoctor_diagnostics"
        private const val NOTIFICATION_ID = 4102

        fun start(context: Context, durationMs: Long) {
            val intent = Intent(context, NetworkDiagnosticService::class.java)
                .putExtra(EXTRA_DURATION_MS, durationMs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
