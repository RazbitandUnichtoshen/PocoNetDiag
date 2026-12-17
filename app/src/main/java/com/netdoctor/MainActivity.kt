package com.netdoctor

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.*

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var status: TextView
    private lateinit var output: TextView
    private lateinit var start10: Button
    private lateinit var start30: Button
    private lateinit var start60: Button
    private lateinit var stop: Button
    private var job: Job? = null
    private lateinit var tracker: NetworkSessionTracker
    private lateinit var log: DiagnosticLog

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        log = DiagnosticLog(this)
        tracker = NetworkSessionTracker(this) { event -> log.append(event) }
        tracker.start()

        status = TextView(this).apply { textSize = 17f; text = "Наблюдение за сетью включено" }
        output = TextView(this).apply { textSize = 13f; setPadding(0, 16, 0, 16) }
        start10 = Button(this).apply { text = "Тест · 10 минут" }
        start30 = Button(this).apply { text = "Тест · 30 минут" }
        start60 = Button(this).apply { text = "Тест · 60 минут" }
        stop = Button(this).apply { text = "Остановить тест"; isEnabled = false }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(TextView(this@MainActivity).apply {
                text = "NetDoctor"; textSize = 26f; gravity = Gravity.CENTER
            })
            addView(status)
            addView(TextView(this@MainActivity).apply {
                text = "Wi-Fi и мобильная сеть записываются раздельно. Переключения и VPN-события сохраняются в журнал."
                textSize = 14f
            })
            addView(start10); addView(start30); addView(start60); addView(stop)
            addView(output)
        }
        setContentView(ScrollView(this).apply { addView(content) })

        start10.setOnClickListener { beginTest(10) }
        start30.setOnClickListener { beginTest(30) }
        start60.setOnClickListener { beginTest(60) }
        stop.setOnClickListener { job?.cancel() }
    }

    private fun beginTest(minutes: Int) {
        if (job?.isActive == true) return
        setStartEnabled(false)
        stop.isEnabled = true
        output.text = ""
        status.text = "Тест $minutes мин. Запись раздельно по типам сети."
        job = scope.launch {
            try {
                NetworkSampler(this@MainActivity, tracker, log).run(minutes * 60_000L) { line ->
                    output.append(line + "\n")
                }
                status.text = "Тест завершён. Журнал сохранён локально."
            } catch (e: CancellationException) {
                status.text = "Тест остановлен. Журнал сохранён локально."
                throw e
            } catch (e: Exception) {
                status.text = "Ошибка: ${e.javaClass.simpleName}: ${e.message}"
            } finally {
                setStartEnabled(true)
                stop.isEnabled = false
            }
        }
    }

    private fun setStartEnabled(enabled: Boolean) {
        start10.isEnabled = enabled
        start30.isEnabled = enabled
        start60.isEnabled = enabled
    }

    override fun onDestroy() {
        tracker.stop()
        scope.cancel()
        super.onDestroy()
    }
}
