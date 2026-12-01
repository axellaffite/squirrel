package app.squirrel.android.music

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.squirrel.android.SquirrelApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sends the plays recorded on the phone once a network is there (the car in a tunnel, a flight).
 * A run that could not send everything is retried with WorkManager's backoff.
 */
class MusicPlaysWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as SquirrelApp).graph
        graph.flushPlays()
        val left = withContext(Dispatchers.IO) { graph.musicStore.pendingPlays() }
        return if (left == 0L || graph.api == null) Result.success() else Result.retry()
    }

    companion object {
        const val NAME = "music-plays"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<MusicPlaysWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}

/** Wi-Fi is back (an unmetered network): Wi-Fi-only downloads go on, even with the app closed. */
class MusicWifiWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as SquirrelApp
        app.graph.awaitReady()
        app.music.downloader.applyNetwork()
        return Result.success()
    }

    companion object {
        const val NAME = "music-wifi"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<MusicWifiWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
