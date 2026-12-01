package app.squirrel.ui.music

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.squirrel.api.models.PlaylistDto
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.formatDuration
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.SquirrelTheme
import app.squirrel.theme.components.Alert
import app.squirrel.theme.components.AlertTone
import app.squirrel.theme.components.Icon
import app.squirrel.theme.components.IconButton
import app.squirrel.theme.components.ListRow
import app.squirrel.theme.components.Loading
import app.squirrel.theme.components.RowGroup
import app.squirrel.theme.components.RowPlace
import app.squirrel.theme.components.RowTile
import app.squirrel.theme.tabular
import app.squirrel.ui.shell.ActionsSheet
import app.squirrel.ui.shell.NameSheet
import app.squirrel.ui.shell.SheetAction
import app.squirrel.theme.components.Sheet
import kotlinx.coroutines.launch

/**
 * MASTER.md "Track rows" on the phone: number (or the playing glyph), title 500 with the artist
 * under it, duration, and the quiet `more` button. The playing row's number turns into the
 * `--accent` 3-bar glyph. A tap plays it.
 */
@Composable
fun TrackItem(
    track: MusicTrack,
    number: Int?,
    playing: Boolean,
    onPlay: () -> Unit,
    onMore: (() -> Unit)?,
    place: RowPlace? = null,
) {
    val scheme = SquirrelTheme.scheme
    ListRow(
        name = track.title,
        meta = "${track.artist} · ${formatDuration(track.durationMs)}",
        onClick = onPlay,
        place = place,
        modifier = Modifier.semantics { contentDescription = "Play ${track.title} by ${track.artist}${if (playing) ", playing" else ""}" },
        leading = {
            Box(Modifier.size(RowTile), contentAlignment = Alignment.Center) {
                if (playing) {
                    Icon(SquirrelIcon.Playing, contentDescription = null, tint = scheme.accent)
                } else {
                    BasicText(number?.toString().orEmpty(), style = SquirrelTheme.type.caption.tabular())
                }
            }
        },
        trailing = onMore?.let { more -> { IconButton(SquirrelIcon.More, label = "Actions for ${track.title}", onClick = more) } },
    )
}

/** What a page adds to a track's actions sheet (a playlist's "Remove from playlist"). */
typealias ExtraActions = (MusicTrack) -> List<SheetAction>

/**
 * A track's actions sheet and the sheets it opens (choose a playlist, name a new one). Every page
 * with track rows keeps one: [open] the track whose `more` was tapped, null when none.
 */
@Composable
fun TrackSheets(
    open: MusicTrack?,
    actions: TrackActions,
    online: Boolean,
    onClose: () -> Unit,
    onLike: suspend (MusicTrack, Boolean) -> String?,
    onAlbum: ((MusicTrack) -> Unit)?,
    onArtist: ((MusicTrack) -> Unit)?,
    extra: ExtraActions = { emptyList() },
) {
    var picking by remember { mutableStateOf<MusicTrack?>(null) }
    var naming by remember { mutableStateOf<MusicTrack?>(null) }
    val scope = rememberCoroutineScope()
    open?.let { track ->
        val list = buildList {
            if (actions.canPlay) {
                add(SheetAction("Play next", SquirrelIcon.ListMusic, "Play ${track.title} next") { actions.playNext(track) })
                add(SheetAction("Add to queue", SquirrelIcon.ListPlus, "Add ${track.title} to the queue") { actions.addToQueue(track) })
            }
            if (online) {
                add(SheetAction("Add to playlist", SquirrelIcon.Plus, "Add ${track.title} to a playlist") { picking = track })
                val liked = track.favourite
                add(SheetAction(if (liked) "Unlike" else "Like", SquirrelIcon.Heart, "${if (liked) "Unlike" else "Like"} ${track.title}") {
                    scope.launch { onLike(track, !liked) }
                })
            }
            onAlbum?.let { go -> add(SheetAction("Go to album", SquirrelIcon.Library, "Go to the album ${track.album}") { go(track) }) }
            onArtist?.let { go -> add(SheetAction("Go to artist", SquirrelIcon.User, "Go to the artist ${track.artist}") { go(track) }) }
            addAll(extra(track))
        }
        ActionsSheet(track.title, list, onClose)
    }
    picking?.let { track ->
        PlaylistPicker(actions, track, onNew = { picking = null; naming = track }, onClose = { picking = null })
    }
    naming?.let { track ->
        NameSheet("New playlist", "Create and add", validate = ::playlistNameProblem, onSubmit = { name ->
            actions.addToNewPlaylist(listOf(track), name)
        }, onClose = { naming = null })
    }
}

/** "Add to playlist": the caller's own playlists, and a new one. */
@Composable
private fun PlaylistPicker(actions: TrackActions, track: MusicTrack, onNew: () -> Unit, onClose: () -> Unit) {
    var playlists by remember { mutableStateOf<List<PlaylistDto>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(track.id) {
        val loaded = actions.ownPlaylists()
        playlists = loaded
        failed = loaded == null
    }
    Sheet("Add to playlist", onDismiss = onClose) {
        error?.let { Alert(it, tone = AlertTone.Error) }
        when {
            failed -> Alert("Your playlists could not be read. Try again.", tone = AlertTone.Error)
            playlists == null -> Loading()
            else -> RowGroup {
                ListRow(name = "New playlist", icon = SquirrelIcon.Plus, onClick = onNew)
                playlists.orEmpty().forEach { playlist ->
                    ListRow(name = playlist.name, icon = SquirrelIcon.ListMusic, meta = tracksSummary(playlist.trackCount, playlist.durationMs), onClick = {
                        scope.launch {
                            val problem = actions.addToPlaylist(listOf(track), playlist.id, playlist.name)
                            if (problem == null) onClose() else error = problem
                        }
                    })
                }
            }
        }
    }
}
