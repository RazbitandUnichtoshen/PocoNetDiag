package com.netdoctor

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Private app-storage JSONL logger. No SSIDs, BSSIDs, subscriber IDs or locations. */
class DiagnosticLog(context: Context) {
    private val directory = File(context.filesDir, "diagnostics").apply { mkdirs() }

    private fun todayFile(): File {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return File(directory, "netdoctor-$day.jsonl")
    }

    fun append(record: JSONObject) = synchronized(GLOBAL_LOCK) {
        FileOutputStream(todayFile(), true).bufferedWriter(Charsets.UTF_8).use {
            it.append(record.toString())
            it.newLine()
        }
    }

    fun currentFile(): File = todayFile()

    companion object {
        private val GLOBAL_LOCK = Any()
        fun <T> withWriteLock(action: () -> T): T = synchronized(GLOBAL_LOCK, action)
    }
}
