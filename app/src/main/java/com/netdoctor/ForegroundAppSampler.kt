package com.netdoctor

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import org.json.JSONObject

/**
 * Observes only foreground app transitions using Android Usage Access.
 * Package names are resolved to UID locally and never written to diagnostic logs.
 */
class ForegroundAppSampler(context: Context) {
    private val appContext = context.applicationContext
    private val usage = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private var lastQueryMs = (System.currentTimeMillis() - INITIAL_LOOKBACK_MS).coerceAtLeast(0L)
    private var foregroundUid: Int? = null

    fun currentUid(): Int? = foregroundUid

    fun poll(): JSONObject? {
        val now = System.currentTimeMillis()
        if (!AppTrafficSampler(appContext).hasUsageAccess()) {
            lastQueryMs = now
            if (foregroundUid != null) {
                foregroundUid = null
                return JSONObject()
                    .put("record_type", "foreground_app_transition")
                    .put("timestamp_epoch_ms", now)
                    .put("foreground_uid", JSONObject.NULL)
                    .put("source", "usage_access_unavailable")
            }
            return null
        }
        if (now <= lastQueryMs) return null
        return try {
            val events = usage.queryEvents(lastQueryMs, now)
            val event = UsageEvents.Event()
            var changed = false
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val packageName = event.packageName ?: continue
                val uid = try {
                    appContext.packageManager.getPackageUid(packageName, 0)
                } catch (_: Exception) {
                    continue
                }
                when {
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                        event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                        if (foregroundUid != uid) {
                            foregroundUid = uid
                            changed = true
                        }
                    }
                    event.eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
                        event.eventType == UsageEvents.Event.ACTIVITY_STOPPED ||
                        event.eventType == UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                        if (foregroundUid == uid) {
                            foregroundUid = null
                            changed = true
                        }
                    }
                }
            }
            lastQueryMs = now
            if (!changed) null else JSONObject()
                .put("record_type", "foreground_app_transition")
                .put("timestamp_epoch_ms", now)
                .put("foreground_uid", foregroundUid ?: JSONObject.NULL)
                .put("source", "android_usage_events")
        } catch (_: SecurityException) {
            foregroundUid = null
            lastQueryMs = now
            null
        } catch (_: Exception) {
            foregroundUid = null
            lastQueryMs = now
            null
        }
    }

    companion object {
        private const val INITIAL_LOOKBACK_MS = 30_000L
    }
}
