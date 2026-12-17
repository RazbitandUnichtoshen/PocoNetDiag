package com.netdoctor

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.NetworkTemplate
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi

/**
 * Reads Android's aggregate per-UID byte counters. Usage Access is a user-controlled
 * special access; no package names or traffic destinations are written to the log.
 *
 * The queried interval is a rolling 15-minute window because Android/OEM counters can
 * be delayed. These values are window totals, NOT per-minute deltas.
 */
class AppTrafficSampler(context: Context) {
    private val appContext = context.applicationContext
    private val statsManager =
        appContext.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager

    data class UidTraffic(
        val uid: Int,
        val rxBytes: Long,
        val txBytes: Long
    )

    data class Result(
        val available: Boolean,
        val reason: String?,
        val windowStartMs: Long,
        val windowEndMs: Long,
        val wifi: List<UidTraffic> = emptyList(),
        val mobile: List<UidTraffic> = emptyList()
    )

    fun hasUsageAccess(): Boolean {
        val appOps = appContext.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return try {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun sample(nowMs: Long = System.currentTimeMillis()): Result {
        val start = (nowMs - WINDOW_MS).coerceAtLeast(0L)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result(false, "requires_android_10", start, nowMs)
        }
        if (!hasUsageAccess()) {
            return Result(false, "usage_access_not_granted", start, nowMs)
        }
        return try {
            val wifi = queryTemplate(NetworkTemplate.Builder(NetworkTemplate.MATCH_WIFI).build(), start, nowMs)
            val mobile = queryTemplate(NetworkTemplate.Builder(NetworkTemplate.MATCH_MOBILE).build(), start, nowMs)
            Result(true, null, start, nowMs, wifi, mobile)
        } catch (e: SecurityException) {
            Result(false, "permission_denied", start, nowMs)
        } catch (e: Exception) {
            Result(false, "stats_unavailable_${e.javaClass.simpleName}", start, nowMs)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryTemplate(
        template: NetworkTemplate,
        startMs: Long,
        endMs: Long
    ): List<UidTraffic> {
        val totals = LinkedHashMap<Int, Pair<Long, Long>>()
        val stats = statsManager.querySummary(template, startMs, endMs)
        try {
            val bucket = NetworkStats.Bucket()
            while (stats.hasNextBucket()) {
                if (!stats.getNextBucket(bucket)) break
                val uid = bucket.uid
                if (uid < 0) continue
                val previous = totals[uid] ?: (0L to 0L)
                totals[uid] = (previous.first + bucket.rxBytes) to (previous.second + bucket.txBytes)
            }
        } finally {
            stats.close()
        }
        return totals.map { (uid, bytes) -> UidTraffic(uid, bytes.first, bytes.second) }
            .filter { it.rxBytes > 0L || it.txBytes > 0L }
            .sortedByDescending { it.rxBytes + it.txBytes }
    }

    companion object {
        private const val WINDOW_MS = 15 * 60 * 1000L
    }
}
