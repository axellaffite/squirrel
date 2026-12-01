package app.squirrel.ui.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.squirrel.api.models.ArtistDto
import app.squirrel.api.models.MusicAlbumDto
import app.squirrel.api.models.PlaylistDto
import app.squirrel.shared.music.MusicSort
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.Pin
import app.squirrel.shared.music.PinKind
import app.squirrel.shared.music.toMusicTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The full lists of the library, the tabs under the Music title. */
enum class LibrarySection(val label: String) { Albums("Albums"), Artists("Artists"), Tracks("Tracks"), Playlists("Playlists") }

data class LibraryState(
    val sort: MusicSort = MusicSort.Title,
    val albums: List<MusicAlbumDto> = emptyList(),
    val artists: List<ArtistDto> = emptyList(),
    val tracks: List<MusicTrack> = emptyList(),
    val playlists: List<PlaylistDto> = emptyList(),
    /** Offline: the albums and playlists kept on the phone. */
    val pins: List<Pin> = emptyList(),
    /** The next page's cursor; null at the end. */
    val cursor: String? = null,
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val offline: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
)

/** One section's list: paged albums, artists and tracks, every playlist; downloads offline. */
class LibraryViewModel(private val deps: MusicDeps, val section: LibrarySection) : ViewModel() {
    private val _state = MutableStateFlow(LibraryState(sort = if (section == LibrarySection.Albums) MusicSort.Recent else MusicSort.Title))
    val state: StateFlow<LibraryState> = _state.asStateFlow()
    val actions = TrackActions(deps) { message -> _state.update { it.copy(notice = message) } }

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { load(reset = true) }
    }

    fun more() {
        viewModelScope.launch { load(reset = false) }
    }

    fun sortBy(sort: MusicSort) {
        _state.update { it.copy(sort = sort) }
        refresh()
    }

    /** Reads the first page ([reset]) or the next one; does nothing at the end of the list. */
    suspend fun load(reset: Boolean) {
        val s = _state.value
        if (s.loading || (!reset && s.cursor == null)) return
        _state.update { it.copy(loading = true) }
        val cursor = if (reset) null else s.cursor
        val result = loadMusic { page(s.sort, cursor) }
        _state.update { now ->
            when (result) {
                is Loaded.Ok -> merge(now, result.value, reset).copy(loading = false, loaded = true, offline = false, error = null)
                Loaded.Offline -> now.copy(loading = false, loaded = true, offline = true)
                is Loaded.Failed -> now.copy(loading = false, error = result.message)
            }
        }
        if (result == Loaded.Offline) offline()
    }

    private suspend fun page(sort: MusicSort, cursor: String?): LibraryState = when (section) {
        LibrarySection.Albums -> deps.repo.albums(sort, cursor).let { LibraryState(albums = it.items, cursor = it.nextCursor) }
        LibrarySection.Artists -> deps.repo.artists(cursor).let { LibraryState(artists = it.items, cursor = it.nextCursor) }
        LibrarySection.Tracks -> deps.repo.tracks(sort, cursor).let { p -> LibraryState(tracks = p.items.map { it.toMusicTrack() }, cursor = p.nextCursor) }
        LibrarySection.Playlists -> LibraryState(playlists = deps.repo.playlists())
    }

    private fun merge(now: LibraryState, page: LibraryState, reset: Boolean) = if (reset) {
        now.copy(albums = page.albums, artists = page.artists, tracks = page.tracks, playlists = page.playlists, cursor = page.cursor)
    } else {
        now.copy(
            albums = now.albums + page.albums,
            artists = now.artists + page.artists,
            tracks = now.tracks + page.tracks,
            playlists = page.playlists.ifEmpty { now.playlists },
            cursor = page.cursor,
        )
    }

    private suspend fun offline() {
        val pins = deps.local { pins() }
        val tracks = deps.local { downloadedTracks() }
        _state.update { s ->
            s.copy(
                pins = pins.filter { pin -> pin.key.kind == if (section == LibrarySection.Playlists) PinKind.Playlist else PinKind.Album },
                tracks = if (section == LibrarySection.Tracks) tracks else s.tracks,
                cursor = null,
            )
        }
    }

    /** Plays the tracks list from [id]; false when it is not listed. */
    fun playTrack(id: String): Boolean {
        val tracks = _state.value.tracks
        val index = tracks.indexOfFirst { it.id == id }
        if (index < 0) return false
        deps.player?.play(tracks, index)
        return true
    }

    /** A new playlist (Playlists section). The refusal, or null. */
    suspend fun createPlaylist(name: String): String? {
        val problem = musicAction { deps.repo.createPlaylist(name.trim()) }
        if (problem == null) load(reset = true)
        return problem
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }
}
