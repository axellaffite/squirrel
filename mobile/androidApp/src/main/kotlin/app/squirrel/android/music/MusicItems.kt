package app.squirrel.android.music

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import app.squirrel.android.BuildConfig
import app.squirrel.shared.music.MusicTrack

/**
 * How tracks travel as media3 [MediaItem]s: everything the player needs is in the metadata's
 * extras (a controller in another process, the car, never sends the stream address), so the
 * session rebuilds the address from the id and the cache key from the content version.
 */
@OptIn(UnstableApi::class)
object MusicItems {
    /** `content://<app>.artwork/<trackId>`: covers the car can read (see [ArtworkProvider]). */
    val ARTWORK_AUTHORITY = "${BuildConfig.APPLICATION_ID}.artwork"

    private const val VERSION = "squirrel.version"
    private const val ARTIST_ID = "squirrel.artist_id"
    private const val ALBUM_ID = "squirrel.album_id"
    private const val ALBUM_ARTIST = "squirrel.album_artist"
    private const val DURATION = "squirrel.duration"
    private const val SIZE = "squirrel.size"
    private const val HAS_COVER = "squirrel.has_cover"
    private const val MIME = "squirrel.mime"
    private const val MINE = "squirrel.mine"
    private const val FAVOURITE = "squirrel.favourite"

    /**
     * The cover of [trackId] for the car. `?look=` names how covers are drawn ([CarArt]): the
     * car caches covers by address, so a new look gets a new address.
     */
    fun artworkUri(trackId: String): Uri =
        Uri.Builder().scheme("content").authority(ARTWORK_AUTHORITY).appendPath(trackId).appendQueryParameter("look", COVER_LOOK).build()

    private const val COVER_LOOK = "square"

    /** One of [CarIcons], served by [ArtworkProvider]. */
    fun iconUri(name: String): Uri =
        Uri.Builder().scheme("content").authority(ARTWORK_AUTHORITY).appendPath(ArtworkProvider.ICON_PATH).appendPath(name).build()

    /** A row that plays something when tapped (a playlist's Play and Shuffle), with an [icon]. */
    fun action(id: String, title: String, subtitle: String, icon: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setArtworkUri(iconUri(icon))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .build(),
        )
        .build()

    /**
     * A playable item for [track]; [mediaId] is the browse id (with its context) or the track id.
     * [uri] is set by the session only (the stream address on the signed-in server).
     */
    fun playable(track: MusicTrack, mediaId: String = track.id, uri: String? = null): MediaItem {
        val extras = Bundle().apply {
            putString(VERSION, track.contentVersion)
            putString(ARTIST_ID, track.artistId)
            putString(ALBUM_ID, track.albumId)
            putString(ALBUM_ARTIST, track.albumArtist)
            putLong(DURATION, track.durationMs)
            putLong(SIZE, track.size)
            putBoolean(HAS_COVER, track.hasCover)
            putString(MIME, track.mime)
            putBoolean(MINE, track.mine)
            putBoolean(FAVOURITE, track.favourite)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setAlbumArtist(track.albumArtist)
            .setTrackNumber(track.trackNo)
            .setDiscNumber(track.discNo)
            .setDurationMs(track.durationMs.takeIf { it > 0 })
            .setArtworkUri(if (track.hasCover) artworkUri(track.id) else null)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(extras)
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(metadata)
            .apply {
                if (uri != null) {
                    setUri(uri)
                    setCustomCacheKey(track.contentVersion)
                    track.mime?.let(::setMimeType)
                }
            }
            .build()
    }

    /** The track an item carries (null for folders or items from elsewhere). */
    fun track(item: MediaItem, id: String = trackIdOf(item.mediaId)): MusicTrack? {
        val m = item.mediaMetadata
        val extras = m.extras ?: return null
        val version = extras.getString(VERSION) ?: return null
        return MusicTrack(
            id = id,
            contentVersion = version,
            title = m.title?.toString().orEmpty(),
            artist = m.artist?.toString().orEmpty(),
            artistId = extras.getString(ARTIST_ID).orEmpty(),
            album = m.albumTitle?.toString().orEmpty(),
            albumId = extras.getString(ALBUM_ID).orEmpty(),
            albumArtist = extras.getString(ALBUM_ARTIST).orEmpty(),
            durationMs = extras.getLong(DURATION),
            size = extras.getLong(SIZE),
            trackNo = m.trackNumber,
            discNo = m.discNumber,
            hasCover = extras.getBoolean(HAS_COVER),
            mime = extras.getString(MIME),
            mine = extras.getBoolean(MINE, true),
            favourite = extras.getBoolean(FAVOURITE),
        )
    }

    /** How a folder's children show in the car: albums as a grid, tracks as a list. */
    enum class Style { Grid, List }

    /** A browsable folder (Home, an album, a playlist…). */
    fun folder(
        id: String,
        title: String,
        subtitle: String? = null,
        coverTrackId: String? = null,
        type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        children: Style = Style.List,
        playable: Boolean = false,
        /** The section it shows under in its parent (items with the same title group together). */
        group: String? = null,
    ): MediaItem {
        val value = if (children == Style.Grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        val extras = Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, value)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            group?.let { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, it) }
        }
        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setArtworkUri(coverTrackId?.let(::artworkUri))
                    .setIsBrowsable(true)
                    .setIsPlayable(playable)
                    .setMediaType(type)
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    /** The track id at the end of a browse id ("track/album:al1/3/<id>") or the id itself. */
    fun trackIdOf(mediaId: String): String = if (mediaId.startsWith(BrowseIds.TRACK)) mediaId.substringAfterLast('/') else mediaId
}
