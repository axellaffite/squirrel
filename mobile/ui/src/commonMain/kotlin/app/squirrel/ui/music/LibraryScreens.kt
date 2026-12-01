package app.squirrel.ui.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.squirrel.theme.Shapes
import app.squirrel.theme.components.RowTile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squirrel.shared.music.MusicSort
import app.squirrel.shared.music.MusicTrack
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.Tokens
import app.squirrel.theme.components.Alert
import app.squirrel.theme.components.AlertTone
import app.squirrel.theme.components.Button
import app.squirrel.theme.components.ButtonSize
import app.squirrel.theme.components.ButtonVariant
import app.squirrel.theme.components.EmptyState
import app.squirrel.theme.components.ListRow
import app.squirrel.theme.components.Loading
import app.squirrel.theme.components.PullToRefresh
import app.squirrel.theme.components.RowPlace
import app.squirrel.theme.components.SegmentedControl
import app.squirrel.ui.photos.RailClearance
import app.squirrel.ui.shell.NameSheet

/** Rows before the end at which the next page loads. */
private const val PREFETCH = 8

/** One full list of the library: albums and playlists as tile grids, artists and tracks as rows. */
@Composable
fun LibraryList(vm: LibraryViewModel, playingId: String?, open: MusicOpen) {
    val state by vm.state.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf<MusicTrack?>(null) }
    var naming by remember { mutableStateOf(false) }
    val full = GridItemSpan(Int.MAX_VALUE)
    PullToRefresh(state.loading, vm::refresh) {
        LazyVerticalGrid(
            columns = if (vm.section == LibrarySection.Albums || vm.section == LibrarySection.Playlists) GridCells.Adaptive(Tokens.musicTileMin) else GridCells.Fixed(1),
            horizontalArrangement = Arrangement.spacedBy(Tokens.space3),
            verticalArrangement = Arrangement.spacedBy(if (vm.section == LibrarySection.Albums || vm.section == LibrarySection.Playlists) Tokens.space4 else 0.dp),
            contentPadding = PaddingValues(bottom = RailClearance),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "head", span = { full }) { LibraryHead(vm, state, onNew = { naming = true }) }
            if (state.offline) offlineItems(vm, state, playingId, open, onMore = { menu = it }) else onlineItems(vm, state, playingId, open, onMore = { menu = it })
        }
    }
    TrackSheets(
        open = menu,
        actions = vm.actions,
        online = !state.offline,
        onClose = { menu = null },
        onLike = { track, on -> vm.actions.like(track.id, on) },
        onAlbum = open::trackAlbum,
        onArtist = open::trackArtist,
    )
    if (naming) NameSheet("New playlist", "Create playlist", validate = ::playlistNameProblem, onSubmit = vm::createPlaylist, onClose = { naming = false })
}

@Composable
private fun LibraryHead(vm: LibraryViewModel, state: LibraryState, onNew: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
        state.error?.let { Alert(it, tone = AlertTone.Error, actions = { Button("Try again", onClick = vm::refresh, variant = ButtonVariant.Quiet, size = ButtonSize.Sm) }) }
        state.notice?.let { Alert(it, tone = AlertTone.Success) }
        if (state.offline) Alert(OFFLINE_TEXT, actions = { Button("Try again", onClick = vm::refresh, variant = ButtonVariant.Quiet, size = ButtonSize.Sm) })
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.space2)) {
            if (!state.offline && (vm.section == LibrarySection.Albums || vm.section == LibrarySection.Tracks)) {
                SegmentedControl(listOf("Recent", "A to Z"), if (state.sort == MusicSort.Recent) 0 else 1, onSelect = {
                    vm.sortBy(if (it == 0) MusicSort.Recent else MusicSort.Title)
                })
            }
            if (!state.offline && vm.section == LibrarySection.Playlists) {
                Button("New playlist", onClick = onNew, variant = ButtonVariant.Secondary, size = ButtonSize.Sm, icon = SquirrelIcon.Plus)
            }
        }
        if (!state.loaded && state.loading) Loading()
    }
}

