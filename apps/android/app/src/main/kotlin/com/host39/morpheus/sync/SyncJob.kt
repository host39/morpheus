package com.host39.morpheus.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.host39.morpheus.MorpheusApplication
import java.util.concurrent.TimeUnit.HOURS
import java.util.concurrent.TimeUnit.MINUTES
import kotlin.concurrent.thread

/** Syncs when the phone finds a good moment, also after a restart and without the app open. */
class SyncJob : JobService() {
    override fun onStartJob(parameters: JobParameters): Boolean {
        val sync = (application as MorpheusApplication).sync
        thread { jobFinished(parameters, !sync.synchronize()) }
        return true
    }

    /** What was sent so far counts. The next try sends the rest. */
    override fun onStopJob(parameters: JobParameters): Boolean = true

    companion object {
        private const val SOON = 1
        private const val REPEATED = 2

        /** Tries as soon as there is a network, and again later while the server is away. */
        fun request(context: Context) =
            schedule(context, SOON) {
                setBackoffCriteria(MINUTES.toMillis(1), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            }

        /** Fetches what other devices changed. */
        fun repeat(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            // Scheduling it again would start the wait from the beginning.
            if (scheduler.getPendingJob(REPEATED) != null) return
            schedule(context, REPEATED) { setPeriodic(HOURS.toMillis(6)) }
        }

        private fun schedule(context: Context, id: Int, configure: JobInfo.Builder.() -> Unit) {
            val job =
                JobInfo.Builder(id, ComponentName(context, SyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .apply(configure)
                    .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }
    }
}
