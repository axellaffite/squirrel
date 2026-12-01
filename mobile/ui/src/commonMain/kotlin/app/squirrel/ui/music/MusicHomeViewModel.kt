package app.squirrel.ui.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.squirrel.api.models.MusicOverview
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.Pin
import app.squirrel.shared.music.toMusicTrack
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MusicHomeState(
    val overview: MusicOverview? = null,
    /** The server could not be reached: only [downloaded] and [pins] show. */
    val offline: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    /** Albums and playlists kept on the phone, with their progress. */
    val pins: List<Pin> = emptyList(),
    /** Every downloaded track (shown offline). */
    val downloaded: List<MusicTrack> = emptyList(),
    /** What adding music told the listener (files that are not audio, no connection). */
    val notice: String? = null,
) {
    val empty: Boolean get() = overview?.counts?.let { it.tracks == 0L && it.pending == 0L } == true && overview.shared.isEmpty()
}

/** The Music tab's home: the rows of `GET /api/music`, or what is downloaded when offline. */
class MusicHomeViewModel(private val deps: MusicDeps) : ViewModel() {
    private val _state = MutableStateFlow(MusicHomeState())
    val state: StateFlow<MusicHomeState> = _state.asStateFlow()

    /** The liked tracks' actions; "plays next" needs no notice here (the mini player shows the queue). */
    val trackActions = TrackActions(deps) { }

    init {
        viewModelScope.launch {
            deps.store.pinsFlow().catch { }.collect { pins -> _state.update { it.copy(pins = pins) } }
        }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { load() }
    }

    private var watching: Job? = null

    /**
     * New music is on its way: the home is reloaded every [READ_POLL_MS] while the server still
     * reads uploaded files, for [READ_POLL_TIMES] rounds at most.
     */
    fun refreshUntilRead() {
        watching?.cancel()
        watching = viewModelScope.launch {
            repeat(READ_POLL_TIMES) {
                load()
                val pending = _state.value.overview?.counts?.pending ?: 0
                if (pending == 0L || _state.value.offline) return@launch
                delay(READ_POLL_MS)
            }
        }
    }

    /** Where music is uploaded (the hidden Music folder); null when the server is not reachable. */
    suspend fun uploadFolder(): String? {
        _state.value.overview?.let { return it.uploadFolderId }
        load()
        return _state.value.overview?.uploadFolderId
    }

    fun tell(notice: String?) = _state.update { it.copy(notice = notice) }

    suspend fun load() {
        _state.update { it.copy(loading = true) }
        when (val result = loadMusic { deps.repo.overview() }) {
            is Loaded.Ok -> _state.update { it.copy(overview = result.value, offline = false, loading = false, error = null) }
            Loaded.Offline -> {
                val tracks = deps.local { downloadedTracks() }
                val pins = deps.local { pins() }
                _state.update { it.copy(offline = true, loading = false, error = null, downloaded = tracks, pins = pins) }
            }
            is Loaded.Failed -> _state.update { it.copy(loading = false, error = result.message) }
        }
    }

    /** The tracks a home row's track list holds (favourites online, downloads offline). */
    fun tracks(): List<MusicTrack> {
        val s = _state.value
        return if (s.offline) s.downloaded else s.overview?.favouriteTracks.orEmpty().map { it.toMusicTrack() }
    }

    /** Plays the home's track list from [id]; false when it is not in it. */
    fun playTrack(id: String): Boolean {
        val tracks = tracks()
        val index = tracks.indexOfFirst { it.id == id }
        if (index < 0) return false
        deps.player?.play(tracks, index)
        return true
    }

    /** A new playlist; its id, or the refusal. */
    suspend fun createPlaylist(name: String): Result<String> {
        var id: String? = null
        val problem = musicAction { id = deps.repo.createPlaylist(name.trim()).id }
        if (problem != null) return Result.failure(IllegalStateException(problem))
        load()
        return Result.success(checkNotNull(id))
    }
}

private const val READ_POLL_MS = 3_000L
private const val READ_POLL_TIMES = 20