private fun LazyGridScope.onlineItems(vm: LibraryViewModel, state: LibraryState, playingId: String?, open: MusicOpen, onMore: (MusicTrack) -> Unit) {
    val next = { i: Int, size: Int -> if (i >= size - PREFETCH && state.cursor != null) vm.more() }
    when (vm.section) {
        LibrarySection.Albums -> itemsIndexed(state.albums, key = { _, a -> a.id }) { i, album ->
            LaunchedEffect(i) { next(i, state.albums.size) }
            MusicTile(album.title, album.artist, onClick = { open.album(album.id, album.title) }) { Cover(album.coverId, it) }
        }
        LibrarySection.Playlists -> itemsIndexed(state.playlists, key = { _, p -> p.id }) { _, playlist ->
            MusicTile(playlist.name, playlist.sharedBy?.let { "From ${it.displayName}" } ?: tracksSummary(playlist.trackCount, playlist.durationMs), onClick = {
                open.playlist(playlist.id, playlist.name)
            }) { Mosaic(playlist.coverIds, it) }
        }
        LibrarySection.Artists -> itemsIndexed(state.artists, key = { _, a -> a.id }) { i, artist ->
            LaunchedEffect(i) { next(i, state.artists.size) }
            ListRow(
                artist.name,
                meta = "${artist.albumCount} ${if (artist.albumCount == 1L) "album" else "albums"} · ${artist.trackCount} tracks",
                leading = { Cover(artist.coverId, Modifier.size(RowTile).clip(Shapes.circle)) },
                onClick = { open.artist(artist.id, artist.name) },
                place = RowPlace.of(i, state.artists.size),
            )
        }
        LibrarySection.Tracks -> itemsIndexed(state.tracks, key = { _, t -> t.id }) { i, track ->
            LaunchedEffect(i) { next(i, state.tracks.size) }
            TrackItem(track, i + 1, track.id == playingId, onPlay = { vm.playTrack(track.id) }, onMore = { onMore(track) }, place = RowPlace.of(i, state.tracks.size))
        }
    }
    if (state.loaded && state.albums.isEmpty() && state.artists.isEmpty() && state.tracks.isEmpty() && state.playlists.isEmpty()) {
        item(key = "empty", span = { GridItemSpan(Int.MAX_VALUE) }) {
            EmptyState(SquirrelIcon.Music, "Nothing here yet", if (vm.section == LibrarySection.Playlists) "Make a playlist, then add tracks to it." else "Upload music from the web.")
        }
    }
}

private fun LazyGridScope.offlineItems(
    vm: LibraryViewModel,
    state: LibraryState,
    playingId: String?,
    open: MusicOpen,
    onMore: (MusicTrack) -> Unit,
) {
    when (vm.section) {
        LibrarySection.Albums, LibrarySection.Playlists -> itemsIndexed(state.pins, key = { _, p -> "${p.key.kind}-${p.key.id}" }) { _, pin ->
            MusicTile(pin.title, downloadText(pin), onClick = { open.pin(pin) }) { Mosaic(pin.coverIds, it) }
        }
        LibrarySection.Tracks -> itemsIndexed(state.tracks, key = { _, t -> t.id }) { i, track ->
            TrackItem(track, i + 1, track.id == playingId, onPlay = { vm.playTrack(track.id) }, onMore = { onMore(track) }, place = RowPlace.of(i, state.tracks.size))
        }
        LibrarySection.Artists -> Unit
    }
    if (state.pins.isEmpty() && state.tracks.isEmpty()) item(key = "nothing", span = { GridItemSpan(Int.MAX_VALUE) }) {
        EmptyState(SquirrelIcon.Download, "Nothing downloaded", "Download albums and playlists to listen without a connection.")
    }
}
