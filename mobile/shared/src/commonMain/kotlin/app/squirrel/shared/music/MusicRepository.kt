package app.squirrel.shared.music

import app.squirrel.api.apis.MusicApi
import app.squirrel.api.models.AddPlaylistItemsRequest
import app.squirrel.api.models.AlbumPage
import app.squirrel.api.models.ArtistDetail
import app.squirrel.api.models.ArtistPage
import app.squirrel.api.models.MusicAlbumDetail
import app.squirrel.api.models.MusicOverview
import app.squirrel.api.models.MusicSearchResults
import app.squirrel.api.models.PlayDto
import app.squirrel.api.models.PlaylistDto
import app.squirrel.api.models.PlaylistItemDto
import app.squirrel.api.models.PlaylistNameRequest
import app.squirrel.api.models.RecordPlaysRequest
import app.squirrel.api.models.RemovePlaylistItemsRequest
import app.squirrel.api.models.TrackPage
import app.squirrel.shared.api.ApiError
import app.squirrel.shared.api.SquirrelApi
import app.squirrel.shared.api.bodyOrThrow
import app.squirrel.shared.api.okOrThrow
import kotlin.time.Instant

/** Sort orders of the album and track lists. */
enum class MusicSort { Title, Recent }

/** The most plays one `POST /api/music/plays` takes. */
const val PLAYS_BATCH = 500

/** Pages of playlist items read at most when a whole playlist is needed (500 × 40 = 20 000). */
private const val MAX_PAGES = 40
private const val PAGE = 500
private const val UNPROCESSABLE = 422

/**
 * The music library over the generated client (`/api/music`). Every call throws [ApiError] (or a
 * network exception); screens wrap them. Tracks are the file nodes: no delete from the phone.
 */
class MusicRepository(private val api: SquirrelApi) {
    private val music: MusicApi get() = api.music

    suspend fun overview(): MusicOverview = music.musicOverview().bodyOrThrow()

    suspend fun albums(sort: MusicSort = MusicSort.Title, cursor: String? = null, artistId: String? = null): AlbumPage =
        music.listMusicAlbums(artistId = artistId, sort = sort.albums(), cursor = cursor).bodyOrThrow()

    suspend fun album(id: String): MusicAlbumDetail = music.getMusicAlbum(id).bodyOrThrow()

    suspend fun artists(cursor: String? = null): ArtistPage = music.listArtists(cursor = cursor).bodyOrThrow()

    suspend fun artist(id: String): ArtistDetail = music.getArtist(id).bodyOrThrow()

    suspend fun tracks(sort: MusicSort = MusicSort.Title, cursor: String? = null): TrackPage =
        music.listTracks(sort = sort.tracks(), cursor = cursor).bodyOrThrow()

    suspend fun search(query: String): MusicSearchResults = music.searchMusic(query).bodyOrThrow()

    suspend fun playlists(): List<PlaylistDto> = music.listPlaylists().bodyOrThrow()

    suspend fun playlist(id: String): PlaylistDto = music.getPlaylist(id).bodyOrThrow()

    /** Every item of a playlist, in order (all pages). */
    suspend fun playlistItems(id: String): List<PlaylistItemDto> {
        val items = mutableListOf<PlaylistItemDto>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val page = music.playlistItems(id, cursor = cursor, limit = PAGE).bodyOrThrow()
            items += page.items
            cursor = page.nextCursor ?: return items
        }
        return items
    }

    /** What a pinned album or playlist keeps now. */
    suspend fun pinContent(key: PinKey): PinContent = when (key.kind) {
        PinKind.Album -> album(key.id).let { detail ->
            PinContent(detail.album.title, detail.album.artist, listOfNotNull(detail.album.coverId), detail.tracks.map { it.toMusicTrack() })
        }
        PinKind.Playlist -> {
            val playlist = playlist(key.id)
            PinContent(playlist.name, playlist.sharedBy?.displayName, playlist.coverIds, playlistItems(key.id).map { it.track.toMusicTrack() })
        }
    }

    suspend fun createPlaylist(name: String): PlaylistDto = music.createPlaylist(PlaylistNameRequest(name)).bodyOrThrow()

    suspend fun renamePlaylist(id: String, name: String): PlaylistDto =
        music.renamePlaylist(id, PlaylistNameRequest(name)).bodyOrThrow()

    suspend fun deletePlaylist(id: String) = music.deletePlaylist(id).okOrThrow()

    /** Adds [trackIds] at the end; the number added. */
    suspend fun addToPlaylist(id: String, trackIds: List<String>): Long =
        music.addPlaylistItems(id, AddPlaylistItemsRequest(trackIds = trackIds)).bodyOrThrow().changed

    suspend fun removeFromPlaylist(id: String, itemIds: List<String>): Long =
        music.removePlaylistItems(id, RemovePlaylistItemsRequest(itemIds = itemIds)).bodyOrThrow().changed

    suspend fun likeTrack(id: String, liked: Boolean) =
        (if (liked) music.likeTrack(id) else music.unlikeTrack(id)).okOrThrow()

    suspend fun likeAlbum(id: String, liked: Boolean) =
        (if (liked) music.likeAlbum(id) else music.unlikeAlbum(id)).okOrThrow()

    suspend fun recordPlays(plays: List<PendingPlay>): Long = music.recordPlays(
        RecordPlaysRequest(plays.map { PlayDto(playedAt = Instant.fromEpochMilliseconds(it.playedAtMs), trackId = it.trackId) }),
    ).bodyOrThrow().changed

    /**
     * Sends the plays [store] holds, oldest first, in batches of [PLAYS_BATCH], deleting each batch
     * once the server took it (a batch it refuses as invalid is dropped, it would never pass).
     * Stops at the first network failure, leaving the rest for later. The number of plays sent.
     */
    suspend fun flushPlays(store: MusicStore): Int {
        var sent = 0
        while (true) {
            val batch = store.oldestPlays(PLAYS_BATCH)
            if (batch.isEmpty()) return sent
            try {
                recordPlays(batch)
                sent += batch.size
            } catch (e: ApiError) {
                if (!(e.fromServer && e.status == UNPROCESSABLE)) throw e
            }
            store.deletePlays(batch.map { it.id })
        }
    }

    private fun MusicSort.albums() = when (this) {
        MusicSort.Title -> MusicApi.SortListMusicAlbums.title
        MusicSort.Recent -> MusicApi.SortListMusicAlbums.recent
    }

    private fun MusicSort.tracks() = when (this) {
        MusicSort.Title -> MusicApi.SortListTracks.title
        MusicSort.Recent -> MusicApi.SortListTracks.recent
    }
}

/** A failure that says nothing about the server: no network, a timeout, a proxy page. */
fun Throwable.isOffline(): Boolean = this !is ApiError || !fromServer
