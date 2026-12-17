package com.netdoctor

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process

/**
 * Reads Android aggregate per-UID byte counters after the user grants Usage Access.
 * Package names and traffic destinations are deliberately not collected.
 *
 * The requested range can be a rolling 15-minute window or a day-to-date window.
 * Android stores usage in time buckets whose granularity may be much coarser, so
 * values can lag or jump and must not be interpreted as exact real-time deltas.
 */
class AppTrafficSampler(context: Context) {
    private val appContext = context.applicationContext
    private val statsManager =
        appContext.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager

    data class UidTraffic(val uid: Int, val rxBytes: Long, val txBytes: Long)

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

    fun sample(
        nowMs: Long = System.currentTimeMillis(),
        requestedStartMs: Long = (nowMs - DEFAULT_WINDOW_MS).coerceAtLeast(0L)
    ): Result {
        val start = requestedStartMs.coerceAtLeast(0L).coerceAtMost(nowMs)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result(false, "requires_android_10", start, nowMs)
        }
        if (!hasUsageAccess()) {
            return Result(false, "usage_access_not_granted", start, nowMs)
        }
        return try {
            Result(
                true, null, start, nowMs,
                queryNetworkType(ConnectivityManager.TYPE_WIFI, start, nowMs),
                // On Android 10+, null subscriberId requests all mobile networks without
                // requiring restricted subscriber identifiers.
                queryNetworkType(ConnectivityManager.TYPE_MOBILE, start, nowMs)
            )
        } catch (_: SecurityException) {
            Result(false, "permission_denied", start, nowMs)
        } catch (e: Exception) {
            Result(false, "stats_unavailable_${e.javaClass.simpleName}", start, nowMs)
        }
    }

    private fun queryNetworkType(
        networkType: Int,
        startMs: Long,
        endMs: Long
    ): List<UidTraffic> {
        val totals = LinkedHashMap<Int, Pair<Long, Long>>()
        val stats = statsManager.querySummary(networkType, null, startMs, endMs)
            ?: throw IllegalStateException("stats_query_returned_null")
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
        private const val DEFAULT_WINDOW_MS = 15 * 60 * 1000L
    }
}
