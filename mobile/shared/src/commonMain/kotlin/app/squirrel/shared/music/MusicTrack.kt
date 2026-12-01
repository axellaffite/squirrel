package app.squirrel.shared.music

import app.squirrel.api.models.TrackDto
import app.squirrel.shared.db.Music_download

/**
 * One track as the phone plays and keeps it: what the server's `TrackDto` says, less what
 * changes often (likes). [id] is the file's node id; [contentVersion] the cache key of its bytes.
 */
data class MusicTrack(
    val id: String,
    val contentVersion: String,
    val title: String,
    val artist: String,
    val artistId: String,
    val album: String,
    val albumId: String,
    val albumArtist: String,
    val durationMs: Long,
    val size: Long = 0,
    val trackNo: Int? = null,
    val discNo: Int? = null,
    val hasCover: Boolean = false,
    val mime: String? = null,
    /** In the caller's own library (not a shared album's or playlist's). */
    val mine: Boolean = true,
    val favourite: Boolean = false,
)

fun TrackDto.toMusicTrack(): MusicTrack = MusicTrack(
    id = id,
    contentVersion = contentVersion,
    title = title,
    artist = artist,
    artistId = artistId,
    album = album,
    albumId = albumId,
    albumArtist = albumArtist,
    durationMs = durationMs,
    size = propertySize,
    trackNo = trackNo,
    discNo = discNo,
    hasCover = hasCover,
    mime = mime,
    mine = mine,
    favourite = favourite,
)

internal fun Music_download.toMusicTrack(): MusicTrack = MusicTrack(
    id = node_id,
    contentVersion = content_version,
    title = title,
    artist = artist,
    artistId = artist_id,
    album = album,
    albumId = album_id,
    albumArtist = album_artist,
    durationMs = duration_ms,
    size = size,
    trackNo = track_no?.toInt(),
    discNo = disc_no?.toInt(),
    hasCover = has_cover != 0L,
    mime = mime,
    mine = mine != 0L,
)

/** "3:07", "1:02:03": a duration as the track rows print it (tabular). */
fun formatDuration(ms: Long): String {
    val total = (ms.coerceAtLeast(0) + MS_ROUND) / MS_PER_SECOND
    val hours = total / SECONDS_PER_HOUR
    val minutes = (total % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val seconds = total % SECONDS_PER_MINUTE
    val ss = seconds.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$ss" else "$minutes:$ss"
}

private const val MS_PER_SECOND = 1000L
private const val MS_ROUND = 500L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L
