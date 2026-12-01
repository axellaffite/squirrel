package app.squirrel.ui.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.squirrel.api.models.ArtistDetail
import app.squirrel.api.models.ArtistDto
import app.squirrel.api.models.MusicAlbumDto
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.matchDownloaded
import app.squirrel.shared.music.toMusicTrack
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The server searches from three characters on. */
const val MUSIC_SEARCH_MIN = 3
private const val DEBOUNCE_MS = 300L

data class MusicSearchState(
    val query: String = "",
    val artists: List<ArtistDto> = emptyList(),
    val albums: List<MusicAlbumDto> = emptyList(),
    val tracks: List<MusicTrack> = emptyList(),
    /** The query the results are for (null: nothing searched yet). */
    val searched: String? = null,
    val loading: Boolean = false,
    val offline: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
)

/** Music search (`/api/music/search`), grouped; offline it searches the downloads. */
class MusicSearchViewModel(private val deps: MusicDeps) : ViewModel() {
    private val _state = MutableStateFlow(MusicSearchState())
    val state: StateFlow<MusicSearchState> = _state.asStateFlow()
    val actions = TrackActions(deps) { message -> _state.update { it.copy(notice = message) } }
    private var pending: Job? = null

    /** As typed: searches after a short pause. */
    fun type(query: String) {
        _state.update { it.copy(query = query) }
        pending?.cancel()
        pending = viewModelScope.launch {
            delay(DEBOUNCE_MS)
            search(query)
        }
    }

    suspend fun search(query: String) {
        _state.update { it.copy(query = query) }
        val q = query.trim()
        if (q.length < MUSIC_SEARCH_MIN) {
            _state.update { it.copy(artists = emptyList(), albums = emptyList(), tracks = emptyList(), searched = null, error = null) }
            return
        }
        _state.update { it.copy(loading = true) }
        when (val result = loadMusic { deps.repo.search(q) }) {
            is Loaded.Ok -> _state.update {
                it.copy(
                    artists = result.value.artists,
                    albums = result.value.albums,
                    tracks = result.value.tracks.map { t -> t.toMusicTrack() },
                    searched = q,
                    loading = false,
                    offline = false,
                    error = null,
                )
            }
            Loaded.Offline -> {
                val found = matchDownloaded(q, deps.local { downloadedTracks() })
                _state.update { it.copy(artists = emptyList(), albums = emptyList(), tracks = found, searched = q, loading = false, offline = true) }
            }
            is Loaded.Failed -> _state.update { it.copy(loading = false, error = result.message) }
        }
    }

    /** Plays the tracks found from [id]; false when it is not among them. */
    fun playTrack(id: String): Boolean {
        val tracks = _state.value.tracks
        val index = tracks.indexOfFirst { it.id == id }
        if (index < 0) return false
        deps.player?.play(tracks, index)
        return true
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }
}

data class ArtistState(val name: String, val detail: ArtistDetail? = null, val loading: Boolean = false, val offline: Boolean = false, val error: String? = null)

/** An artist's page: their albums. */
class ArtistViewModel(private val deps: MusicDeps, val id: String, name: String) : ViewModel() {
    private val _state = MutableStateFlow(ArtistState(name))
    val state: StateFlow<ArtistState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { load() }
    }

    suspend fun load() {
        _state.update { it.copy(loading = true) }
        val result = loadMusic { deps.repo.artist(id) }
        _state.update {
            when (result) {
                is Loaded.Ok -> it.copy(name = result.value.artist.name, detail = result.value, loading = false, offline = false, error = null)
                Loaded.Offline -> it.copy(loading = false, offline = true)
                is Loaded.Failed -> it.copy(loading = false, error = result.message)
            }
        }
    }
}
