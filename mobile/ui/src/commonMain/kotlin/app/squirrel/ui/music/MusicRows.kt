package app.squirrel.ui.music

import app.squirrel.api.models.ArtistDto
import app.squirrel.api.models.MusicAlbumDto
import app.squirrel.api.models.PlaylistDto
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.Pin
import app.squirrel.shared.music.formatDuration
import io.github.axellaffite.lsdo.Doc
import kotlinx.serialization.Serializable

/** The rows LS-DO shows for the music screens. */
@Serializable
data class AlbumRow(
    @Doc("What music_nav open_album takes") val id: String,
    val title: String,
    val artist: String,
    val year: Int? = null,
    @Doc("In your own library (false: shared with you, read-only)") val mine: Boolean = true,
)

@Serializable
data class ArtistRow(@Doc("What music_nav open_artist takes") val id: String, val name: String, val albums: Long, val tracks: Long)

@Serializable
data class TrackRow(
    @Doc("The track (file node) id: what play_track and the track actions take") val id: String,
    val title: String,
    val artist: String,
    val album: String,
    @Doc("m:ss") val duration: String,
    val favourite: Boolean = false,
    @Doc("The track playing now") val playing: Boolean = false,
    @Doc("A playlist item id (remove takes it); null outside playlists") val itemId: String? = null,
)

@Serializable
data class PlaylistRow(
    @Doc("What music_nav open_playlist takes") val id: String,
    val name: String,
    val tracks: Long,
    @Doc("Yours (false: shared with you, read-only)") val mine: Boolean = true,
    @Doc("Who shared it, when not yours") val sharedBy: String? = null,
)

@Serializable
data class PinRow(
    @Doc("album or playlist") val kind: String,
    val id: String,
    val title: String,
    @Doc("Tracks on the phone") val done: Int,
    @Doc("Tracks it keeps") val tracks: Int,
    @Doc("Downloads only on Wi-Fi") val wifiOnly: Boolean,
)

fun MusicAlbumDto.row() = AlbumRow(id, title, artist, year, mine)

fun ArtistDto.row() = ArtistRow(id, name, albumCount, trackCount)

fun PlaylistDto.row() = PlaylistRow(id, name, trackCount, mine, sharedBy?.displayName)

fun MusicTrack.row(playingId: String?, itemId: String? = null) =
    TrackRow(id, title, artist, album, formatDuration(durationMs), favourite, id == playingId, itemId)

fun Pin.row() = PinRow(key.kind.value, key.id, title, done, tracks, wifiOnly)

/** "12 tracks · 48 min" under an album or playlist title. */
fun tracksSummary(count: Long, durationMs: Long): String {
    val minutes = (durationMs + MINUTE / 2) / MINUTE
    val tracks = if (count == 1L) "1 track" else "$count tracks"
    return if (durationMs > 0) "$tracks · $minutes min" else tracks
}

private const val MINUTE = 60_000L
