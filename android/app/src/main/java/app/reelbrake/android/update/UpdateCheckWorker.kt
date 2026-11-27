package app.reelbrake.android.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.reelbrake.android.data.ReelBrakeRepository
import java.util.concurrent.TimeUnit

/**
 * Periodic background worker checking GitHub Releases every 12 hours
 * so friends receive automatic Android update notifications whenever you ship a new release.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repo = ReelBrakeRepository.getInstance(applicationContext)
        if (!repo.currentSnapshot().settings.autoUpdateChecks) {
            return Result.success()
        }

        return when (val check = GitHubUpdateManager.checkForUpdate()) {
            is UpdateCheckResult.UpdateAvailable -> {
                val prefs = applicationContext.getSharedPreferences(PREFS_UPDATES, Context.MODE_PRIVATE)
                val lastNotified = prefs.getString(KEY_LAST_NOTIFIED_TAG, null)
                if (lastNotified != check.release.tagName) {
                    GitHubUpdateManager.showUpdateNotification(applicationContext, check.release)
                    prefs.edit().putString(KEY_LAST_NOTIFIED_TAG, check.release.tagName).apply()
                }
                Result.success()
            }
            is UpdateCheckResult.UpToDate -> Result.success()
            is UpdateCheckResult.Error -> Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "reelbrake_github_update_check"
        private const val PREFS_UPDATES = "reelbrake_update_prefs"
        private const val KEY_LAST_NOTIFIED_TAG = "last_notified_tag"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
