package com.netdoctor

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import java.util.Date

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var trafficSummary: TextView
    private lateinit var stop: Button
    private lateinit var starts: List<Button>
    private val refreshHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshTrafficSummary()
            refreshHandler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 17f; text = "Готов к диагностике" }
        trafficSummary = TextView(this).apply { textSize = 14f }
        stop = Button(this).apply { text = "Остановить тест"; isEnabled = false }

        val options = listOf(10, 30, 60)
        starts = options.map { minutes ->
            Button(this).apply { text = "Подробный тест · $minutes минут" }
        }
        val usageAccess = Button(this).apply {
            text = "Настроить учёт трафика приложений"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                } catch (_: Exception) {
                    status.text = "Не удалось открыть настройки Usage Access на этой прошивке."
                }
            }
        }
        val startDaily = Button(this).apply {
            text = "Включить наблюдение на весь день"
            setOnClickListener {
                DailyObservationScheduler.start(this@MainActivity)
                status.text = "Дневное наблюдение включено: первый замер поставлен в очередь, далее примерно раз в 15 минут."
            }
        }
        val stopDaily = Button(this).apply {
            text = "Отключить дневное наблюдение"
            setOnClickListener {
                DailyObservationScheduler.stop(this@MainActivity)
                status.text = "Дневное наблюдение остановлено."
            }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(TextView(this@MainActivity).apply {
                text = "NetDoctor"; textSize = 26f; gravity = Gravity.CENTER
            })
            addView(status)
            addView(TextView(this@MainActivity).apply {
                text = "Подробный тест пишет секундные записи, проверяет TCP/DNS раз в 10 секунд и TLS/HTTPS раз в 30 секунд. Wi-Fi и мобильная сеть разделяются; VPN и смены сети фиксируются."
                textSize = 14f
            })
            starts.forEach { addView(it) }
            addView(stop)
            addView(TextView(this@MainActivity).apply {
                text = "Дневной режим работает иначе: WorkManager делает короткие замеры примерно раз в 15 минут. Android может задерживать их в режиме энергосбережения; быстрые переключения между замерами могут быть пропущены."
                textSize = 14f
            })
            addView(startDaily)
            addView(stopDaily)
            addView(TextView(this@MainActivity).apply {
                text = "Необязательно: Usage Access позволяет читать системные счётчики трафика по UID отдельно для Wi-Fi и мобильной сети. Названия приложений показываются только локально; в логи пишутся UID и байты. На некоторых прошивках статистика может быть недоступна."
                textSize = 14f
            })
            addView(usageAccess)
            addView(TextView(this@MainActivity).apply {
                text = "Последние данные по приложениям:"
                textSize = 16f
            })
            addView(trafficSummary)
        }
        setContentView(ScrollView(this).apply { addView(content) })

        starts.forEachIndexed { index, button ->
            button.setOnClickListener {
                val minutes = options[index]
                requestNotificationPermissionIfNeeded()
                NetworkDiagnosticService.start(this, minutes * 60_000L)
                status.text = "Запущен подробный тест на $minutes минут."
                starts.forEach { it.isEnabled = false }
                stop.isEnabled = true
            }
        }
        stop.setOnClickListener {
            stopService(Intent(this, NetworkDiagnosticService::class.java))
            status.text = "Остановка теста запрошена."
            starts.forEach { it.isEnabled = true }
            stop.isEnabled = false
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTrafficSummary()
        refreshHandler.removeCallbacks(refreshRunnable)
        refreshHandler.postDelayed(refreshRunnable, 15_000L)
    }

    override fun onPause() {
        refreshHandler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    private fun refreshTrafficSummary() {
        if (!AppTrafficSampler(this).hasUsageAccess()) {
            trafficSummary.text = "Учёт приложений выключен. Разрешение можно включить кнопкой выше."
            return
        }
        val snapshot = AppTrafficSnapshotStore(this).load()
        if (snapshot == null) {
            trafficSummary.text = "Данных пока нет. Включи дневной режим или запусти подробный тест."
            return
        }
        if (!snapshot.optBoolean("app_traffic_available", true)) {
            trafficSummary.text = "Android не вернул статистику: ${snapshot.optString("reason", snapshot.optString("app_traffic_reason", "данные недоступны"))}."
            return
        }
        val timestamp = snapshot.optLong("timestamp_epoch_ms")
        val stamp = DateFormat.getDateFormat(this).format(Date(timestamp))
        val time = DateFormat.getTimeFormat(this).format(Date(timestamp))
        val output = StringBuilder("Обновлено: $stamp $time\n")
        val note = snapshot.optString("accounting_note")
        if (note == "day_to_date_totals_not_interval_deltas") {
            output.append("С начала дня по данным Android. Системные интервалы могут быть крупнее 15 минут.\n\n")
        } else {
            output.append("Запрошено за последние 15 минут; точность зависит от системных интервалов.\n\n")
        }
        output.append("МОБИЛЬНАЯ СЕТЬ\n")
        appendTopUids(output, snapshot.optJSONArray("mobile_by_uid"))
        output.append("\nWI-FI\n")
        appendTopUids(output, snapshot.optJSONArray("wifi_by_uid"))
        trafficSummary.text = output.toString()
    }

    private fun appendTopUids(output: StringBuilder, entries: JSONArray?) {
        if (entries == null || entries.length() == 0) {
            output.append("Нет данных / Android не вернул статистику.\n")
            return
        }
        val limit = minOf(entries.length(), 8)
        for (index in 0 until limit) {
            val item = entries.optJSONObject(index) ?: continue
            val uid = item.optInt("uid", -1)
            val rx = item.optLong("rx_bytes")
            val tx = item.optLong("tx_bytes")
            output.append(resolveUidLabel(uid))
                .append(" · ↓ ").append(formatBytes(rx))
                .append(" / ↑ ").append(formatBytes(tx))
                .append("\n")
        }
    }

    private fun resolveUidLabel(uid: Int): String {
        if (uid < 0) return "Неизвестный UID $uid"
        val packages = packageManager.getPackagesForUid(uid)
        if (packages.isNullOrEmpty()) return "Системный UID $uid"
        val labels = packages.mapNotNull { packageName ->
            try {
                val app = packageManager.getApplicationInfo(packageName, 0)
                packageManager.getApplicationLabel(app).toString()
            } catch (_: Exception) {
                null
            }
        }.distinct()
        return when {
            labels.isEmpty() -> "UID $uid"
            labels.size == 1 -> labels.first()
            else -> labels.joinToString(" / ")
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.getDefault(), "%.1f KB", kb)
        return String.format(java.util.Locale.getDefault(), "%.1f MB", kb / 1024.0)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4103)
        }
    }
}
