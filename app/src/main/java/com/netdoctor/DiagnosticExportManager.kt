package com.netdoctor

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds a local archive for explicit sharing; never uploads automatically. */
object DiagnosticExportManager {
    fun createArchive(context: Context): File =
        DiagnosticLog.withWriteLock { createArchiveLocked(context) }

    private fun createArchiveLocked(context: Context): File {
        val source = File(context.filesDir, "diagnostics")
        val logFiles = source.listFiles()
            ?.filter { it.isFile && it.name.startsWith("netdoctor-") && it.name.endsWith(".jsonl") }
            ?.sortedBy { it.lastModified() }
            ?.takeLast(7)
            .orEmpty()
        val summaries = source.listFiles()
            ?.filter { it.isFile && it.name.startsWith("diagnostic-summary-") && it.name.endsWith(".json") }
            ?.sortedBy { it.lastModified() }
            ?.takeLast(7)
            .orEmpty()
        val files = logFiles + summaries
        if (files.isEmpty()) throw IllegalStateException("Нет диагностических логов для экспорта.")

        val exportDirectory = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val archive = File(exportDirectory, "netdoctor-$stamp.zip")
        ZipOutputStream(FileOutputStream(archive).buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("EXPORT_README.txt"))
            zip.write(
                ("NetDoctor diagnostic export\n" +
                    "Contains up to seven daily JSONL logs and generated summary JSON files.\n" +
                    "UID values are included for app-activity correlation; package names and labels are not stored.\n" +
                    "No message content, packet payloads, VPN credentials, SSIDs, BSSIDs or precise location are included.\n" +
                    "Android per-app traffic counters and foreground event timing are approximate.\n" +
                    "This archive was created locally after an explicit user action; no automatic upload occurs.\n")
                    .toByteArray(Charsets.UTF_8)
            )
            zip.closeEntry()
            for (file in files) {
                zip.putNextEntry(ZipEntry(file.name))
                BufferedInputStream(FileInputStream(file)).use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return archive
    }
}
