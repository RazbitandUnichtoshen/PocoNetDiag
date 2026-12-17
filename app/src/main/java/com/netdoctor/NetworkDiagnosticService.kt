package com.netdoctor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * User-started foreground diagnostic session. Sticky restart is bounded by a persisted
 * wall-clock deadline; periodic WorkManager snapshots remain as a lower-frequency fallback.
 */
class NetworkDiagnosticService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val appTrafficSampling = AtomicBoolean(false)
    private lateinit var tracker: NetworkSessionTracker
    private lateinit var log: DiagnosticLog
    private lateinit var appTrafficSampler: AppTrafficSampler
    private lateinit var appTrafficStore: AppTrafficSnapshotStore
    private lateinit var foregroundApps: ForegroundAppSampler
    private var samplingJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotificationAt = 0L
    private var lastAppTrafficAt = 0L
    private var lastReportAt = 0L
    private var appTrafficUnavailableLogged = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        log = DiagnosticLog(this)
        tracker = NetworkSessionTracker(this) { event -> log.append(event) }
        appTrafficSampler = AppTrafficSampler(this)
        appTrafficStore = AppTrafficSnapshotStore(this)
        foregroundApps = ForegroundAppSampler(this)
        tracker.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            log.append(JSONObject()
                .put("record_type", "diagnostic_stopped")
                .put("timestamp_epoch_ms", System.currentTimeMillis())
                .put("reason", "user_request"))
            clearDeadline()
            releaseWakeLock()
            DailyObservationScheduler.stop(this)
            samplingJob?.cancel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val preferences = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val deadline = if (intent?.hasExtra(EXTRA_DURATION_MS) == true) {
            (System.currentTimeMillis() + intent.getLongExtra(EXTRA_DURATION_MS, DEFAULT_DURATION_MS))
                .also { preferences.edit().putLong(KEY_DEADLINE, it).apply() }
        } else {
            preferences.getLong(KEY_DEADLINE, 0L)
        }

        if (deadline <= System.currentTimeMillis()) {
            clearDeadline()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification("Полная диагностика работает"))
        acquireWakeLock()
        if (intent == null) {
            log.append(JSONObject()
                .put("record_type", "service_restarted")
                .put("timestamp_epoch_ms", System.currentTimeMillis())
                .put("reason", "sticky_restart_after_process_recreation"))
        }

        if (samplingJob?.isActive != true) {
            val remaining = deadline - System.currentTimeMillis()
            samplingJob = scope.launch {
                val startedEpoch = System.currentTimeMillis()
                log.append(JSONObject()
                    .put("record_type", "diagnostic_started_or_resumed")
                    .put("timestamp_epoch_ms", startedEpoch)
                    .put("deadline_epoch_ms", deadline)
                    .put("remaining_ms", remaining))
                try {
                    NetworkSampler(this@NetworkDiagnosticService, tracker, log, foregroundApps)
                        .run(remaining) { sample ->
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastNotificationAt >= NOTIFICATION_UPDATE_INTERVAL_MS) {
                                lastNotificationAt = now
                                getSystemService(NotificationManager::class.java)
                                    .notify(NOTIFICATION_ID, buildNotification(sample))
                            }
                            if (now - lastReportAt >= REPORT_INTERVAL_MS) {
                                lastReportAt = now
                                DiagnosticReportBuilder.buildAndSave(this@NetworkDiagnosticService)
                            }
                            if (now - lastAppTrafficAt >= APP_TRAFFIC_INTERVAL_MS) {
                                lastAppTrafficAt = now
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
                    log.append(JSONObject()
                        .put("record_type", "diagnostic_finished")
                        .put("timestamp_epoch_ms", System.currentTimeMillis())
                        .put("reason", "planned_duration_reached"))
                } catch (_: CancellationException) {
                    // User stop or system timeout; the reason is recorded by the caller.
                } catch (e: Exception) {
                    log.append(JSONObject()
                        .put("record_type", "service_error")
                        .put("timestamp_epoch_ms", System.currentTimeMillis())
                        .put("error", e.javaClass.simpleName))
                } finally {
                    DiagnosticReportBuilder.buildAndSave(this@NetworkDiagnosticService)
                    clearDeadline()
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_STICKY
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
                .put("foreground_service_type", fgsType)
                .put("fallback", "daily_workmanager_observation_remains_scheduled"))
        } finally {
            clearDeadline()
            releaseWakeLock()
            samplingJob?.cancel()
            stopSelf(startId)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        log.append(JSONObject()
            .put("record_type", "task_removed")
            .put("timestamp_epoch_ms", System.currentTimeMillis())
            .put("service_policy", "continue_foreground_diagnostic"))
        super.onTaskRemoved(rootIntent)
    }

    private fun acquireWakeLock() {
        try {
            val manager = getSystemService(PowerManager::class.java)
            if (wakeLock == null) {
                wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NetDoctor:Diagnostic").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(DEFAULT_DURATION_MS + WAKE_LOCK_GRACE_MS)
            }
        } catch (e: Exception) {
            log.append(JSONObject()
                .put("record_type", "wake_lock_error")
                .put("timestamp_epoch_ms", System.currentTimeMillis())
                .put("error", e.javaClass.simpleName))
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) { }
    }

    override fun onDestroy() {
        releaseWakeLock()
        tracker.stop()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun clearDeadline() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove(KEY_DEADLINE).apply()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "NetDoctor diagnostics", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Visible status while a network diagnostic is running" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopService = PendingIntent.getService(
            this, 2, Intent(this, NetworkDiagnosticService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("NetDoctor · диагностика")
            .setContentText(text.take(120))
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Остановить", stopService)
            .build()
    }

    companion object {
        const val EXTRA_DURATION_MS = "duration_ms"
        const val ACTION_STOP = "com.netdoctor.action.STOP_DIAGNOSTICS"
        const val DEFAULT_DURATION_MS = 5L * 60L * 60L * 1000L + 30L * 60L * 1000L
        private const val APP_TRAFFIC_INTERVAL_MS = 60_000L
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 10_000L
        private const val REPORT_INTERVAL_MS = 15 * 60_000L
        private const val WAKE_LOCK_GRACE_MS = 5 * 60_000L
        private const val CHANNEL_ID = "netdoctor_diagnostics"
        private const val NOTIFICATION_ID = 4102
        private const val PREFS_NAME = "netdoctor_diagnostic_state"
        private const val KEY_DEADLINE = "active_until_epoch_ms"

        fun start(context: Context, durationMs: Long = DEFAULT_DURATION_MS) {
            val intent = Intent(context, NetworkDiagnosticService::class.java)
                .putExtra(EXTRA_DURATION_MS, durationMs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, NetworkDiagnosticService::class.java).setAction(ACTION_STOP))
        }
    }
}
