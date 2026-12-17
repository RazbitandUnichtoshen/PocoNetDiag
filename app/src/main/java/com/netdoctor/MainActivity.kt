package com.netdoctor

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.util.Date

/** Single-button launcher for the complete diagnostic session. */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var trafficSummary: TextView
    private lateinit var reportSummary: TextView
    private lateinit var start: Button
    private lateinit var stop: Button
    private val refreshHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshTrafficSummary()
            refreshReport()
            refreshRunState()
            refreshHandler.postDelayed(this, 10_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 17f }
        trafficSummary = TextView(this).apply { textSize = 14f }
        reportSummary = TextView(this).apply { textSize = 14f }
        start = Button(this).apply { text = "НАЧАТЬ ПОЛНУЮ ДИАГНОСТИКУ" }
        stop = Button(this).apply { text = "ОСТАНОВИТЬ ВСЁ"; isEnabled = false }

        val usageAccess = Button(this).apply {
            text = "Разрешить учёт трафика и активности приложений"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                } catch (_: Exception) {
                    status.text = "Не удалось открыть Usage Access. Найди NetDoctor в специальных разрешениях."
                }
            }
        }
        val exportLogs = Button(this).apply {
            text = "ЭКСПОРТИРОВАТЬ ЛОГИ ДЛЯ АНАЛИЗА"
            setOnClickListener {
                try {
                    val archive = DiagnosticExportManager.createArchive(this@MainActivity)
                    val uri = FileProvider.getUriForFile(
                        this@MainActivity,
                        "${packageName}.fileprovider",
                        archive
                    )
                    val sizeMb = archive.length() / (1024.0 * 1024.0)
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Поделиться диагностикой?")
                        .setMessage("Будет передан архив ${archive.name} (%.2f МБ). Внутри — до семи дней сетевых логов и отчётов. UID приложений включены для анализа, названия приложений не записываются. Никакой автоматической отправки нет.".format(sizeMb))
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Продолжить") { _, _ ->
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(send, "Передать архив NetDoctor"))
                        }
                        .show()
                } catch (e: Exception) {
                    status.text = "Не удалось создать архив: ${e.javaClass.simpleName}"
                }
            }
        }
        val batterySettings = Button(this).apply {
            text = "Настроить работу в фоне (важно для HyperOS)"
            setOnClickListener {
                try {
                    startActivity(Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    ))
                } catch (_: Exception) {
                    status.text = "Открой системные настройки приложений и выбери NetDoctor."
                }
            }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(TextView(this@MainActivity).apply {
                text = "NetDoctor"; textSize = 26f; gravity = Gravity.CENTER
            })
            addView(status)
            addView(start)
            addView(stop)
            addView(TextView(this@MainActivity).apply {
                text = "Одна кнопка запускает всё: подробные замеры до 5 ч 30 мин и параллельное фоновое наблюдение на весь день. При сворачивании приложение продолжает работу с постоянным уведомлением. Если Android завершит процесс, дневные снимки WorkManager останутся резервным источником, а разрывы будут видны в логах."
                textSize = 14f
            })
            addView(TextView(this@MainActivity).apply {
                text = "Проверки: сеть и VPN каждую секунду; TCP/DNS раз в 10 секунд; TLS/HTTPS и состояние сети раз в 30 секунд; 256 КБ каждые 5 минут и ускоренная серия каждые 10 секунд в течение 70 секунд после смены VPN/сети; трафик и активное приложение при Usage Access. Wi-Fi и мобильная сеть анализируются отдельно."
                textSize = 14f
            })
            addView(TextView(this@MainActivity).apply {
                text = "Для точного сравнения вручную переключай VPN как обычно. NetDoctor не может безопасно переключать сторонний VPN за тебя. Для отдельного теста мобильной сети отключи Wi-Fi; для Wi-Fi не допускай переключения на мобильные данные. Если Android сообщает, что VPN использует сразу несколько сетей, результат будет помечен как multiple, а не смешан с одной сетью."
                textSize = 14f
            })
            addView(usageAccess)
            addView(TextView(this@MainActivity).apply {
                text = "Подробный режим удерживает процессор активным и расходует батарею. Чтобы HyperOS не душила сбор: открой настройки NetDoctor → Батарея → Без ограничений. Если доступно, включи автозапуск. Не отключай системные ограничения для других приложений."
                textSize = 14f
            })
            addView(batterySettings)
            addView(TextView(this@MainActivity).apply {
                text = "Последние данные по приложениям (названия видны только на телефоне):"
                textSize = 16f
            })
            addView(trafficSummary)
            addView(TextView(this@MainActivity).apply { text = "Автоматический разбор причины:"; textSize = 16f })
            addView(reportSummary)
            addView(exportLogs)
            addView(TextView(this@MainActivity).apply {
                text = "Экспорт — только по нажатию и после подтверждения. Текущий GitHub-репозиторий публичный, поэтому логи в него автоматически не отправляются."
                textSize = 14f
            })
        }
        setContentView(ScrollView(this).apply { addView(content) })

        start.setOnClickListener {
            requestNotificationPermissionIfNeeded()
            try {
                DailyObservationScheduler.start(this)
                NetworkDiagnosticService.start(this)
                status.text = "Полная диагностика запущена. Можно свернуть приложение."
                start.isEnabled = false
                stop.isEnabled = true
            } catch (e: Exception) {
                DailyObservationScheduler.stop(this)
                status.text = "Не удалось запустить фоновую диагностику: ${e.javaClass.simpleName}"
            }
        }
        stop.setOnClickListener {
            NetworkDiagnosticService.stop(this)
            DailyObservationScheduler.stop(this)
            status.text = "Остановка подробного и дневного наблюдения запрошена."
            start.isEnabled = true
            stop.isEnabled = false
        }
        refreshRunState()
    }

    override fun onResume() {
        super.onResume()
        refreshTrafficSummary()
        refreshReport()
        refreshRunState()
        refreshHandler.removeCallbacks(refreshRunnable)
        refreshHandler.postDelayed(refreshRunnable, 10_000L)
    }

    override fun onPause() {
        refreshHandler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    private fun refreshRunState() {
        val deadline = getSharedPreferences("netdoctor_diagnostic_state", MODE_PRIVATE)
            .getLong("active_until_epoch_ms", 0L)
        val detailedActive = deadline > System.currentTimeMillis()
        val dailyActive = DailyObservationScheduler.isEnabled(this)
        val active = detailedActive || dailyActive
        if (detailedActive) {
            val remainingMinutes = ((deadline - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)
            status.text = "Подробная диагностика активна · осталось около $remainingMinutes мин. Дневное наблюдение запланировано."
        } else if (dailyActive) {
            status.text = "Подробный режим завершён. Дневные снимки продолжаются примерно раз в 15 минут."
        } else {
            status.text = "Готов к полной диагностике."
        }
        start.isEnabled = !active
        stop.isEnabled = active
    }


    private fun refreshReport() {
        val raw = DiagnosticReportBuilder.latestSummary(this)
        if (raw == null) {
            reportSummary.text = "Отчёт появится после первых сетевых проверок."
            return
        }
        try {
            val report = org.json.JSONObject(raw)
            val hypotheses = report.optJSONArray("hypotheses") ?: JSONArray()
            val output = StringBuilder("Проверок в отчёте: " + report.optInt("probe_records") + "\n")
            for (index in 0 until hypotheses.length()) {
                val item = hypotheses.optJSONObject(index) ?: continue
                output.append("• [").append(item.optString("confidence", "weak")).append("] ")
                    .append(item.optString("finding")).append("\n")
            }
            val groups = report.optJSONObject("groups") ?: org.json.JSONObject()
            output.append("\nПО СЕТЯМ И VPN:\n")
            val keys = groups.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val metrics = groups.optJSONObject(key) ?: continue
                val speed = metrics.optJSONObject("download_kbps")
                val cloudflare = metrics.optJSONObject("download_cloudflare_kbps")
                val httpbin = metrics.optJSONObject("download_httpbin_kbps")
                val early = metrics.optJSONObject("vpn_transition_initial_kbps")
                val late = metrics.optJSONObject("vpn_transition_late_kbps")
                val tcp = metrics.optJSONObject("tcp_cloudflare_443_ms")
                val dns = metrics.optJSONObject("dns_example_ms")
                output.append(key)
                if (speed != null && !speed.isNull("median")) output.append(" · DL медиана ").append(String.format(java.util.Locale.US, "%.0f", speed.optDouble("median"))).append(" kbps")
                if (cloudflare != null) {
                    output.append(" · CF ").append(if (cloudflare.isNull("median")) "нет" else String.format(java.util.Locale.US, "%.0f", cloudflare.optDouble("median")) + " kbps")
                        .append(" (").append(cloudflare.optInt("successes")).append("/").append(cloudflare.optInt("attempts")).append(")")
                }
                if (httpbin != null) {
                    output.append(" · HTTPBin ").append(if (httpbin.isNull("median")) "нет" else String.format(java.util.Locale.US, "%.0f", httpbin.optDouble("median")) + " kbps")
                        .append(" (").append(httpbin.optInt("successes")).append("/").append(httpbin.optInt("attempts")).append(")")
                }
                if (early != null && late != null && !early.isNull("median") && !late.isNull("median")) output.append(" · после VPN: старт ").append(String.format(java.util.Locale.US, "%.0f", early.optDouble("median"))).append(" → 30–70с ").append(String.format(java.util.Locale.US, "%.0f", late.optDouble("median"))).append(" kbps")
                if (tcp != null) output.append(" · TCP ошибки ").append(String.format(java.util.Locale.US, "%.0f%%", tcp.optDouble("failure_rate") * 100))
                if (dns != null) output.append(" · DNS ошибки ").append(String.format(java.util.Locale.US, "%.0f%%", dns.optDouble("failure_rate") * 100))
                output.append("\n")
            }
            val appGroups = report.optJSONObject("foreground_app_groups") ?: org.json.JSONObject()
            if (appGroups.length() > 0) {
                output.append("\nАКТИВНОСТЬ ПРИЛОЖЕНИЙ В МОМЕНТ ПРОБ:\n")
                val appKeys = appGroups.keys()
                while (appKeys.hasNext()) {
                    val appKey = appKeys.next()
                    val uid = appKey.substringAfter("uid=").substringBefore("|").toIntOrNull() ?: continue
                    val metrics = appGroups.optJSONObject(appKey) ?: continue
                    val speed = metrics.optJSONObject("download_kbps")
                    val tcp = metrics.optJSONObject("tcp_cloudflare_443_ms")
                    output.append(resolveUidLabel(uid)).append(" [").append(appKey.substringAfter("|")).append("]")
                    if (speed != null && !speed.isNull("median")) output.append(" · DL ").append(String.format(java.util.Locale.US, "%.0f", speed.optDouble("median"))).append(" kbps")
                    if (tcp != null) output.append(" · TCP ошибки ").append(String.format(java.util.Locale.US, "%.0f%%", tcp.optDouble("failure_rate") * 100))
                    output.append("\n")
                }
            }
            reportSummary.text = output.toString()
        } catch (_: Exception) {
            reportSummary.text = "Не удалось прочитать последний отчёт."
        }
    }

    private fun refreshTrafficSummary() {
        if (!AppTrafficSampler(this).hasUsageAccess()) {
            trafficSummary.text = "Usage Access не включён. Сетевые тесты работают и без него, но список приложений будет недоступен."
            return
        }
        val snapshot = AppTrafficSnapshotStore(this).load()
        if (snapshot == null) {
            trafficSummary.text = "Данных пока нет. Запусти полную диагностику."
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
        if (snapshot.optString("accounting_note") == "day_to_date_totals_not_interval_deltas") {
            output.append("С начала дня по системным счётчикам; интервалы могут быть крупнее 15 минут.\n\n")
        } else {
            output.append("Оценка за последние 15 минут; точность зависит от Android.\n\n")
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
        for (index in 0 until minOf(entries.length(), 8)) {
            val item = entries.optJSONObject(index) ?: continue
            val uid = item.optInt("uid", -1)
            output.append(resolveUidLabel(uid))
                .append(" · ↓ ").append(formatBytes(item.optLong("rx_bytes")))
                .append(" / ↑ ").append(formatBytes(item.optLong("tx_bytes")))
                .append("\n")
        }
    }

    private fun resolveUidLabel(uid: Int): String {
        if (uid < 0) return "Неизвестный UID $uid"
        val packages = packageManager.getPackagesForUid(uid)
        if (packages.isNullOrEmpty()) return "Системный UID $uid"
        val labels = packages.mapNotNull { packageName ->
            try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
            } catch (_: Exception) { null }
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
