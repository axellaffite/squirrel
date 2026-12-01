package app.squirrel.ui.music

import app.squirrel.shared.music.DownloadExecutor
import app.squirrel.shared.music.MusicTrack
import kotlinx.coroutines.flow.StateFlow

/** Repeat off, the whole queue, or the current track. */
enum class RepeatMode { Off, All, One }

/** What the player is doing, as the mini player, Now playing and LS-DO show it. */
data class Playback(
    val queue: List<MusicTrack> = emptyList(),
    /** The current track in [queue]; -1 with an empty queue. */
    val index: Int = -1,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.Off,
    /** The last playback error, in words ("This track can't be played"). */
    val error: String? = null,
) {
    val current: MusicTrack? get() = queue.getOrNull(index)
}

/**
 * The phone's music player (Android: a media3 MediaController on the app's MediaLibraryService, so
 * the app, the notification and the car share one queue). Null where the platform has none (iOS
 * for now): the app then keeps its Backup tab and shows no Music.
 */
interface MusicPlatform {
    val playback: StateFlow<Playback>

    /** Where pinned albums and playlists are downloaded. */
    val downloads: DownloadExecutor

    /**
     * Replaces the queue with [queue] and plays from [start] (shuffled when [shuffle]).
     * [playlistId]: the playlist it comes from, remembered for the car's Home.
     */
    fun play(queue: List<MusicTrack>, start: Int = 0, shuffle: Boolean = false, playlistId: String? = null)

    /** Right after the current track. */
    fun playNext(tracks: List<MusicTrack>)

    /** At the end of the queue. */
    fun addToQueue(tracks: List<MusicTrack>)

    fun toggle()
    fun next()

    /** Back to the start of the track after 3 s, else the previous track. */
    fun previous()
    fun seekTo(positionMs: Long)
    fun skipTo(index: Int)
    fun setShuffle(on: Boolean)
    fun setRepeat(mode: RepeatMode)
    fun clearQueue()

    /** Plays were recorded: send them when the network allows. */
    fun flushPlaysSoon()

    /** Signed out: stop, empty the queue, delete the stream cache, downloads and covers. */
    suspend fun forget()
}
