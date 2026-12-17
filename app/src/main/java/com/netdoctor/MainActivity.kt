package com.netdoctor

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var stop: Button
    private lateinit var starts: List<Button>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 17f; text = "Готов к диагностике" }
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
                text = "Необязательно: разрешение Usage Access позволяет читать системные счётчики трафика по UID отдельно для Wi-Fi и мобильной сети. NetDoctor не сохраняет названия приложений и адреса соединений. На некоторых прошивках статистика может быть недоступна."
                textSize = 14f
            })
            addView(usageAccess)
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

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4103)
        }
    }
}
