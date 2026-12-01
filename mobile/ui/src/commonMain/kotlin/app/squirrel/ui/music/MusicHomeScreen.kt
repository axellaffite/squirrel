package app.squirrel.ui.music

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.MutableStateFlow
import app.squirrel.ui.files.UploadsViewModel
import app.squirrel.ui.files.UploadRows
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.Pin
import app.squirrel.shared.music.PinKind
import app.squirrel.shared.music.toMusicTrack
import app.squirrel.shared.sync.formatCount
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.SquirrelTheme
import app.squirrel.theme.Tokens
import app.squirrel.theme.components.Alert
import app.squirrel.theme.components.AlertTone
import app.squirrel.theme.components.Button
import app.squirrel.theme.components.ButtonSize
import app.squirrel.theme.components.ButtonVariant
import app.squirrel.theme.components.EmptyState
import app.squirrel.theme.components.Loading
import app.squirrel.theme.components.PullToRefresh
import app.squirrel.theme.components.RowPlace
import app.squirrel.theme.tabular
import app.squirrel.ui.photos.RailClearance

/** Where the music pages go from a row or tile. */
class MusicOpen(
    val album: (id: String, title: String) -> Unit,
    val artist: (id: String, name: String) -> Unit,
    val playlist: (id: String, name: String) -> Unit,
) {
    fun pin(pin: Pin) = if (pin.key.kind == PinKind.Album) album(pin.key.id, pin.title) else playlist(pin.key.id, pin.title)
    fun trackAlbum(track: MusicTrack) = album(track.albumId, track.album)
    fun trackArtist(track: MusicTrack) = artist(track.artistId, track.artist)
}

fun pinTiles(pins: List<Pin>, open: MusicOpen) = pins.map { pin ->
    Tile("pin-${pin.key.kind.value}-${pin.key.id}", pin.title, downloadText(pin), pin.coverIds) { open.pin(pin) }
}

/**
 * MASTER.md "Music home": rows of album tiles that scroll sideways (Recently played, Recently
 * added, Favourites, Shared with you), then Playlists and what is downloaded. Offline: the
 * downloads only, labelled.
 */
@Composable
fun MusicHome(vm: MusicHomeViewModel, playingId: String?, open: MusicOpen, uploads: UploadsViewModel?) {
    val state by vm.state.collectAsStateWithLifecycle()
    val folder = state.overview?.uploadFolderId
    val queued by (uploads?.items ?: remember { MutableStateFlow(emptyList()) }).collectAsStateWithLifecycle()
    val adding = queued.filter { it.parentId == folder }
    // Each file that reaches the Music folder: reload until the server has read it.
    LaunchedEffect(uploads, folder) {
        if (uploads != null && folder != null) uploads.finished.filter { it == folder }.collect { vm.refreshUntilRead() }
    }
    var menu by remember { mutableStateOf<MusicTrack?>(null) }
    val actions = remember(vm) { vm.trackActions }
    val o = state.overview.takeUnless { state.offline }
    PullToRefresh(state.loading, vm::refresh) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Tokens.space5), contentPadding = PaddingValues(bottom = RailClearance)) {
            state.notice?.let { notice ->
                item(key = "notice") {
                    Alert(notice, actions = { Button("Dismiss", onClick = { vm.tell(null) }, variant = ButtonVariant.Quiet, size = ButtonSize.Sm) })
                }
            }
            if (adding.isNotEmpty()) item(key = "adding") {
                Column(verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
                    UploadRows(adding) { key -> uploads?.dismiss(key) }
                }
            }
            if (state.offline) item(key = "offline") {
                Alert(OFFLINE_TEXT, actions = { Button("Try again", onClick = vm::refresh, variant = ButtonVariant.Quiet, size = ButtonSize.Sm) })
            }
            state.error?.let { error -> item(key = "error") { Alert(error, tone = AlertTone.Error, actions = { Button("Try again", onClick = vm::refresh, variant = ButtonVariant.Quiet, size = ButtonSize.Sm) }) } }
            if (o == null && !state.offline && state.loading) item(key = "loading") { Loading() }
            if (o != null && o.counts.pending > 0) item(key = "pending") {
                BasicText("${formatCount(o.counts.pending)} ${if (o.counts.pending == 1L) "track" else "tracks"} being added", style = SquirrelTheme.type.caption.tabular())
            }
            if (state.empty) item(key = "empty") {
                EmptyState(SquirrelIcon.Music, "Your music", "Add MP3, FLAC or other audio files with the + button, or from the web. Albums and artists come from their tags.")
            }
            if (o != null) {
                item(key = "played") { TileRow("Recently played", o.recentlyPlayed.map { it.tile(open) }) }
                item(key = "added") { TileRow("Recently added", o.recentlyAdded.map { it.tile(open) }) }
                item(key = "favourites") { TileRow("Favourites", o.favouriteAlbums.map { it.tile(open) }) }
                item(key = "shared") {
                    TileRow("Shared with you", o.shared.mapNotNull { s ->
                        s.album?.let { Tile("sa-${it.id}", it.title, "From ${s.sharedBy.displayName}", listOfNotNull(it.coverId)) { open.album(it.id, it.title) } }
                            ?: s.playlist?.let { Tile("sp-${it.id}", it.name, "From ${s.sharedBy.displayName}", it.coverIds) { open.playlist(it.id, it.name) } }
                    })
                }
                item(key = "playlists") {
                    TileRow("Playlists", o.playlists.map { Tile("pl-${it.id}", it.name, tracksSummary(it.trackCount, it.durationMs), it.coverIds) { open.playlist(it.id, it.name) } })
                }
            }
            item(key = "downloaded") { TileRow("Downloaded", pinTiles(state.pins, open)) }
            val tracks = if (state.offline) state.downloaded else o?.favouriteTracks.orEmpty().map { it.toMusicTrack() }
            if (tracks.isNotEmpty()) item(key = "tracks-title") {
                BasicText(if (state.offline) "Downloaded tracks" else "Liked tracks", style = SquirrelTheme.type.cardTitle)
            }
            itemsIndexed(tracks, key = { _, t -> "t-${t.id}" }) { i, track ->
                TrackItem(track, i + 1, track.id == playingId, onPlay = { vm.playTrack(track.id) }, onMore = { menu = track }, place = RowPlace.of(i, tracks.size))
            }
        }
    }
    TrackSheets(
        open = menu,
        actions = actions,
        online = !state.offline,
        onClose = { menu = null },
        onLike = { track, on -> actions.like(track.id, on).also { if (it == null) vm.refresh() } },
        onAlbum = open::trackAlbum,
        onArtist = open::trackArtist,
    )
}

private fun app.squirrel.api.models.MusicAlbumDto.tile(open: MusicOpen) =
    Tile("al-$id", title, artist, listOfNotNull(coverId)) { open.album(id, title) }
