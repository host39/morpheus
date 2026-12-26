package com.host39.morpheus.clips

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.host39.morpheus.MorpheusApplication
import java.util.concurrent.TimeUnit.HOURS
import kotlin.concurrent.thread

/** Expiry is enforced on every read, even when Android defers this offline cleanup. */
class ClipCleanup : JobService() {
    override fun onStartJob(parameters: JobParameters): Boolean {
        thread {
            (application as MorpheusApplication).libraries.expireClips()
            jobFinished(parameters, false)
        }
        return true
    }

    override fun onStopJob(parameters: JobParameters): Boolean = true

    companion object {
        private const val CLEANUP = 3

        fun schedule(context: Context): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(CLEANUP) != null) return true
            val job =
                JobInfo.Builder(CLEANUP, ComponentName(context, ClipCleanup::class.java))
                    .setPeriodic(HOURS.toMillis(6))
                    .setPersisted(true)
                    .build()
            return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
        }
    }
}
