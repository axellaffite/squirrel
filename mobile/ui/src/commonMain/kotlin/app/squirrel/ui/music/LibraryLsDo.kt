package app.squirrel.ui.music

import app.squirrel.shared.music.MusicSort
import io.github.axellaffite.lsdo.Doc
import io.github.axellaffite.lsdo.LsDoScreen
import io.github.axellaffite.lsdo.lsdoSpec
import io.github.axellaffite.lsdo.mapState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class SortChoice {
    @SerialName("title") Title,
    @SerialName("recent") Recent,
}

@Serializable
data class LibraryView(
    @Doc("albums, artists, tracks or playlists") val section: String,
    @Doc("title, or recent (newest added first); albums and tracks only") val sort: SortChoice,
    val albums: List<AlbumRow> = emptyList(),
    val artists: List<ArtistRow> = emptyList(),
    val tracks: List<TrackRow> = emptyList(),
    val playlists: List<PlaylistRow> = emptyList(),
    @Doc("Offline: the albums or playlists downloaded to this phone") val downloaded: List<PinRow> = emptyList(),
    @Doc("More to load (more)") val hasMore: Boolean = false,
    val offline: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

@Serializable
sealed interface LibraryIntent {
    @Serializable @SerialName("refresh") @Doc("Reload from the start")
    data object Refresh : LibraryIntent

    @Serializable @SerialName("more") @Doc("Load the next page, as scrolling to the end does")
    data object More : LibraryIntent

    @Serializable @SerialName("sort") @Doc("Albums and tracks: by title or most recently added")
    data class Sort(val by: SortChoice) : LibraryIntent

    @Serializable @SerialName("play_track") @Doc("Tracks: play from this track, the list after it")
    data class PlayTrack(val id: String) : LibraryIntent

    @Serializable @SerialName("new_playlist") @Doc("Playlists: create an empty playlist")
    data class NewPlaylist(val name: String) : LibraryIntent
}

internal fun libraryView(section: LibrarySection, s: LibraryState, playingId: String?) = LibraryView(
    section = section.name.lowercase(),
    sort = if (s.sort == MusicSort.Recent) SortChoice.Recent else SortChoice.Title,
    albums = s.albums.map { it.row() },
    artists = s.artists.map { it.row() },
    tracks = s.tracks.map { it.row(playingId) },
    playlists = s.playlists.map { it.row() },
    downloaded = if (s.offline) s.pins.map { it.row() } else emptyList(),
    hasMore = s.cursor != null,
    offline = s.offline,
    loading = s.loading,
    error = s.error,
)

/** A full list of the library as an LS-DO screen ("music_library"). */
class LibraryLsDo(private val vm: LibraryViewModel, private val playingId: () -> String? = { null }) : LsDoScreen<LibraryView, LibraryIntent> {
    override val lsdo = lsdoSpec<LibraryView, LibraryIntent>()
    override val state: StateFlow<LibraryView> = vm.state.mapState { libraryView(vm.section, it, playingId()) }

    override suspend fun perform(intent: LibraryIntent): String? = when (intent) {
        LibraryIntent.Refresh -> null.also { vm.load(reset = true) }
        LibraryIntent.More -> if (vm.state.value.cursor == null) "Everything is loaded." else null.also { vm.load(reset = false) }
        is LibraryIntent.Sort -> {
            vm.sortBy(if (intent.by == SortChoice.Recent) MusicSort.Recent else MusicSort.Title)
            vm.load(reset = true)
            null
        }
        is LibraryIntent.PlayTrack -> if (vm.playTrack(intent.id)) null else "\"${intent.id}\" is not listed."
        is LibraryIntent.NewPlaylist -> playlistNameProblem(intent.name) ?: vm.createPlaylist(intent.name)
    }

    override fun availableIntents(state: LibraryView): Set<String> = buildSet {
        add("refresh")
        if (state.hasMore) add("more")
        if (vm.section == LibrarySection.Albums || vm.section == LibrarySection.Tracks) add("sort")
        if (state.tracks.isNotEmpty()) add("play_track")
        if (vm.section == LibrarySection.Playlists && !state.offline) add("new_playlist")
    }

    override fun isBusy(state: LibraryView): Boolean = state.loading
}
