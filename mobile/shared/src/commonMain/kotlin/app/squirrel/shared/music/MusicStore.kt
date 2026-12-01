package app.squirrel.shared.music

import app.cash.sqldelight.coroutines.asFlow
import app.squirrel.shared.db.Music_download
import app.squirrel.shared.db.Music_pin
import app.squirrel.shared.db.SquirrelDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/** Where a download stands. */
enum class DownloadState(val value: String) {
    Queued("queued"),
    Downloading("downloading"),
    /** Wi-Fi only and the phone is on mobile data. */
    WaitingWifi("waiting_wifi"),
    Done("done"),
    Failed("failed"),
    ;

    companion object {
        fun of(value: String): DownloadState = entries.firstOrNull { it.value == value } ?: Queued
    }
}

/** A pinned album or playlist as the screens show it, with its download progress. */
data class Pin(
    val key: PinKey,
    val wifiOnly: Boolean,
    val title: String,
    val subtitle: String?,
    val coverIds: List<String>,
    val tracks: Int = 0,
    val done: Int = 0,
    val bytes: Long = 0,
    val size: Long = 0,
) {
    val complete: Boolean get() = tracks > 0 && done == tracks
}

/** One play not sent to the server yet. */
data class PendingPlay(val id: Long, val trackId: String, val playedAtMs: Long)

