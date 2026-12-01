package app.squirrel.shared.music

import app.squirrel.api.models.MusicSearchResults

/** What "play X" plays, from the search results for X. */
sealed interface VoiceChoice {
    data class Album(val id: String) : VoiceChoice
    data class Artist(val id: String) : VoiceChoice
    data class Tracks(val tracks: List<MusicTrack>) : VoiceChoice
    data object Nothing : VoiceChoice
}

/** Albums of an artist played for "play <artist>", in title order. */
private const val ARTIST_ALBUMS = 5

private fun String.norm(): String = trim().lowercase()

/**
 * Pure: an album or artist named exactly as said wins (album first: "play Discovery"), then the
 * tracks found (one named exactly first), then the first album or artist found.
 */
fun chooseForQuery(query: String, results: MusicSearchResults): VoiceChoice {
    val q = query.norm()
    results.albums.firstOrNull { it.title.norm() == q }?.let { return VoiceChoice.Album(it.id) }
    results.artists.firstOrNull { it.name.norm() == q }?.let { return VoiceChoice.Artist(it.id) }
    if (results.tracks.isNotEmpty()) {
        val tracks = results.tracks.map { it.toMusicTrack() }
        val exact = tracks.filter { it.title.norm() == q }
        return VoiceChoice.Tracks(exact + (tracks - exact.toSet()))
    }
    results.albums.firstOrNull()?.let { return VoiceChoice.Album(it.id) }
    results.artists.firstOrNull()?.let { return VoiceChoice.Artist(it.id) }
    return VoiceChoice.Nothing
}

/** The tracks to play for a spoken [query], through `/api/music/search`. */
suspend fun MusicRepository.tracksForQuery(query: String): List<MusicTrack> {
    if (query.isBlank()) return overview().favouriteTracks.map { it.toMusicTrack() }
    return when (val choice = chooseForQuery(query, search(query))) {
        is VoiceChoice.Album -> album(choice.id).tracks.map { it.toMusicTrack() }
        is VoiceChoice.Artist -> artist(choice.id).albums.take(ARTIST_ALBUMS).flatMap { album(it.id).tracks }.map { it.toMusicTrack() }
        is VoiceChoice.Tracks -> choice.tracks
        VoiceChoice.Nothing -> emptyList()
    }
}

/**
 * Offline: the downloaded tracks matching [query] (title, artist or album containing it; an
 * exact album or artist name first), or every downloaded one for an empty query.
 */
fun matchDownloaded(query: String, downloaded: List<MusicTrack>): List<MusicTrack> {
    val q = query.norm()
    if (q.isEmpty()) return downloaded
    val exact = downloaded.filter { it.album.norm() == q || it.artist.norm() == q || it.albumArtist.norm() == q }
    if (exact.isNotEmpty()) return exact
    return downloaded.filter { t -> listOf(t.title, t.artist, t.album, t.albumArtist).any { q in it.norm() } }
}
