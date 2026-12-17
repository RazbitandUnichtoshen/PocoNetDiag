package com.netdoctor

import android.content.Context
import org.json.JSONObject

/** Keeps the most recent app-traffic window locally for the on-device summary screen. */
class AppTrafficSnapshotStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(snapshot: JSONObject) {
        preferences.edit().putString(KEY_LAST_SNAPSHOT, snapshot.toString()).apply()
    }

    fun load(): JSONObject? {
        val raw = preferences.getString(KEY_LAST_SNAPSHOT, null) ?: return null
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val PREFS_NAME = "netdoctor_app_traffic"
        private const val KEY_LAST_SNAPSHOT = "last_snapshot"
    }
}
