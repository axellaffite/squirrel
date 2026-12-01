package app.squirrel.ui.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.PinKind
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
import app.squirrel.theme.components.IconButton
import app.squirrel.theme.components.Loading
import app.squirrel.theme.components.RowPlace
import app.squirrel.theme.tabular
import app.squirrel.ui.photos.RailClearance
import app.squirrel.ui.shell.ActionsSheet
import app.squirrel.ui.shell.NameSheet
import app.squirrel.ui.shell.PageHeader
import app.squirrel.ui.shell.SheetAction
import app.squirrel.ui.shell.SystemBack
import kotlinx.coroutines.launch

/** An album's or a playlist's page (MASTER.md Music): cover, play and shuffle, download, tracks. */
@Composable
fun CollectionPage(
    vm: CollectionViewModel,
    playingId: String?,
    onBack: () -> Unit,
    onAlbum: (MusicTrack) -> Unit,
    onArtist: (MusicTrack) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val album = vm.key.kind == PinKind.Album
    val own = !album && state.mine && !state.offline
    var menu by remember { mutableStateOf<MusicTrack?>(null) }
    var editing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SystemBack(onBack = onBack)
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }
    Column(Modifier.fillMaxSize()) {
        PageHeader(state.title, onBack = onBack, backLabel = "Back to music", actions = {
            if (album && !state.offline) {
                IconButton(SquirrelIcon.Heart, label = if (state.favourite) "Unlike ${state.title}" else "Like ${state.title}", onClick = {
                    scope.launch { vm.like(!state.favourite) }
                })
            }
            if (own) IconButton(SquirrelIcon.More, label = "Actions for ${state.title}", onClick = { editing = true })
        })
        LazyColumn(
            contentPadding = PaddingValues(bottom = RailClearance),
        ) {
            item(key = "head") { Head(vm, state, album) }
            val tracks = state.tracks
            when {
                tracks == null && state.loading -> item(key = "loading") { Loading() }
                tracks.isNullOrEmpty() && !state.loading -> item(key = "empty") {
                    EmptyState(SquirrelIcon.ListMusic, if (state.offline) "Not downloaded" else "No tracks", if (state.offline) OFFLINE_TEXT else "Add tracks from an album or a search.")
                }
                else -> itemsIndexed(tracks.orEmpty(), key = { i, t -> t.itemId ?: "${t.track.id}-$i" }) { i, t ->
                    TrackItem(
                        t.track,
                        number = if (album) t.track.trackNo ?: (i + 1) else i + 1,
                        playing = t.track.id == playingId,
                        onPlay = { vm.play(i) },
                        onMore = { menu = t.track },
                        place = RowPlace.of(i, tracks.orEmpty().size),
                    )
                }
            }
        }
    }
    TrackSheets(
        open = menu,
        actions = vm.actions,
        online = !state.offline,
        onClose = { menu = null },
        onLike = { track, on -> vm.likeTrack(track.id, on) },
        onAlbum = if (album) null else onAlbum,
        onArtist = onArtist,
        extra = { track ->
            val item = state.tracks.orEmpty().firstOrNull { it.track.id == track.id }?.itemId
            if (own && item != null) listOf(SheetAction("Remove from playlist", SquirrelIcon.Trash, "Remove ${track.title} from ${state.title}", danger = true) {
                scope.launch { vm.remove(item) }
            }) else emptyList()
        },
    )
    if (editing) {
        ActionsSheet(state.title, listOf(
            SheetAction("Rename", SquirrelIcon.Pencil, "Rename ${state.title}") { renaming = true },
            SheetAction("Delete playlist", SquirrelIcon.Trash, "Delete ${state.title}", danger = true) { scope.launch { vm.delete() } },
        ), onClose = { editing = false })
    }
    if (renaming) {
        NameSheet("Rename playlist", "Rename", initial = state.title, validate = ::playlistNameProblem, onSubmit = vm::rename, onClose = { renaming = false })
    }
}

@Composable
private fun Head(vm: CollectionViewModel, state: CollectionState, album: Boolean) {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(bottom = Tokens.space3), verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
        val cover = Modifier.fillMaxWidth(COVER_SHARE).aspectRatio(Tokens.musicCoverRatio).clip(Shapes.card)
        if (album) Cover(state.coverIds.firstOrNull(), cover, preview = true) else Mosaic(state.coverIds, cover)
        val line = listOfNotNull(state.subtitle, state.year?.toString(), tracksSummary(state.tracks?.size?.toLong() ?: 0, state.durationMs))
        BasicText(line.joinToString(" · "), style = SquirrelTheme.type.caption.tabular())
        if (state.offline) Alert(OFFLINE_TEXT, actions = { Button("Try again", onClick = vm::refresh, variant = ButtonVariant.Quiet, size = ButtonSize.Sm) })
        state.error?.let { Alert(it, tone = AlertTone.Error, actions = { Button("Try again", onClick = vm::refresh, variant = ButtonVariant.Quiet, size = ButtonSize.Sm) }) }
        state.notice?.let { Alert(it, tone = AlertTone.Success) }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.space2), verticalAlignment = Alignment.CenterVertically) {
            val playable = !state.tracks.isNullOrEmpty() && vm.actions.canPlay
            Button("Play", onClick = { vm.play() }, enabled = playable, size = ButtonSize.Sm, icon = SquirrelIcon.Play)
            Button("Shuffle", onClick = { vm.play(0, shuffle = true) }, enabled = playable, variant = ButtonVariant.Secondary, size = ButtonSize.Sm, icon = SquirrelIcon.Shuffle)
        }
        DownloadControl(
            state.title,
            state.pin,
            canPin = !state.offline && !state.tracks.isNullOrEmpty(),
            onPin = { wifi -> vm.pin(wifi) },
            onUnpin = { vm.unpin() },
        )
    }
}

/** The page's cover takes this share of the width, so the first tracks show under it. */
private const val COVER_SHARE = 0.6f
