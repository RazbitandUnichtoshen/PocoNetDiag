package com.netdoctor

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Schedules coarse, best-effort snapshots that can continue after the app is closed. */
object DailyObservationScheduler {
    private const val UNIQUE_WORK_NAME = "netdoctor_daily_observation"
    private const val INITIAL_WORK_NAME = "netdoctor_daily_observation_initial"

    fun start(context: Context) {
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
        val workManager = WorkManager.getInstance(context.applicationContext)
        workManager.cancelUniqueWork(INITIAL_WORK_NAME)
        workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
    }
}
