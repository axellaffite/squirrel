package app.squirrel.android.music

import android.app.Notification
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import androidx.media3.exoplayer.workmanager.WorkManagerScheduler
import app.squirrel.android.R
import app.squirrel.android.SquirrelApp

/** Runs music downloads in the foreground (dataSync) with a progress notification. */
@OptIn(UnstableApi::class)
class MusicDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL,
    R.string.music_downloads_channel,
    0,
) {
    override fun getDownloadManager(): DownloadManager = (application as SquirrelApp).music.downloader.manager

    override fun getScheduler(): Scheduler = WorkManagerScheduler(this, "music-downloads")

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
        DownloadNotificationHelper(this, CHANNEL).buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            null,
            getString(R.string.music_downloads_title),
            downloads,
            notMetRequirements,
        )

    private companion object {
        const val NOTIFICATION_ID = 7301
        const val CHANNEL = "music-downloads"
    }
}
