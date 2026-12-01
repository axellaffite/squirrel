package app.squirrel.ui.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.Pin
import app.squirrel.shared.music.PinKey
import app.squirrel.shared.music.PinKind
import app.squirrel.shared.music.toMusicTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One track of an album or playlist ([itemId]: the playlist item, a track may be in it twice). */
data class CollectionTrack(val track: MusicTrack, val itemId: String? = null)

data class CollectionState(
    val title: String = "",
    /** The album's artist, or who shared the playlist. */
    val subtitle: String? = null,
    val year: Int? = null,
    val coverIds: List<String> = emptyList(),
    val tracks: List<CollectionTrack>? = null,
    val durationMs: Long = 0,
    /** Album: liked by the caller. */
    val favourite: Boolean = false,
    /** The caller's own (false: shared with them, read-only). */
    val mine: Boolean = true,
    val sharedBy: String? = null,
    val offline: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    /** Kept on the phone (with its progress), or null. */
    val pin: Pin? = null,
    /** What the last action said ("Added to Road trip"). */
    val notice: String? = null,
    /** The playlist was deleted: the page closes. */
    val deleted: Boolean = false,
)

/** An album's or a playlist's page: its tracks, play, likes, download for offline, editing. */
class CollectionViewModel(private val deps: MusicDeps, val key: PinKey, title: String) : ViewModel() {
    private val _state = MutableStateFlow(CollectionState(title = title))
    val state: StateFlow<CollectionState> = _state.asStateFlow()
    val actions = TrackActions(deps) { message -> _state.update { it.copy(notice = message) } }

    init {
        viewModelScope.launch {
            deps.store.pinsFlow().catch { }.collect { pins -> _state.update { s -> s.copy(pin = pins.firstOrNull { it.key == key }) } }
        }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { load() }
    }

    suspend fun load() {
        _state.update { it.copy(loading = true) }
        val result = loadMusic { read() }
        when (result) {
            is Loaded.Ok -> _state.update { result.value.copy(pin = it.pin, notice = it.notice, offline = false) }
            Loaded.Offline -> offline()
            is Loaded.Failed -> _state.update { it.copy(loading = false, error = result.message) }
        }
    }

    private suspend fun read(): CollectionState = when (key.kind) {
        PinKind.Album -> deps.repo.album(key.id).let { d ->
            CollectionState(
                title = d.album.title,
                subtitle = d.album.artist,
                year = d.album.year,
                coverIds = listOfNotNull(d.album.coverId),
                tracks = d.tracks.map { CollectionTrack(it.toMusicTrack()) },
                durationMs = d.album.durationMs,
                favourite = d.favourite,
                mine = d.album.mine,
                sharedBy = d.sharedBy?.displayName,
            )
        }
        PinKind.Playlist -> {
            val playlist = deps.repo.playlist(key.id)
            CollectionState(
                title = playlist.name,
                subtitle = playlist.sharedBy?.let { "Shared by ${it.displayName}" },
                coverIds = playlist.coverIds,
                tracks = deps.repo.playlistItems(key.id).map { CollectionTrack(it.track.toMusicTrack(), it.itemId) },
                durationMs = playlist.durationMs,
                mine = playlist.mine,
                sharedBy = playlist.sharedBy?.displayName,
            )
        }
    }

    /** Offline: what the phone keeps of it (nothing when it is not downloaded). */
    private suspend fun offline() {
        val pin = deps.local { pin(key) }
        val tracks = deps.local { tracksOf(key) }
        _state.update { s ->
            s.copy(
                offline = true,
                loading = false,
                error = null,
                title = pin?.title ?: s.title,
                subtitle = pin?.subtitle ?: s.subtitle,
                coverIds = pin?.coverIds ?: s.coverIds,
                tracks = tracks.map { CollectionTrack(it) },
                durationMs = tracks.sumOf { it.durationMs },
                mine = key.kind == PinKind.Album || s.mine,
            )
        }
    }

    fun tracks(): List<MusicTrack> = _state.value.tracks.orEmpty().map { it.track }

    fun play(index: Int = 0, shuffle: Boolean = false) {
        val tracks = tracks()
        if (tracks.isEmpty()) return
        val playlistId = key.id.takeIf { key.kind == PinKind.Playlist }
        deps.player?.play(tracks, index.coerceIn(0, tracks.lastIndex), shuffle, playlistId)
    }

    /** Likes or unlikes the album. The refusal, or null. */
    suspend fun like(on: Boolean): String? {
        val problem = musicAction { deps.repo.likeAlbum(key.id, on) }
        if (problem == null) _state.update { it.copy(favourite = on) }
        return problem
    }

    /** Likes a track of the page. */
    suspend fun likeTrack(id: String, on: Boolean): String? {
        val problem = actions.like(id, on)
        if (problem == null) _state.update { s ->
            s.copy(tracks = s.tracks?.map { if (it.track.id == id) it.copy(track = it.track.copy(favourite = on)) else it })
        }
        return problem
    }

    /** Keeps it on the phone ([wifiOnly]: download on Wi-Fi only); again changes the condition. */
    suspend fun pin(wifiOnly: Boolean) {
        val s = _state.value
        if (s.pin != null) return deps.downloads?.setWifiOnly(key, wifiOnly) ?: Unit
        deps.pin(key, wifiOnly, s.title, s.subtitle, s.coverIds, tracks())
    }

    suspend fun unpin() = deps.unpin(key)

    /** Renames the caller's playlist. The refusal, or null. */
    suspend fun rename(name: String): String? {
        val problem = musicAction {
            val renamed = deps.repo.renamePlaylist(key.id, name.trim())
            _state.update { it.copy(title = renamed.name) }
        }
        return problem
    }

    /** Deletes the caller's playlist (and its download). The refusal, or null. */
    suspend fun delete(): String? {
        val problem = musicAction { deps.repo.deletePlaylist(key.id) }
        if (problem == null) {
            deps.unpin(key)
            _state.update { it.copy(deleted = true) }
        }
        return problem
    }

    /** Takes one item out of the caller's playlist. The refusal, or null. */
    suspend fun remove(itemId: String): String? {
        val problem = musicAction { deps.repo.removeFromPlaylist(key.id, listOf(itemId)) }
        if (problem == null) _state.update { s -> s.copy(tracks = s.tracks?.filterNot { it.itemId == itemId }) }
        return problem
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }
}
