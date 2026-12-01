package app.squirrel.ui.music

import app.squirrel.api.models.PlaylistDto
import app.squirrel.shared.music.MusicTrack

/** What a track row's actions sheet does, for any music page. [notify] tells the page. */
class TrackActions(private val deps: MusicDeps, private val notify: (String) -> Unit) {
    val canPlay: Boolean get() = deps.player != null

    fun playNext(track: MusicTrack) {
        deps.player?.playNext(listOf(track))
        notify("${track.title} plays next.")
    }

    fun addToQueue(track: MusicTrack) {
        deps.player?.addToQueue(listOf(track))
        notify("${track.title} added to the queue.")
    }

    /** Likes or unlikes a track. The refusal, or null. */
    suspend fun like(id: String, on: Boolean): String? = musicAction { deps.repo.likeTrack(id, on) }

    /** The caller's own playlists, to add to (null when they could not be read). */
    suspend fun ownPlaylists(): List<PlaylistDto>? =
        (loadMusic { deps.repo.playlists() } as? Loaded.Ok)?.value?.filter { it.mine }

    /** Adds [tracks] at the end of the caller's playlist. The refusal, or null. */
    suspend fun addToPlaylist(tracks: List<MusicTrack>, playlistId: String, playlistName: String): String? {
        val problem = musicAction { deps.repo.addToPlaylist(playlistId, tracks.map { it.id }) }
        if (problem == null) notify("Added to $playlistName.")
        return problem
    }

    /** A new playlist holding [tracks]. The refusal, or null. */
    suspend fun addToNewPlaylist(tracks: List<MusicTrack>, name: String): String? {
        var created: PlaylistDto? = null
        val problem = musicAction { created = deps.repo.createPlaylist(name.trim()) }
        val playlist = created ?: return problem
        return addToPlaylist(tracks, playlist.id, playlist.name)
    }
}

/** The server's playlist name limit, in characters once trimmed. */
const val PLAYLIST_NAME_MAX = 100

fun playlistNameProblem(name: String): String? {
    val length = name.trim().length
    return when {
        length == 0 -> "Enter a name."
        length > PLAYLIST_NAME_MAX -> "Names have at most $PLAYLIST_NAME_MAX characters."
        else -> null
    }
}
