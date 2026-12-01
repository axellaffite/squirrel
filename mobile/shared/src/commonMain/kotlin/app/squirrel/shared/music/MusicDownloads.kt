package app.squirrel.shared.music

import app.squirrel.shared.api.ApiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The platform's downloader (Android: media3's DownloadManager). Ids are track ids; the bytes are
 * stored under the track's content version. It reports progress back through [MusicStore].
 */
interface DownloadExecutor {
    /** Starts (or restarts with a new network condition) the download of [track]. */
    fun start(track: MusicTrack, wifiOnly: Boolean)

    /** Stops and deletes the download of track [id]. */
    fun remove(id: String)
}

private const val NOT_FOUND = 404
private const val FORBIDDEN = 403

/** How a pinned album or playlist reads its tracks now (an album's or a playlist's from the server). */
data class PinContent(val title: String, val subtitle: String?, val coverIds: List<String>, val tracks: List<MusicTrack>)

/**
 * Keeps the downloads in line with the pins: added tracks are fetched, removed ones dropped, a
 * track two pins keep is stored once. A pin whose album or playlist is gone (404, 403: unshared)
 * goes; one that cannot be read now (offline) keeps the tracks it had.
 */
class MusicDownloads(
    private val store: MusicStore,
    private val executor: DownloadExecutor,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private val mutex = Mutex()

    /** Keeps [key] on the phone, then fetches its tracks with [read] when it can. */
    suspend fun pin(key: PinKey, wifiOnly: Boolean, content: PinContent, read: suspend (PinKey) -> PinContent) {
        withContext(io) {
            store.putPin(key, wifiOnly, content.title, content.subtitle, content.coverIds, now())
            if (content.tracks.isNotEmpty()) {
                store.setPinTracks(key, content.title, content.subtitle, content.coverIds, content.tracks.map { it.id })
            }
        }
        sync(read, only = key, known = content.tracks.takeIf { it.isNotEmpty() })
    }

    /** No longer keeps [key]: what no other pin keeps is deleted. */
    suspend fun unpin(key: PinKey) {
        withContext(io) { store.deletePin(key) }
        sync(read = null)
    }

    /** Changes the network condition of [key]'s downloads. */
    suspend fun setWifiOnly(key: PinKey, wifiOnly: Boolean) {
        withContext(io) {
            val pin = store.pin(key) ?: return@withContext
            store.putPin(key, wifiOnly, pin.title, pin.subtitle, pin.coverIds, now())
        }
        sync(read = null)
    }

    /**
     * Reads the pins afresh with [read] ([only] that one, or all; none when null), then applies the
     * plan. [known]: [only]'s tracks, already read by the caller.
     */
    suspend fun sync(read: (suspend (PinKey) -> PinContent)?, only: PinKey? = null, known: List<MusicTrack>? = null): DownloadPlan =
        mutex.withLock {
            val fresh = mutableMapOf<String, MusicTrack>()
            known?.forEach { fresh[it.id] = it }
            if (read != null) {
                val keys = withContext(io) { store.pins().map { it.key } }.filter { only == null || it == only }
                keys.filter { known == null || it != only }.forEach { key -> refresh(key, read)?.forEach { fresh[it.id] = it } }
            }
            withContext(io) { apply(fresh) }
        }

    private suspend fun refresh(key: PinKey, read: suspend (PinKey) -> PinContent): List<MusicTrack>? = try {
        val content = read(key)
        withContext(io) { store.setPinTracks(key, content.title, content.subtitle, content.coverIds, content.tracks.map { it.id }) }
        content.tracks
    } catch (e: CancellationException) {
        throw e
    } catch (e: ApiError) {
        if (e.fromServer && (e.status == NOT_FOUND || e.status == FORBIDDEN)) withContext(io) { store.deletePin(key) }
        null
    } catch (_: Exception) {
        null // Offline: the pin keeps the tracks it had.
    }

    private fun apply(fresh: Map<String, MusicTrack>): DownloadPlan {
        val pins = store.pinnedTracksWith(fresh)
        val plan = planDownloads(pins, store.held())
        plan.remove.forEach { id ->
            executor.remove(id)
            store.deleteDownload(id)
        }
        plan.add.forEach { want ->
            store.addDownload(want)
            executor.start(want.track, want.wifiOnly)
        }
        plan.restart.forEach { want ->
            store.setDownloadWifi(want.track.id, want.wifiOnly)
            store.setDownloadState(want.track.id, DownloadState.Queued, 0)
            executor.start(want.track, want.wifiOnly)
        }
        // Kept downloads take the server's current titles and tags.
        val changed = plan.add.map { it.track.id }.toSet()
        fresh.values.filter { it.id !in changed }.forEach(store::describeDownload)
        return plan
    }

    /** The pins' tracks, the [fresh] copy where one was just read, else the stored one. */
    private fun MusicStore.pinnedTracksWith(fresh: Map<String, MusicTrack>): List<PinnedTracks> {
        val stored = pinnedTracks()
        return stored.map { pin ->
            val ids = trackIds(pin.key)
            val byId = pin.tracks.associateBy { it.id }
            pin.copy(tracks = ids.mapNotNull { fresh[it] ?: byId[it] })
        }
    }
}
