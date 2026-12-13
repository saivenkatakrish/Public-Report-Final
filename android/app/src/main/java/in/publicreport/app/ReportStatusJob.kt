package `in`.publicreport.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal class ReportStatusJob : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    private var work: Future<*>? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = executor.submit {
            try {
                checkResolved()
            } finally {
                if (!Thread.currentThread().isInterrupted) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel(true)
        return true
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun checkResolved() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val notifications = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 24 && !notifications.areNotificationsEnabled()) return
        val completed = getSharedPreferences("resolved-alerts", MODE_PRIVATE)
        val service = ReportService().apply { address = BuildConfig.HOSTED_SERVER }
        val candidates = ReportQueue(this).recent().asSequence().filterNot { it.getBoolean("pending") }
            .map { it.getJSONObject("report") }.filterNot { completed.getBoolean(it.getString("id"), false) }
        for (report in candidates.take(12)) {
            if (Thread.currentThread().isInterrupted) return
            val id = report.getString("id")
            val category = report.getString("category")
            if (runCatching { service.track(id, category) }.getOrNull() != "resolved") continue
            if (Thread.currentThread().isInterrupted) return
            val locale = report.optString("language", "en")
            val title = trackerText(locale)
            if (Build.VERSION.SDK_INT >= 26) {
                notifications.createNotificationChannel(NotificationChannel(CHANNEL, title.title, NotificationManager.IMPORTANCE_DEFAULT))
            }
            val launch = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            @Suppress("DEPRECATION")
            val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
            notifications.notify(id, 1, builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title.statuses.getValue("resolved"))
                .setContentText(ReportLanguage(this).label(locale, category))
                .setContentIntent(launch)
                .setAutoCancel(true)
                .build())
            completed.edit().putBoolean(id, true).apply()
        }
    }

    companion object {
        private const val JOB_ID = 217
        private const val CHANNEL = "report-status"

        fun scheduleNow(context: Context) {
            if (BuildConfig.HOSTED_SERVER.isBlank()) return
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(JOB_ID + 1, ComponentName(context, ReportStatusJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setOverrideDeadline(5_000)
                    .build()
            )
        }

        fun schedule(context: Context) {
            if (BuildConfig.HOSTED_SERVER.isBlank()) return
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.allPendingJobs.any { it.id == JOB_ID }) return
            scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, ReportStatusJob::class.java))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build())
        }
    }
}
