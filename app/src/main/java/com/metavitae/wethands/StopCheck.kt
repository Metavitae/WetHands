package com.metavitae.wethands

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Every 15 minutes (Android's shortest repeat), redraw the star widget, so it shows STOPPED soon after the phone kills
 * Handloft (founder's pick, Dec 20). Planned while a widget is on the home screen; cancelled when the last one is removed.
 */
class StopCheck : JobService() {
    companion object {
        private const val ID = 4711
        fun plan(c: Context) = runCatching {
            val js = c.getSystemService(JobScheduler::class.java) ?: return@runCatching
            if (js.getPendingJob(ID) != null) return@runCatching
            js.schedule(JobInfo.Builder(ID, ComponentName(c, StopCheck::class.java)).setPeriodic(15 * 60 * 1000L).build())
        }
        fun cancel(c: Context) = runCatching { c.getSystemService(JobScheduler::class.java)?.cancel(ID) }
    }
    override fun onStartJob(p: JobParameters?): Boolean { StarWidget.refresh(this); return false }
    override fun onStopJob(p: JobParameters?) = false
}
