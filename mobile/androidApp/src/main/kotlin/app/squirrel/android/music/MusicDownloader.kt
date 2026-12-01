package app.squirrel.android.music

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.net.toUri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import app.squirrel.shared.api.SquirrelApi
import app.squirrel.shared.music.DownloadExecutor
import app.squirrel.shared.music.DownloadState
import app.squirrel.shared.music.MusicStore
import app.squirrel.shared.music.MusicTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Downloads of pinned music through media3's [DownloadManager] into the never-evicted download
 * cache, keyed by content version. Wi-Fi only is per download: on a metered network those get a
 * stop reason (state "waiting_wifi") until an unmetered one is back (seen here while the app
 * runs, by [MusicWifiWorker] otherwise). Progress goes to [MusicStore] for the screens.
 */
@OptIn(UnstableApi::class)
class MusicDownloader(
    private val context: Context,
    caches: MusicCaches,
    private val store: () -> MusicStore,
    private val api: () -> SquirrelApi?,
) : DownloadExecutor {
    private val io = CoroutineScope(Dispatchers.IO)
    private var poll: Job? = null
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    val manager: DownloadManager = DownloadManager(
        context,
        caches.database,
        caches.downloads,
        MusicHttp.upstream(MusicHttp.client(api)),
        Executors.newFixedThreadPool(PARALLEL),
    ).apply {
        maxParallelDownloads = PARALLEL
        requirements = Requirements(Requirements.NETWORK)
        addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) = record(download)
            override fun onDownloadsPausedChanged(manager: DownloadManager, downloadsPaused: Boolean) = Unit
        })
    }

    init {
        connectivity?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = applyNetwork()
            override fun onLost(network: Network) = applyNetwork()
        })
    }

    private fun metered(): Boolean = connectivity?.isActiveNetworkMetered ?: true

    override fun start(track: MusicTrack, wifiOnly: Boolean) {
        val url = api()?.contentUrl(track.id) ?: return
        val request = DownloadRequest.Builder(track.id, url.toUri())
            .setCustomCacheKey(track.contentVersion)
            .setMimeType(track.mime)
            .build()
        val reason = if (wifiOnly && metered()) STOP_WAITING_WIFI else Download.STOP_REASON_NONE
        DownloadServiceStarter.add(context, request, reason) { manager.addDownload(request, reason) }
        if (reason != Download.STOP_REASON_NONE) MusicWifiWorker.enqueue(context)
    }

    override fun remove(id: String) {
        DownloadServiceStarter.remove(context, id) { manager.removeDownload(id) }
    }

    /** Wi-Fi-only downloads stop on a metered network and go on without one. */
    fun applyNetwork() {
        io.launch {
            val wifiOnly = store().held().filter { it.wifiOnly }.map { it.nodeId }.toSet()
            if (wifiOnly.isEmpty()) return@launch
            val reason = if (metered()) STOP_WAITING_WIFI else Download.STOP_REASON_NONE
            launch(Dispatchers.Main) { wifiOnly.forEach { manager.setStopReason(it, reason) } }
            if (reason != Download.STOP_REASON_NONE) MusicWifiWorker.enqueue(context)
        }
    }

    /** Signed out: every download goes (the cache is emptied by [MusicCaches.clear]). */
    fun forget() {
        manager.removeAllDownloads()
    }

    private fun record(download: Download) {
        val state = stateOf(download)
        val bytes = if (state == DownloadState.Done) download.contentLength.coerceAtLeast(download.bytesDownloaded) else download.bytesDownloaded
        io.launch { store().setDownloadState(download.request.id, state, bytes) }
        if (state == DownloadState.Downloading) watch()
    }

    /** media3 reports progress only on state changes: read it every second while downloading. */
    private fun watch() {
        if (poll?.isActive == true) return
        poll = CoroutineScope(Dispatchers.Main).launch {
            while (isActive) {
                val active = manager.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }
                if (active.isEmpty()) break
                active.forEach { d -> io.launch { store().setDownloadState(d.request.id, DownloadState.Downloading, d.bytesDownloaded) } }
                delay(PROGRESS_MS)
            }
        }
    }

    companion object {
        const val STOP_WAITING_WIFI = 1
        private const val PARALLEL = 2
        private const val PROGRESS_MS = 1000L

        /** Pure: a media3 download state as the screens name it. */
        fun stateOf(download: Download): DownloadState = stateOf(download.state, download.stopReason)

        fun stateOf(state: Int, stopReason: Int): DownloadState = when (state) {
            Download.STATE_COMPLETED -> DownloadState.Done
            Download.STATE_DOWNLOADING -> DownloadState.Downloading
            Download.STATE_FAILED -> DownloadState.Failed
            Download.STATE_STOPPED -> if (stopReason == STOP_WAITING_WIFI) DownloadState.WaitingWifi else DownloadState.Queued
            else -> DownloadState.Queued
        }
    }
}

/**
 * Adds and removes through [MusicDownloadService] so long downloads run in the foreground; when
 * the system refuses to start it (the app in the background), straight on the manager.
 */
@OptIn(UnstableApi::class)
internal object DownloadServiceStarter {
    fun add(context: Context, request: DownloadRequest, stopReason: Int, fallback: () -> Unit) = attempt(fallback) {
        DownloadService.sendAddDownload(context, MusicDownloadService::class.java, request, stopReason, false)
    }

    fun remove(context: Context, id: String, fallback: () -> Unit) = attempt(fallback) {
        DownloadService.sendRemoveDownload(context, MusicDownloadService::class.java, id, false)
    }

    private fun attempt(fallback: () -> Unit, send: () -> Unit) {
        try {
            send()
        } catch (_: IllegalStateException) {
            fallback() // Background start not allowed: the manager carries on in-process.
        } catch (_: SecurityException) {
            fallback()
        }
    }
}
