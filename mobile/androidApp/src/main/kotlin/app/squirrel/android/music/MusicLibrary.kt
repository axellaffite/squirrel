package app.squirrel.android.music

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.squirrel.android.music.MusicItems.Style
import app.squirrel.api.models.MusicAlbumDto
import app.squirrel.api.models.PlaylistDto
import app.squirrel.shared.music.MusicRepository
import app.squirrel.shared.music.MusicStore
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.PinKey
import app.squirrel.shared.music.PinKind
import app.squirrel.shared.music.isOffline
import app.squirrel.shared.music.matchDownloaded
import app.squirrel.shared.music.toMusicTrack
import app.squirrel.shared.music.tracksForQuery
import app.squirrel.ui.music.tracksSummary
import kotlinx.coroutines.CancellationException
import kotlin.random.Random

/** The browse tree's ids. Tracks are "track/<context>/<index>/<trackId>", so a tap plays its list. */
object BrowseIds {
    const val ROOT = "root"
    const val HOME = "home"
    const val PLAYED = "home/played"
    const val ADDED = "home/added"
    const val FAVOURITES = "home/favourites"
    const val PLAYLISTS = "playlists"
    const val LIBRARY = "library"
    const val ARTISTS = "library/artists"
    const val ALBUMS = "library/albums"
    const val DOWNLOADED = "downloaded"
    const val ALBUM = "album/"
    const val ARTIST = "artist/"
    const val PLAYLIST = "playlist/"
    const val PIN = "pin/"
    const val TRACK = "track/"
    /** "playall/<context>", "shuffle/<context>": a playlist's Play and Shuffle rows. */
    const val PLAY_ALL = "playall/"
    const val SHUFFLE = "shuffle/"

    fun track(context: String, index: Int, id: String) = "$TRACK$context/$index/$id"
}

/** A track browse id, taken apart. */
data class TrackRef(val context: String, val index: Int, val trackId: String) {
    companion object {
        fun parse(mediaId: String): TrackRef? {
            if (!mediaId.startsWith(BrowseIds.TRACK)) return null
            val parts = mediaId.removePrefix(BrowseIds.TRACK).split('/')
            if (parts.size != 3) return null
            return TrackRef(parts[0], parts[1].toIntOrNull() ?: return null, parts[2])
        }
    }
}

/**
 * The music library as Android Auto (and any allowed media browser) sees it: Home (recently
 * played, recently added, favourites), Playlists, Library (artists → albums → tracks; albums),
 * Downloaded. Network pages fall back to the downloads when the server is out of reach. Voice
 * requests ("play X on Squirrel") resolve through `/api/music/search`, or the downloads offline.
 */
