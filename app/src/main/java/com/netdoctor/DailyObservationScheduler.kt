package com.netdoctor

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Schedules coarse, best-effort snapshots that can continue after the app is closed. */
object DailyObservationScheduler {
    private const val UNIQUE_WORK_NAME = "netdoctor_daily_observation"

    fun start(context: Context) {
        val request = PeriodicWorkRequestBuilder<DailyObservationWorker>(
            15, TimeUnit.MINUTES
        ).build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(UNIQUE_WORK_NAME)
    }
}
