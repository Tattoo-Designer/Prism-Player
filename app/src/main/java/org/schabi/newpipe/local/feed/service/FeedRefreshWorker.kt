package org.schabi.newpipe.local.feed.service

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.fragments.list.suggested.SuggestedFragment

/**
 * Checks the subscribed channels for new videos in the background, so the feed and Home are
 * already up to date when the app opens. Runs when the app starts (if the last check is old)
 * and about every half hour while the phone has a connection.
 */
class FeedRefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        try {
            FeedLoadManager(applicationContext).startLoading().blockingGet()
            SuggestedFragment.invalidate()
            PreferenceManager.getDefaultSharedPreferences(applicationContext).edit()
                .putLong(LAST_RUN_KEY, System.currentTimeMillis()).apply()
        } catch (ignored: Throwable) {
            // A failed check is simply tried again at the next run.
        }
        return Result.success()
    }

    companion object {
        private const val LAST_RUN_KEY = "vita_feed_refresh_last_run"
        private const val PERIODIC_NAME = "vita_feed_refresh_periodic"
        private const val NOW_NAME = "vita_feed_refresh_now"
        private const val STALE_MILLIS = 10 * 60 * 1000L

        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        @JvmStatic
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<FeedRefreshWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        @JvmStatic
        fun runNowIfStale(context: Context) {
            val last = PreferenceManager.getDefaultSharedPreferences(context)
                .getLong(LAST_RUN_KEY, 0L)
            if (System.currentTimeMillis() - last < STALE_MILLIS) {
                return
            }
            val request = OneTimeWorkRequestBuilder<FeedRefreshWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                NOW_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
