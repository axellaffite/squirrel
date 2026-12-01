package app.squirrel.ui.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squirrel.shared.music.MusicTrack
import app.squirrel.theme.Shapes
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.SquirrelTheme
import app.squirrel.theme.Tokens
import app.squirrel.theme.components.Alert
import app.squirrel.theme.components.AlertTone
import app.squirrel.theme.components.Button
import app.squirrel.theme.components.ButtonSize
import app.squirrel.theme.components.ButtonVariant
import app.squirrel.theme.components.EmptyState
import app.squirrel.theme.components.ListRow
import app.squirrel.theme.components.Loading
import app.squirrel.theme.components.RowGroup
import app.squirrel.theme.components.RowPlace
import app.squirrel.theme.components.RowTile
import app.squirrel.theme.components.SearchField
import app.squirrel.ui.photos.RailClearance
import app.squirrel.ui.shell.PageHeader
import app.squirrel.ui.shell.SystemBack

/** An artist's page: their albums as a tile grid. */
@Composable
fun ArtistPage(vm: ArtistViewModel, onBack: () -> Unit, open: MusicOpen) {
    val state by vm.state.collectAsStateWithLifecycle()
    SystemBack(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        PageHeader(state.name, onBack = onBack, backLabel = "Back to music")
        LazyVerticalGrid(
            columns = GridCells.Adaptive(Tokens.musicTileMin),
            horizontalArrangement = Arrangement.spacedBy(Tokens.space3),
            verticalArrangement = Arrangement.spacedBy(Tokens.space4),
            contentPadding = PaddingValues(bottom = RailClearance),
        ) {
            if (state.offline) item(span = { GridItemSpan(maxLineSpan) }) { Alert(OFFLINE_TEXT, actions = { Button("Try again", onClick = vm::refresh, variant = ButtonVariant.Quiet, size = ButtonSize.Sm) }) }
            state.error?.let { item(span = { GridItemSpan(maxLineSpan) }) { Alert(it, tone = AlertTone.Error) } }
            if (state.detail == null && state.loading) item(span = { GridItemSpan(maxLineSpan) }) { Loading() }
            items(state.detail?.albums.orEmpty(), key = { it.id }) { album ->
                MusicTile(album.title, album.year?.toString() ?: tracksSummary(album.trackCount, album.durationMs), onClick = { open.album(album.id, album.title) }) {
                    Cover(album.coverId, it)
                }
            }
        }
    }
}

/** Music search: the field, then artists, albums and tracks found (downloads only offline). */
@Composable
fun MusicSearchPage(vm: MusicSearchViewModel, playingId: String?, onBack: () -> Unit, open: MusicOpen) {
    val state by vm.state.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf<MusicTrack?>(null) }
    SystemBack(onBack = onBack)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
        PageHeader("Search music", onBack = onBack, backLabel = "Back to music")
        SearchField(state.query, vm::type, label = "Search artists, albums and tracks", autofocus = true)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Tokens.space3), contentPadding = PaddingValues(bottom = RailClearance)) {
            if (state.offline) item(key = "offline") { Alert(OFFLINE_TEXT) }
            state.error?.let { item(key = "error") { Alert(it, tone = AlertTone.Error) } }
            state.notice?.let { item(key = "notice") { Alert(it, tone = AlertTone.Success) } }
            if (state.loading) item(key = "loading") { Loading() }
            val nothing = state.searched != null && state.artists.isEmpty() && state.albums.isEmpty() && state.tracks.isEmpty()
            if (nothing && !state.loading) item(key = "none") { EmptyState(SquirrelIcon.Search, "Nothing found", "No artist, album or track matches \"${state.searched}\".") }
            if (state.artists.isNotEmpty()) item(key = "artists") {
                Group("Artists") {
                    RowGroup {
                        state.artists.forEach { artist ->
                            ListRow(artist.name, meta = "${artist.albumCount} albums", leading = { Cover(artist.coverId, Modifier.size(RowTile).clip(Shapes.circle)) }, onClick = {
                                open.artist(artist.id, artist.name)
                            })
                        }
                    }
                }
            }
            if (state.albums.isNotEmpty()) item(key = "albums") {
                Group("Albums") {
                    RowGroup {
                        state.albums.forEach { album ->
                            ListRow(album.title, meta = album.artist, leading = { Cover(album.coverId, Modifier.size(RowTile).clip(Shapes.control)) }, onClick = {
                                open.album(album.id, album.title)
                            })
                        }
                    }
                }
            }
            if (state.tracks.isNotEmpty()) item(key = "tracks-title") { BasicText("Tracks", style = SquirrelTheme.type.cardTitle) }
            itemsIndexed(state.tracks, key = { _, t -> "t-${t.id}" }) { i, track ->
                TrackItem(track, null, track.id == playingId, onPlay = { vm.playTrack(track.id) }, onMore = { menu = track }, place = RowPlace.of(i, state.tracks.size))
            }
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
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
        BasicText(title, style = SquirrelTheme.type.cardTitle)
        content()
    }
}
