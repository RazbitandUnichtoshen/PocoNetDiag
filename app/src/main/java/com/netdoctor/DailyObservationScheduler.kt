package com.netdoctor

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Best-effort background snapshots continue after the detailed foreground session ends. */
object DailyObservationScheduler {
    private const val UNIQUE_WORK_NAME = "netdoctor_daily_observation"
    private const val INITIAL_WORK_NAME = "netdoctor_daily_observation_initial"
    private const val PREFS = "netdoctor_daily_observation_state"
    private const val KEY_ENABLED = "enabled"

    fun start(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, true).apply()
        val workManager = WorkManager.getInstance(context.applicationContext)
        workManager.enqueueUniqueWork(
            INITIAL_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DailyObservationWorker>().build()
        )
        val periodic = PeriodicWorkRequestBuilder<DailyObservationWorker>(
            15, TimeUnit.MINUTES
        ).build()
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            periodic
        )
    }

    fun stop(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, false).apply()
        val workManager = WorkManager.getInstance(context.applicationContext)
        workManager.cancelUniqueWork(INITIAL_WORK_NAME)
        workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)
}
