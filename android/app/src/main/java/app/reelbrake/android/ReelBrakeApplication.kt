package app.reelbrake.android

import android.app.Application
import app.reelbrake.android.data.ReelBrakeRepository
import app.reelbrake.android.update.GitHubUpdateManager
import app.reelbrake.android.update.UpdateCheckWorker

class ReelBrakeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ReelBrakeRepository.getInstance(this)
        GitHubUpdateManager.ensureNotificationChannel(this)
        UpdateCheckWorker.schedule(this)
    }
}
