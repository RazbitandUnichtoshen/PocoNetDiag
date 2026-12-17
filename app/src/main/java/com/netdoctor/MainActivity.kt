package com.netdoctor

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var trafficSummary: TextView
    private lateinit var stop: Button
    private lateinit var starts: List<Button>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 17f; text = "Готов к диагностике" }
        trafficSummary = TextView(this).apply { textSize = 14f }
        stop = Button(this).apply { text = "Остановить наблюдение"; isEnabled = false }

        val options = listOf(10, 30, 60)
        starts = options.map { minutes ->
            Button(this).apply { text = "Тест · $minutes минут" }
        }
        val usageAccess = Button(this).apply {
            text = "Настроить учёт трафика приложений"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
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
                text = "Сессии Wi-Fi и мобильной сети записываются отдельно. Переключения сети и VPN сохраняются как события. Тест продолжает работать с видимым уведомлением, когда приложение свернуто."
                textSize = 14f
            })
            addView(TextView(this@MainActivity).apply {
                text = "Необязательно: разрешение Usage Access позволяет читать системные счётчики трафика по UID отдельно для Wi-Fi и мобильной сети. NetDoctor не сохраняет названия приложений и адреса соединений в логи. На некоторых прошивках статистика может быть недоступна."
                textSize = 14f
            })
            addView(usageAccess)
            addView(TextView(this@MainActivity).apply {
                text = "Последние данные по приложениям (названия отображаются только на телефоне):"
                textSize = 16f
            })
            addView(trafficSummary)
            starts.forEach { addView(it) }
            addView(stop)
        }
        setContentView(ScrollView(this).apply { addView(content) })

        starts.forEachIndexed { index, button ->
            button.setOnClickListener {
                val minutes = options[index]
                requestNotificationPermissionIfNeeded()
                NetworkDiagnosticService.start(this, minutes * 60_000L)
                status.text = "Запущен тест на $minutes минут. Сети учитываются раздельно."
                starts.forEach { it.isEnabled = false }
                stop.isEnabled = true
            }
        }
        stop.setOnClickListener {
            stopService(Intent(this, NetworkDiagnosticService::class.java))
            status.text = "Остановка запрошена."
            starts.forEach { it.isEnabled = true }
            stop.isEnabled = false
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTrafficSummary()
    }

    private fun refreshTrafficSummary() {
        if (!AppTrafficSampler(this).hasUsageAccess()) {
            trafficSummary.text = "Учёт приложений выключен. Разрешение можно включить кнопкой выше."
            return
        }
        val snapshot = AppTrafficSnapshotStore(this).load()
        if (snapshot == null) {
            trafficSummary.text = "Данных пока нет. Запусти тест после выдачи Usage Access."
            return
        }
        val stamp = DateFormat.getDateFormat(this).format(Date(snapshot.optLong("timestamp_epoch_ms")))
        val time = DateFormat.getTimeFormat(this).format(Date(snapshot.optLong("timestamp_epoch_ms")))
        val output = StringBuilder("Обновлено: $stamp $time\n")
        output.append("Окно: последние 15 минут по запросу Android; фактическая точность зависит от системных интервалов.\n\n")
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