/** The music tables of the app's database. Every call blocks: run them off the main thread. */
class MusicStore(private val database: SquirrelDatabase, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val q get() = database.musicQueries

    fun pins(): List<Pin> {
        val downloads = q.downloads().executeAsList().associateBy { it.node_id }
        return q.pins().executeAsList().map { row -> describe(row, downloads) }
    }

    /** The pins, again on every change to pins or downloads (progress included). */
    fun pinsFlow(): Flow<List<Pin>> =
        combine(q.pins().asFlow(), q.pinTracks().asFlow(), q.downloads().asFlow()) { _, _, _ -> pins() }.flowOn(io)

    fun pin(key: PinKey): Pin? {
        val row = q.pin(key.kind.value, key.id).executeAsOneOrNull() ?: return null
        return describe(row, q.downloads().executeAsList().associateBy { it.node_id })
    }

    fun putPin(key: PinKey, wifiOnly: Boolean, title: String, subtitle: String?, coverIds: List<String>, now: Long) {
        q.putPin(key.kind.value, key.id, if (wifiOnly) 1 else 0, title, subtitle, coverIds.take(MOSAIC).joinToString(","), now)
    }

    fun deletePin(key: PinKey) = database.transaction {
        q.deletePin(key.kind.value, key.id)
        q.deletePinTracks(key.kind.value, key.id)
    }

    /** Replaces what [key] keeps (its tracks, in order) and its title, after reading it afresh. */
    fun setPinTracks(key: PinKey, title: String, subtitle: String?, coverIds: List<String>, trackIds: List<String>) =
        database.transaction {
            q.describePin(title, subtitle, coverIds.take(MOSAIC).joinToString(","), key.kind.value, key.id)
            q.deletePinTracks(key.kind.value, key.id)
            trackIds.forEachIndexed { i, id -> q.insertPinTrack(key.kind.value, key.id, i.toLong(), id) }
        }

    /** Every pin with the tracks it kept the last time it was read (offline: what is on the phone). */
    fun pinnedTracks(): List<PinnedTracks> {
        val tracks = q.downloads().executeAsList().associateBy { it.node_id }
        val byPin = q.pinTracks().executeAsList().groupBy { it.kind to it.pin_id }
        return q.pins().executeAsList().mapNotNull { row ->
            val kind = PinKind.of(row.kind) ?: return@mapNotNull null
            val ids = byPin[row.kind to row.id].orEmpty().map { it.node_id }
            PinnedTracks(PinKey(kind, row.id), row.wifi_only != 0L, ids.mapNotNull { tracks[it]?.toMusicTrack() })
        }
    }

    /** The ids of the tracks [key] keeps, in its order (downloaded or not). */
    fun trackIds(key: PinKey): List<String> = q.trackIdsOfPin(key.kind.value, key.id).executeAsList()

    /** A pin's tracks in order; [doneOnly]: only those on the phone already. */
    fun tracksOf(key: PinKey, doneOnly: Boolean = true): List<MusicTrack> =
        q.tracksOfPin(key.kind.value, key.id, if (doneOnly) 1L else 0L).executeAsList().map { it.toMusicTrack() }

    /** Every downloaded track (offline browsing). */
    fun downloadedTracks(): List<MusicTrack> = q.doneDownloads().executeAsList().map { it.toMusicTrack() }

    fun downloadedTrack(id: String): MusicTrack? =
        q.download(id).executeAsOneOrNull()?.takeIf { it.state == DownloadState.Done.value }?.toMusicTrack()

    fun held(): List<Held> = q.downloads().executeAsList().map {
        Held(it.node_id, it.content_version, it.wifi_only != 0L, failed = it.state == DownloadState.Failed.value)
    }

    fun downloadState(id: String): DownloadState? = q.download(id).executeAsOneOrNull()?.let { DownloadState.of(it.state) }

    fun addDownload(want: Wanted) = with(want.track) {
        q.insertDownload(
            id, contentVersion, size, if (want.wifiOnly) 1 else 0, title, artist, artistId, album, albumId, albumArtist,
            durationMs, trackNo?.toLong(), discNo?.toLong(), if (hasCover) 1 else 0, mime, if (mine) 1 else 0,
        )
    }

    /** Titles and tags change on the server without changing the bytes. */
    fun describeDownload(track: MusicTrack) = with(track) {
        q.describeDownload(
            title, artist, artistId, album, albumId, albumArtist, trackNo?.toLong(), discNo?.toLong(),
            if (hasCover) 1 else 0, if (mine) 1 else 0, id,
        )
    }

    fun setDownloadWifi(id: String, wifiOnly: Boolean) = q.setDownloadWifi(if (wifiOnly) 1 else 0, id)

    fun setDownloadState(id: String, state: DownloadState, bytes: Long) = q.setDownloadState(state.value, bytes, id)

    fun deleteDownload(id: String) = q.deleteDownload(id)

    fun addPlay(trackId: String, playedAtMs: Long) = q.addPlay(trackId, playedAtMs)

    fun oldestPlays(limit: Int): List<PendingPlay> =
        q.oldestPlays(limit.toLong()).executeAsList().map { PendingPlay(it.id, it.track_id, it.played_at) }

    fun deletePlays(ids: Collection<Long>) = q.deletePlays(ids)

    fun pendingPlays(): Long = q.countPlays().executeAsOne()

    /** [id] was played now ([atMs]): first of [recentPlaylistIds]. Only the latest few are kept. */
    fun notePlaylistPlayed(id: String, atMs: Long) = database.transaction {
        q.notePlaylist(id, atMs)
        q.trimRecentPlaylists(RECENT_PLAYLISTS_KEPT.toLong())
    }

    /** The playlists played on this phone, most recent first (some may be gone from the server). */
    fun recentPlaylistIds(limit: Int): List<String> = q.recentPlaylists(limit.toLong()).executeAsList()

    private fun describe(row: Music_pin, downloads: Map<String, Music_download>): Pin {
        val ids = q.trackIdsOfPin(row.kind, row.id).executeAsList()
        val rows = ids.mapNotNull { downloads[it] }
        return Pin(
            key = PinKey(PinKind.of(row.kind) ?: PinKind.Album, row.id),
            wifiOnly = row.wifi_only != 0L,
            title = row.title,
            subtitle = row.subtitle,
            coverIds = row.cover_ids.split(',').filter { it.isNotEmpty() },
            tracks = ids.size,
            done = rows.count { it.state == DownloadState.Done.value },
            bytes = rows.sumOf { if (it.state == DownloadState.Done.value) it.size else it.bytes },
            size = rows.sumOf { it.size },
        )
    }

    companion object {
        private const val MOSAIC = 4

        /** Recently played playlists remembered (more than shown: some may be deleted). */
        const val RECENT_PLAYLISTS_KEPT = 20
    }
}