class MusicLibrary(
    private val repo: () -> MusicRepository?,
    private val store: MusicStore,
    /** The stream address of a track on the signed-in server; null signed out. */
    private val streamUrl: (String) -> String?,
) {
    fun root(): MediaItem = MusicItems.folder(BrowseIds.ROOT, "Squirrel")

    suspend fun children(parentId: String): List<MediaItem> = when (parentId) {
        BrowseIds.ROOT -> listOf(
            MusicItems.folder(BrowseIds.HOME, "Home", children = Style.Grid),
            MusicItems.folder(BrowseIds.PLAYLISTS, "Playlists", children = Style.Grid),
            MusicItems.folder(BrowseIds.LIBRARY, "Library"),
            MusicItems.folder(BrowseIds.DOWNLOADED, "Downloaded", children = Style.Grid),
        )
        BrowseIds.HOME -> online(parentId, ::home)
        BrowseIds.LIBRARY -> listOf(
            MusicItems.folder(BrowseIds.ARTISTS, "Artists", children = Style.Grid),
            MusicItems.folder(BrowseIds.ALBUMS, "Albums", children = Style.Grid),
        )
        BrowseIds.DOWNLOADED -> downloaded()
        else -> online(parentId) { r -> remoteChildren(r, parentId) }
    }

    private suspend fun remoteChildren(r: MusicRepository, parentId: String): List<MediaItem> = when {
        parentId == BrowseIds.PLAYED -> r.overview().recentlyPlayed.map(::album)
        parentId == BrowseIds.ADDED -> r.overview().recentlyAdded.map(::album)
        parentId == BrowseIds.FAVOURITES -> r.overview().let { o ->
            o.favouriteAlbums.map(::album) + tracks("fav", o.favouriteTracks.map { it.toMusicTrack() })
        }
        parentId == BrowseIds.PLAYLISTS -> r.overview().let { o -> (o.playlists + o.shared.mapNotNull { it.playlist }).map(::playlist) }
        parentId == BrowseIds.ARTISTS -> r.artists().items.map {
            MusicItems.folder(BrowseIds.ARTIST + it.id, it.name, "${it.albumCount} albums", it.coverId, MediaMetadata.MEDIA_TYPE_ARTIST, Style.Grid)
        }
        parentId == BrowseIds.ALBUMS -> r.albums().items.map(::album)
        parentId.startsWith(BrowseIds.ARTIST) -> r.artist(parentId.removePrefix(BrowseIds.ARTIST)).albums.map(::album)
        parentId.startsWith(BrowseIds.ALBUM) || parentId.startsWith(BrowseIds.PLAYLIST) || parentId.startsWith(BrowseIds.PIN) ->
            page(contextOf(parentId))
        else -> emptyList()
    }

    /**
     * The car's Home, in titled sections: the last playlists played on this phone, the albums
     * added last, then the favourites.
     */
    private suspend fun home(r: MusicRepository): List<MediaItem> {
        val overview = r.overview()
        val recent = store.recentPlaylistIds(MusicStore.RECENT_PLAYLISTS_KEPT)
        val played = if (recent.isEmpty()) {
            emptyList()
        } else {
            val known = (r.playlists() + overview.shared.mapNotNull { it.playlist }).associateBy { it.id }
            recent.mapNotNull(known::get).take(HOME_ROW).map { playlist(it, group = "Recently played") }
        }
        val added = overview.recentlyAdded.take(HOME_ROW).map { album(it, group = "Recently added") }
        // Its cover is the first favourite's; with none, no empty tile.
        val favouriteCover = overview.favouriteAlbums.firstOrNull()?.coverId ?: overview.favouriteTracks.firstOrNull { it.hasCover }?.id
        val favourites = if (overview.favouriteAlbums.isEmpty() && overview.favouriteTracks.isEmpty()) {
            emptyList()
        } else {
            listOf(MusicItems.folder(BrowseIds.FAVOURITES, "Favourites", coverTrackId = favouriteCover, children = Style.Grid, group = "Favourites"))
        }
        return played + added + favourites
    }

    /** A playlist starts playing (a track, the folder, Play or Shuffle): it goes first on Home. */
    fun notePlayed(items: List<MediaItem>, at: Long) {
        val id = items.singleOrNull()?.mediaId ?: return
        val context = actionContext(id) ?: TrackRef.parse(id)?.context ?: contextOf(id)
        playlistOf(context)?.let { store.notePlaylistPlayed(it, at) }
    }

    /** The playlist a context plays ("playlist:<id>", or one kept on the phone), or null. */
    private fun playlistOf(context: String): String? {
        val parts = context.split(':')
        return when {
            parts.size == 2 && parts[0] == "playlist" -> parts[1]
            parts.size == 3 && parts[0] == "pin" && parts[1] == PinKind.Playlist.value -> parts[2]
            else -> null
        }
    }

    /** A folder's page: its tracks, after Play and Shuffle rows for a playlist. */
    private suspend fun page(context: String): List<MediaItem> {
        val tracks = contextTracks(context)
        val actions = if (playlistOf(context) != null && tracks.isNotEmpty()) {
            listOf(
                MusicItems.action(BrowseIds.PLAY_ALL + context, "Play", tracksSummary(tracks.size.toLong(), tracks.sumOf { it.durationMs }), "play"),
                MusicItems.action(BrowseIds.SHUFFLE + context, "Shuffle", "From a random track", "shuffle"),
            )
        } else {
            emptyList()
        }
        return actions + tracks(context, tracks)
    }

    /** What Play or Shuffle starts: the whole list, from the top or shuffled from any track. */
    data class Start(val items: List<MediaItem>, val index: Int, val shuffle: Boolean)

    /** Play or Shuffle tapped ([mediaId]); null for anything else or an empty list. */
    suspend fun start(mediaId: String): Start? {
        val context = actionContext(mediaId) ?: return null
        val items = contextTracks(context).mapNotNull(::playable)
        if (items.isEmpty()) return null
        val shuffle = mediaId.startsWith(BrowseIds.SHUFFLE)
        return Start(items, if (shuffle) Random.nextInt(items.size) else 0, shuffle)
    }

    private fun actionContext(mediaId: String): String? = when {
        mediaId.startsWith(BrowseIds.PLAY_ALL) -> mediaId.removePrefix(BrowseIds.PLAY_ALL)
        mediaId.startsWith(BrowseIds.SHUFFLE) -> mediaId.removePrefix(BrowseIds.SHUFFLE)
        else -> null
    }

    /** "album/<id>" → "album:<id>": a folder's tracks are played in its context. */
    private fun contextOf(folderId: String): String = folderId.replaceFirst('/', ':').replace('/', ':')

    /** Albums and playlists kept on the phone. */
    private fun downloaded(): List<MediaItem> = store.pins().map { pin ->
        val kind = pin.key.kind
        MusicItems.folder(
            "${BrowseIds.PIN}${kind.value}/${pin.key.id}",
            pin.title,
            pin.subtitle,
            pin.coverIds.firstOrNull(),
            if (kind == PinKind.Album) MediaMetadata.MEDIA_TYPE_ALBUM else MediaMetadata.MEDIA_TYPE_PLAYLIST,
        )
    }

    /** The tracks a context plays: an album, a playlist, a download, the favourites. */
    suspend fun contextTracks(context: String): List<MusicTrack> {
        val parts = context.split(':')
        return when (parts.firstOrNull()) {
            "album" -> fromServerOrPin(PinKey(PinKind.Album, parts[1])) { r -> r.album(parts[1]).tracks.map { it.toMusicTrack() } }
            "playlist" -> fromServerOrPin(PinKey(PinKind.Playlist, parts[1])) { r -> r.playlistItems(parts[1]).map { it.track.toMusicTrack() } }
            "pin" -> PinKind.of(parts[1])?.let { store.tracksOf(PinKey(it, parts[2])) }.orEmpty()
            "fav" -> repo()?.let { r -> attempt { r.overview().favouriteTracks.map { it.toMusicTrack() } } }.orEmpty()
            else -> emptyList()
        }
    }

    /** Tracks found for [query]: albums as folders, then tracks; the downloads offline. */
    suspend fun search(query: String): List<MediaItem> {
        val r = repo() ?: return offlineSearch(query)
        return try {
            val found = r.search(query)
            found.albums.map(::album) + tracks("search", found.tracks.map { it.toMusicTrack() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.isOffline()) offlineSearch(query) else emptyList()
        }
    }

    private fun offlineSearch(query: String) = tracks("downloads", matchDownloaded(query, store.downloadedTracks()))

    /**
     * What a controller asked to play, as playable items: a voice query ("play Daft Punk"), a
     * folder, a browse track, or a track the app's own controller sent (its extras).
     */
    suspend fun resolve(items: List<MediaItem>): List<MediaItem> = items.flatMap { item ->
        val query = item.requestMetadata.searchQuery
        when {
            query != null -> voice(query)
            actionContext(item.mediaId) != null -> contextTracks(actionContext(item.mediaId).orEmpty())
            item.mediaId.startsWith(BrowseIds.ALBUM) || item.mediaId.startsWith(BrowseIds.PLAYLIST) || item.mediaId.startsWith(BrowseIds.PIN) ->
                contextTracks(contextOf(item.mediaId))
            else -> listOfNotNull(MusicItems.track(item) ?: store.downloadedTrack(MusicItems.trackIdOf(item.mediaId)))
        }.mapNotNull(::playable)
    }

    /** One browse track picked: its whole list, starting at it. Null when [mediaId] is no track of a list. */
    suspend fun expand(mediaId: String): Pair<List<MediaItem>, Int>? {
        val ref = TrackRef.parse(mediaId) ?: return null
        val tracks = contextTracks(ref.context)
        if (tracks.isEmpty()) return null
        val start = ref.index.takeIf { tracks.getOrNull(it)?.id == ref.trackId } ?: tracks.indexOfFirst { it.id == ref.trackId }
        if (start < 0) return null
        val items = tracks.mapNotNull(::playable)
        return items to start.coerceAtMost(items.lastIndex)
    }

    suspend fun voice(query: String): List<MusicTrack> {
        val r = repo()
        val online = r?.let { attempt { it.tracksForQuery(query) } }
        return online ?: matchDownloaded(query, store.downloadedTracks())
    }

    private fun playable(track: MusicTrack): MediaItem? = streamUrl(track.id)?.let { MusicItems.playable(track, track.id, it) }

    private fun tracks(context: String, tracks: List<MusicTrack>) =
        tracks.mapIndexed { i, t -> MusicItems.playable(t, BrowseIds.track(context, i, t.id)) }

    private fun album(a: MusicAlbumDto, group: String? = null) =
        MusicItems.folder(BrowseIds.ALBUM + a.id, a.title, a.artist, a.coverId, MediaMetadata.MEDIA_TYPE_ALBUM, group = group)

    private fun playlist(p: PlaylistDto, group: String? = null) = MusicItems.folder(
        BrowseIds.PLAYLIST + p.id, p.name, p.sharedBy?.let { "From ${it.displayName}" }, p.coverIds.firstOrNull(), MediaMetadata.MEDIA_TYPE_PLAYLIST,
        group = group,
    )

    private suspend fun fromServerOrPin(key: PinKey, read: suspend (MusicRepository) -> List<MusicTrack>): List<MusicTrack> {
        val r = repo() ?: return store.tracksOf(key)
        return attempt { read(r) } ?: store.tracksOf(key)
    }

    /** Server pages; offline they show what is downloaded instead. */
    private suspend fun online(parentId: String, block: suspend (MusicRepository) -> List<MediaItem>): List<MediaItem> {
        val r = repo() ?: return downloaded()
        return try {
            block(r)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                !e.isOffline() -> emptyList()
                parentId.startsWith(BrowseIds.ALBUM) || parentId.startsWith(BrowseIds.PLAYLIST) -> page(contextOf(parentId))
                else -> downloaded()
            }
        }
    }

    private companion object {
        /** Items per Home section: one row on a car screen. */
        const val HOME_ROW = 5
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
