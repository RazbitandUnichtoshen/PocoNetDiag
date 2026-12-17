package com.netdoctor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Evidence-oriented report. Correlation is never treated as proof of intent. */
object DiagnosticReportBuilder {
    private data class GroupKey(val transport: String, val vpn: Boolean) {
        fun id() = "$transport|vpn=$vpn"
    }

    private class Metric {
        var attempts = 0
        var successes = 0
        val values = ArrayList<Double>()
        fun add(value: Double?, success: Boolean = value != null) {
            attempts++
            if (success && value != null && value.isFinite()) {
                successes++
                values.add(value)
            }
        }
        fun failureRate() = if (attempts == 0) 0.0 else (attempts - successes).toDouble() / attempts
        fun median() = percentile(0.50)
        fun p95() = percentile(0.95)
        private fun percentile(p: Double): Double? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            return sorted[((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)]
        }
        fun json() = JSONObject()
            .put("attempts", attempts).put("successes", successes)
            .put("failures", attempts - successes).put("failure_rate", failureRate())
            .put("median", median() ?: JSONObject.NULL).put("p95", p95() ?: JSONObject.NULL)
    }

    fun buildAndSave(context: Context): File? =
        synchronized(REPORT_LOCK) { buildAndSaveLocked(context) }

    private fun buildAndSaveLocked(context: Context): File? {
        val directory = File(context.filesDir, "diagnostics")
        val files = directory.listFiles()
            ?.filter { it.isFile && it.name.startsWith("netdoctor-") && it.name.endsWith(".jsonl") }
            ?.sortedBy { it.name }
            ?.takeLast(MAX_DAYS_TO_ANALYZE) ?: return null
        val groups = LinkedHashMap<GroupKey, LinkedHashMap<String, Metric>>()
        val appGroups = LinkedHashMap<String, LinkedHashMap<String, Metric>>()
        var firstTimestamp: Long? = null
        var lastTimestamp: Long? = null
        var recordsRead = 0
        val transferAttempts = LinkedHashMap<String, Int>()
        val stalledAt16k = LinkedHashMap<String, Int>()
        fun metric(transport: String, vpn: Boolean, name: String): Metric {
            val group = groups.getOrPut(GroupKey(transport, vpn)) { LinkedHashMap() }
            return group.getOrPut(name) { Metric() }
        }
        fun appMetric(uid: Int, transport: String, vpn: Boolean, name: String): Metric {
            val key = "uid=$uid|$transport|vpn=$vpn"
            val group = appGroups.getOrPut(key) { LinkedHashMap() }
            return group.getOrPut(name) { Metric() }
        }

        for (file in files) file.useLines { lines ->
            lines.forEach { line ->
                val record = try { JSONObject(line) } catch (_: Exception) { return@forEach }
                val type = record.optString("record_type")
                val timestamp = record.optLong("timestamp_epoch_ms", 0L)
                if (timestamp > 0L) {
                    if (firstTimestamp == null || timestamp < firstTimestamp!!) firstTimestamp = timestamp
                    if (lastTimestamp == null || timestamp > lastTimestamp!!) lastTimestamp = timestamp
                }
                val transport = record.optString("transport", "unknown")
                val vpn = record.optBoolean("vpn_active", false)
                val foregroundUid = if (record.isNull("foreground_uid")) null else record.optInt("foreground_uid", -1).takeIf { it >= 0 }
                when (type) {
                    "tcp_dns_probe" -> {
                        recordsRead++
                        for (field in listOf("tcp_cloudflare_443_ms", "tcp_google_dns_53_ms",
                            "tcp_google_443_ms", "dns_example_ms", "dns_cloudflare_ms")) {
                            val value = if (record.isNull(field)) null else record.optDouble(field)
                            metric(transport, vpn, field).add(value)
                            if (foregroundUid != null) appMetric(foregroundUid, transport, vpn, field).add(value)
                        }
                    }
                    "tls_https_probe" -> {
                        recordsRead++
                        val tcp = if (record.isNull("tls_cloudflare_tcp_connect_ms")) null else record.optDouble("tls_cloudflare_tcp_connect_ms")
                        val tls = if (record.isNull("tls_cloudflare_handshake_ms")) null else record.optDouble("tls_cloudflare_handshake_ms")
                        metric(transport, vpn, "tls_tcp_connect_ms").add(tcp)
                        metric(transport, vpn, "tls_handshake_ms").add(tls)
                        if (foregroundUid != null) {
                            appMetric(foregroundUid, transport, vpn, "tls_tcp_connect_ms").add(tcp)
                            appMetric(foregroundUid, transport, vpn, "tls_handshake_ms").add(tls)
                        }
                        for (prefix in listOf("https_cloudflare", "https_google_204")) {
                            val timeField = "${prefix}_ms"
                            val statusField = if (prefix == "https_google_204") "https_google_status" else "${prefix}_status"
                            val time = if (record.isNull(timeField)) null else record.optDouble(timeField)
                            val status = if (record.isNull(statusField)) -1 else record.optInt(statusField, -1)
                            metric(transport, vpn, "${prefix}_response_ms").add(time, time != null && status in 200..299)
                            if (foregroundUid != null) appMetric(foregroundUid, transport, vpn, "${prefix}_response_ms")
                                .add(time, time != null && status in 200..299)
                        }
                    }
                    "throughput_probe" -> {
                        recordsRead++
                        val transferKey = GroupKey(transport, vpn)
                        val endpoint = record.optString("endpoint", "unknown")
                        val endpointKey = "${transferKey.id()}|endpoint=$endpoint"
                        transferAttempts[endpointKey] = (transferAttempts[endpointKey] ?: 0) + 1
                        if (record.optString("transfer_state") == "stalled_at_16k") {
                            stalledAt16k[endpointKey] = (stalledAt16k[endpointKey] ?: 0) + 1
                        }
                        val value = if (record.isNull("download_kbps")) null else record.optDouble("download_kbps")
                        val transferState = record.optString("transfer_state")
                        val transferComplete = if (transferState.isEmpty()) value != null else transferState == "complete"
                        metric(transport, vpn, "download_kbps").add(value, transferComplete)
                        metric(transport, vpn, "download_${endpoint}_kbps").add(value, transferComplete)
                        if (foregroundUid != null) appMetric(foregroundUid, transport, vpn, "download_kbps")
                            .add(value, transferComplete)
                        if (record.optString("probe_mode") == "transition_burst" &&
                            record.optString("trigger_reason") == "vpn_state_changed" && transferComplete && value != null) {
                            val since = record.optLong("elapsed_since_trigger_ms", -1L)
                            if (since in 0..10_000L) metric(transport, vpn, "vpn_transition_initial_kbps").add(value)
                            if (since >= 30_000L) metric(transport, vpn, "vpn_transition_late_kbps").add(value)
                        }
                    }
                    "daily_snapshot" -> {
                        val tcpValue = if (record.isNull("tcp_cloudflare_443_ms")) null else record.optDouble("tcp_cloudflare_443_ms")
                        val dnsValue = if (record.isNull("dns_example_ms")) null else record.optDouble("dns_example_ms")
                        metric(transport, vpn, "daily_tcp_cloudflare_443_ms").add(tcpValue)
                        metric(transport, vpn, "daily_dns_example_ms").add(dnsValue)
                    }
                }
            }
        }

        val groupsJson = JSONObject()
        for ((key, metrics) in groups) {
            val metricsJson = JSONObject()
            for ((name, value) in metrics) metricsJson.put(name, value.json())
            groupsJson.put(key.id(), metricsJson)
        }
        val appGroupsJson = JSONObject()
        for ((key, metrics) in appGroups) {
            val metricsJson = JSONObject()
            for ((name, value) in metrics) metricsJson.put(name, value.json())
            appGroupsJson.put(key, metricsJson)
        }

        val hypotheses = JSONArray()
        fun addHypothesis(code: String, confidence: String, finding: String) {
            hypotheses.put(JSONObject().put("code", code).put("confidence", confidence).put("finding", finding))
        }

        for ((key, metrics) in groups) {
            val tcp = metrics["tcp_cloudflare_443_ms"]
            val dns = metrics["dns_example_ms"]
            val tls = metrics["tls_handshake_ms"]
            val https = metrics["https_cloudflare_response_ms"]
            val burstInitial = metrics["vpn_transition_initial_kbps"]
            val burstLate = metrics["vpn_transition_late_kbps"]
            if (burstInitial != null && burstLate != null &&
                burstInitial.attempts >= 1 && burstLate.attempts >= 2 &&
                burstInitial.median() != null && burstLate.median() != null) {
                val decay = burstLate.median()!! / burstInitial.median()!!.coerceAtLeast(1.0)
                if (decay < 0.60) {
                    val confidence = if (burstInitial.attempts >= 2 && burstLate.attempts >= 4) "suggestive" else "weak"
                    addHypothesis("vpn_transition_decay", confidence,
                        "После переключения VPN=${key.vpn} на ${key.transport} скорость в первые 10 секунд выше, чем через 30–70 секунд (поздняя/ранняя медиана=${String.format(Locale.US, "%.2f", decay)}). Это повторяемый кандидат на деградацию VPN-пути; сравнить с контрольными OFF-переходами и другим сервером.")
                }
            }
            if (dns != null && tcp != null && dns.attempts >= 3 && tcp.successes >= 3 && dns.failureRate() >= 0.5) {
                addHypothesis("dns_layer", "suggestive",
                    "На ${key.transport} (VPN=${key.vpn}) системный DNS часто не отвечает, хотя TCP до IP доступен. Проверить DNS-резолвер/маршрут DNS.")
            }
            val tcpGoogle = metrics["tcp_google_443_ms"]
            if (tcp != null && tcpGoogle != null && tcp.attempts >= 3 && tcpGoogle.attempts >= 3 &&
                tcp.failureRate() >= 0.5 && tcpGoogle.failureRate() >= 0.5) {
                addHypothesis("ip_reachability", "suggestive",
                    "На ${key.transport} (VPN=${key.vpn}) часто не устанавливается TCP до двух независимых IP-адресов на порту 443. Проверить базовый маршрут, мобильный bearer, VPN-путь и сетевые ограничения.")
            }
            if (tls != null && tcp != null && tls.attempts >= 3 && tls.failureRate() >= 0.5 && tcp.failureRate() < 0.25) {
                addHypothesis("tls_layer", "suggestive",
                    "На ${key.transport} (VPN=${key.vpn}) TCP проходит, но TLS handshake часто срывается. Проверить TLS/протокол/сертификатный путь.")
            }
            if (https != null && tls != null && https.attempts >= 3 && https.failureRate() >= 0.5 && tls.failureRate() < 0.25) {
                addHypothesis("https_layer", "suggestive",
                    "На ${key.transport} (VPN=${key.vpn}) TLS проходит, но HTTPS-ответы часто неуспешны. Проверить HTTP-слой, endpoint и ответы сервера.")
            }
        }

        for ((key, count) in stalledAt16k) {
            val attempts = transferAttempts[key] ?: 0
            val keyParts = key.split("|endpoint=", limit = 2)
            val networkGroup = keyParts.firstOrNull() ?: "unknown"
            val endpoint = keyParts.getOrElse(1) { "unknown" }
            if (count >= 2) {
                addHypothesis("repeatable_16k_transfer_stall", "suggestive",
                    "На $networkGroup независимый endpoint=$endpoint повторно останавливал загрузку ровно на 16 384 байтах с тайм-аутом чтения ($count из $attempts проб). Сравнение двух провайдеров помогает отличить сетевую проблему от сбоя одного сервера, но само по себе не доказывает DPI.")
            } else {
                addHypothesis("possible_16k_transfer_stall", "weak",
                    "Одна загрузка с endpoint=$endpoint остановилась на 16 384 байтах с тайм-аутом. Нужны повтор и сравнение со вторым независимым источником.")
            }
        }

        for (transport in groups.keys.map { it.transport }.distinct()) {
            val off = groups[GroupKey(transport, false)]
            val on = groups[GroupKey(transport, true)]
            val offSpeed = off?.get("download_kbps")
            val onSpeed = on?.get("download_kbps")
            val offTcp = off?.get("tcp_cloudflare_443_ms")
            val onTcp = on?.get("tcp_cloudflare_443_ms")
            if (off != null && on != null && offSpeed != null && onSpeed != null &&
                offSpeed.successes >= 3 && onSpeed.successes >= 3 &&
                offSpeed.median() != null && onSpeed.median() != null) {
                val ratio = onSpeed.median()!! / offSpeed.median()!!.coerceAtLeast(1.0)
                val tcpOffFail = offTcp?.failureRate() ?: 0.0
                val tcpOnFail = onTcp?.failureRate() ?: 0.0
                if (ratio < 0.5 || tcpOnFail - tcpOffFail > 0.30) {
                    addHypothesis("vpn_path_candidate", "suggestive",
                        "На одном типе сети результаты при VPN заметно хуже без VPN (отношение медианной скорости=${String.format(Locale.US, "%.2f", ratio)}, разница TCP-ошибок=${String.format(Locale.US, "%.0f", (tcpOnFail - tcpOffFail) * 100)} п.п.). Это кандидат на VPN-путь/сервер/протокол, нужна повторная A/B/A проверка.")
                }
            }
        }
        // Flag only strong foreground correlations with enough observations. This is
        // deliberately a candidate, not attribution: the app may simply be foreground
        // while the actual bottleneck is elsewhere.
        for ((appKey, appMetrics) in appGroups) {
            val parts = appKey.split("|")
            val uid = parts.firstOrNull()?.removePrefix("uid=")?.toIntOrNull() ?: continue
            val transport = parts.getOrNull(1) ?: continue
            val vpnPart = parts.getOrNull(2) ?: continue
            val vpnState = vpnPart.removePrefix("vpn=").toBooleanStrictOrNull() ?: continue
            val appSpeed = appMetrics["download_kbps"]
            val baselineSpeed = groups[GroupKey(transport, vpnState)]?.get("download_kbps")
            val appTcp = appMetrics["tcp_cloudflare_443_ms"]
            val baselineTcp = groups[GroupKey(transport, vpnState)]?.get("tcp_cloudflare_443_ms")
            if (appSpeed != null && baselineSpeed != null &&
                appSpeed.successes >= 3 && baselineSpeed.successes >= 5 &&
                appSpeed.median() != null && baselineSpeed.median() != null) {
                val ratio = appSpeed.median()!! / baselineSpeed.median()!!.coerceAtLeast(1.0)
                val appTcpFailures = appTcp?.failureRate() ?: 0.0
                val baselineTcpFailures = baselineTcp?.failureRate() ?: 0.0
                if (ratio < 0.5 || appTcpFailures - baselineTcpFailures > 0.30) {
                    addHypothesis("foreground_app_correlation", "weak",
                        "Во время активности UID=$uid на ${transport} (VPN=$vpnState) показатели заметно хуже общей медианы той же сети и VPN (скорость приложения/общая=${String.format(Locale.US, "%.2f", ratio)}, разница TCP-ошибок=${String.format(Locale.US, "%.0f", (appTcpFailures - baselineTcpFailures) * 100)} п.п.). Это только временная корреляция; нужны повторные чередования «приложение закрыто/активно» при неизменной сети.")
                }
            }
        }

        for (vpnState in listOf(false, true)) {
            val mobile = groups[GroupKey("cellular", vpnState)]?.get("download_kbps")
            val wifi = groups[GroupKey("wifi", vpnState)]?.get("download_kbps")
            if (mobile != null && wifi != null && mobile.successes >= 3 && wifi.successes >= 3 &&
                mobile.median() != null && wifi.median() != null &&
                mobile.median()!! < wifi.median()!! * 0.5) {
                addHypothesis("mobile_bearer_candidate", "weak",
                    "При VPN=$vpnState медианная скорость на мобильной сети менее половины Wi-Fi при одинаковом состоянии VPN. Возможен вклад радиоканала/оператора/маршрута мобильной сети; сравнение нужно повторить в одинаковых условиях.")
            }
        }
        if (hypotheses.length() == 0) addHypothesis("insufficient_evidence", "weak",
            "Пока нет устойчивого сигнала для локализации причины. Нужны повторные сравнения VPN ON/OFF на одном транспорте и достаточное число проб.")

        val report = JSONObject()
            .put("report_version", 2)
            .put("generated_at_epoch_ms", System.currentTimeMillis())
            .put("first_record_epoch_ms", firstTimestamp ?: JSONObject.NULL)
            .put("last_record_epoch_ms", lastTimestamp ?: JSONObject.NULL)
            .put("probe_records", recordsRead)
            .put("groups", groupsJson)
            .put("foreground_app_groups", appGroupsJson)
            .put("hypotheses", hypotheses)
            .put("interpretation_limit", "Correlations do not prove deliberate interference. Android network accounting and VPN underlying-route visibility are approximate.")
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val output = File(directory, "diagnostic-summary-$date.json")
        return try { output.writeText(report.toString(2), Charsets.UTF_8); output } catch (_: Exception) { null }
    }

    private const val MAX_DAYS_TO_ANALYZE = 7
    private val REPORT_LOCK = Any()

    fun latestSummary(context: Context): String? = synchronized(REPORT_LOCK) {
        val directory = File(context.filesDir, "diagnostics")
        val file = directory.listFiles()
            ?.filter { it.isFile && it.name.startsWith("diagnostic-summary-") && it.name.endsWith(".json") }
            ?.maxByOrNull { it.lastModified() }
        if (file == null) null else try { file.readText(Charsets.UTF_8) } catch (_: Exception) { null }
    }
}
