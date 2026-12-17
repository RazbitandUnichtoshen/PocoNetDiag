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
    private lateinit var start: Button
    private lateinit var stop: Button
    private var job: Job? = null
    private val sampler by lazy { NetworkSampler(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 18f; text = "Ожидание диагностики" }
        output = TextView(this).apply { textSize = 13f; setPadding(0, 16, 0, 16) }
        start = Button(this).apply { text = "Начать тест · 10 минут" }
        stop = Button(this).apply { text = "Остановить"; isEnabled = false }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(TextView(this@MainActivity).apply {
                text = "NetDoctor"; textSize = 26f; gravity = Gravity.CENTER
            })
            addView(status)
            addView(start)
            addView(stop)
            addView(output)
        }
        setContentView(ScrollView(this).apply { addView(content) })

        start.setOnClickListener { beginTest() }
        stop.setOnClickListener { stopTest() }
    }

    private fun beginTest() {
        if (job?.isActive == true) return
        start.isEnabled = false
        stop.isEnabled = true
        output.text = ""
        status.text = "Идёт наблюдение… Не закрывайте приложение."
        job = scope.launch {
            try {
                sampler.run(durationMillis = 10 * 60 * 1000L) { line ->
                    output.append(line + "\n")
                }
                status.text = "Тест завершён. Экспорт пока не настроен."
            } catch (e: CancellationException) {
                status.text = "Тест остановлен."
                throw e
            } catch (e: Exception) {
                status.text = "Ошибка: ${e.javaClass.simpleName}: ${e.message}"
            } finally {
                start.isEnabled = true
                stop.isEnabled = false
            }
        }
    }

    private fun stopTest() { job?.cancel() }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
