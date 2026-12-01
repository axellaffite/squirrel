package app.squirrel.ui.music

import app.squirrel.shared.music.toMusicTrack
import io.github.axellaffite.lsdo.Doc
import io.github.axellaffite.lsdo.LsDoScreen
import io.github.axellaffite.lsdo.lsdoSpec
import io.github.axellaffite.lsdo.mapState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SharedMusicRow(
    @Doc("album or playlist") val kind: String,
    @Doc("Its id (music_nav open_album / open_playlist)") val id: String,
    val title: String,
    val sharedBy: String,
)

@Serializable
data class MusicHomeView(
    @Doc("The server is out of reach: only downloaded music shows (downloaded, offlineTracks)") val offline: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    @Doc("Tracks in your library; null until loaded or offline") val tracks: Long? = null,
    @Doc("Files uploaded and still being read") val pending: Long = 0,
    val recentlyPlayed: List<AlbumRow> = emptyList(),
    val recentlyAdded: List<AlbumRow> = emptyList(),
    val favouriteAlbums: List<AlbumRow> = emptyList(),
    @Doc("Liked tracks (play_track plays them)") val favouriteTracks: List<TrackRow> = emptyList(),
    val shared: List<SharedMusicRow> = emptyList(),
    val playlists: List<PlaylistRow> = emptyList(),
    @Doc("Albums and playlists kept on this phone, with their progress") val downloaded: List<PinRow> = emptyList(),
    @Doc("Offline: every downloaded track (play_track plays them)") val offlineTracks: List<TrackRow> = emptyList(),
)

@Serializable
sealed interface MusicHomeIntent {
    @Serializable @SerialName("refresh") @Doc("Reload the home rows; also how to leave offline once the server answers")
    data object Refresh : MusicHomeIntent

    @Serializable @SerialName("play_track") @Doc("Play a liked track (or, offline, a downloaded one), the rest of its list after it")
    data class PlayTrack(val id: String) : MusicHomeIntent

    @Serializable @SerialName("new_playlist") @Doc("Create an empty playlist (1 to 100 characters)")
    data class NewPlaylist(val name: String) : MusicHomeIntent
}

internal fun musicHomeView(state: MusicHomeState, playingId: String?): MusicHomeView {
    val o = state.overview.takeUnless { state.offline }
    return MusicHomeView(
        offline = state.offline,
        loading = state.loading,
        error = state.error,
        tracks = o?.counts?.tracks,
        pending = o?.counts?.pending ?: 0,
        recentlyPlayed = o?.recentlyPlayed.orEmpty().map { it.row() },
        recentlyAdded = o?.recentlyAdded.orEmpty().map { it.row() },
        favouriteAlbums = o?.favouriteAlbums.orEmpty().map { it.row() },
        favouriteTracks = o?.favouriteTracks.orEmpty().map { it.toMusicTrack().row(playingId) },
        shared = o?.shared.orEmpty().mapNotNull { s ->
            s.album?.let { SharedMusicRow("album", it.id, it.title, s.sharedBy.displayName) }
                ?: s.playlist?.let { SharedMusicRow("playlist", it.id, it.name, s.sharedBy.displayName) }
        },
        playlists = o?.playlists.orEmpty().map { it.row() },
        downloaded = state.pins.map { it.row() },
        offlineTracks = if (state.offline) state.downloaded.map { it.row(playingId) } else emptyList(),
    )
}

/** The Music home as an LS-DO screen ("music_home"). */
class MusicHomeLsDo(private val vm: MusicHomeViewModel, private val playingId: () -> String? = { null }) : LsDoScreen<MusicHomeView, MusicHomeIntent> {
    override val lsdo = lsdoSpec<MusicHomeView, MusicHomeIntent>()
    override val state: StateFlow<MusicHomeView> = vm.state.mapState { musicHomeView(it, playingId()) }

    override suspend fun perform(intent: MusicHomeIntent): String? = when (intent) {
        MusicHomeIntent.Refresh -> null.also { vm.load() }
        is MusicHomeIntent.PlayTrack -> if (vm.playTrack(intent.id)) null else "\"${intent.id}\" is not in the liked or downloaded tracks."
        is MusicHomeIntent.NewPlaylist -> playlistNameProblem(intent.name) ?: vm.createPlaylist(intent.name).exceptionOrNull()?.message
    }

    override fun availableIntents(state: MusicHomeView): Set<String> = buildSet {
        add("refresh")
        if (state.favouriteTracks.isNotEmpty() || state.offlineTracks.isNotEmpty()) add("play_track")
        if (!state.offline) add("new_playlist")
    }

    override fun isBusy(state: MusicHomeView): Boolean = state.loading
}
