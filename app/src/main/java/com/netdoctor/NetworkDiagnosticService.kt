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

/** User-started foreground session so Android is less likely to stop sampling in background. */
class NetworkDiagnosticService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var tracker: NetworkSessionTracker
    private lateinit var log: DiagnosticLog
    private var lastNotificationAt = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        log = DiagnosticLog(this)
        tracker = NetworkSessionTracker(this) { event -> log.append(event) }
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
                }
            } catch (_: CancellationException) {
                // User stopped the service.
            } catch (e: Exception) {
                log.append(org.json.JSONObject()
                    .put("record_type", "service_error")
                    .put("timestamp_epoch_ms", System.currentTimeMillis())
                    .put("error", e.javaClass.simpleName))
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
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
