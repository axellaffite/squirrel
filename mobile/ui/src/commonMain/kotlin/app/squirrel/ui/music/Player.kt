package app.squirrel.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.squirrel.shared.music.formatDuration
import app.squirrel.theme.Shapes
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.SquirrelTheme
import app.squirrel.theme.Tokens
import app.squirrel.theme.boxShadow
import app.squirrel.theme.components.Button
import app.squirrel.theme.components.ButtonSize
import app.squirrel.theme.components.ButtonVariant
import app.squirrel.theme.components.Icon
import app.squirrel.theme.components.IconButton
import app.squirrel.theme.components.MinTouchTarget
import app.squirrel.theme.components.Sheet
import app.squirrel.theme.popShadow
import app.squirrel.theme.tabular

/**
 * MASTER.md phone player bar (the mini player): a white bar `--player-h` high, `--radius-panel`,
 * `--shadow-pop`, 1 dp `--hair`: cover, title, artist and play/pause. A tap opens Now playing.
 */
@Composable
fun MiniPlayer(playback: Playback, player: MusicPlatform, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val track = playback.current ?: return
    val scheme = SquirrelTheme.scheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(Tokens.playerH)
            .popShadow(Shapes.panel)
            .background(scheme.card, Shapes.panel)
            .border(1.dp, scheme.hair, Shapes.panel)
            .clip(Shapes.panel)
            .clickable(role = Role.Button, onClickLabel = "Open Now playing", onClick = onOpen)
            .padding(horizontal = Tokens.space2),
        horizontalArrangement = Arrangement.spacedBy(Tokens.space3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(track.id.takeIf { track.hasCover }, Modifier.size(Tokens.playerCover).clip(Shapes.control))
        Column(Modifier.weight(1f)) {
            BasicText(track.title, style = SquirrelTheme.type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(track.artist, style = SquirrelTheme.type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PlayButton(playback.playing, track.title, Tokens.playButton, player::toggle)
    }
}

/** The screen's main action: an `--accent` circle with an `--on-accent` play or pause icon. */
@Composable
fun PlayButton(playing: Boolean, title: String, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val scheme = SquirrelTheme.scheme
    Box(
        modifier = Modifier
            .size(maxOf(size, MinTouchTarget))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (playing) "Pause $title" else "Play $title" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(size).boxShadow(scheme.shadowCard, Shapes.circle).background(scheme.accent, Shapes.circle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) SquirrelIcon.Pause else SquirrelIcon.Play, contentDescription = null, tint = scheme.onAccent)
        }
    }
}

/**
 * MASTER.md "Seek bar": a 4 dp `--track` pill with an `--accent` fill and a 12 dp white knob, the
 * times either side (tabular). Tap or drag to seek; assistive tech sets the position directly.
 */
@Composable
fun SeekBar(positionMs: Long, durationMs: Long, title: String, onSeek: (Long) -> Unit) {
    val scheme = SquirrelTheme.scheme
    var width by remember { mutableStateOf(0) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val fraction = dragging ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val density = LocalDensity.current
    fun at(x: Float) = if (width > 0) (x / width).coerceIn(0f, 1f) else 0f
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.space1)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MinTouchTarget)
                .onSizeChanged { width = it.width }
                .semantics {
                    contentDescription = "Position in $title"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { value ->
                        onSeek((value * durationMs).toLong())
                        true
                    }
                }
                .pointerInput(durationMs) { detectTapGestures { onSeek((at(it.x) * durationMs).toLong()) } }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = at(it.x) },
                        onDragEnd = {
                            dragging?.let { onSeek((it * durationMs).toLong()) }
                            dragging = null
                        },
                        onDragCancel = { dragging = null },
                    ) { change, _ -> dragging = at(change.position.x) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(Tokens.seekH).background(scheme.track, Shapes.pill))
            Box(Modifier.fillMaxWidth(fraction).height(Tokens.seekH).background(scheme.accent, Shapes.pill))
            val knobX = with(density) { (fraction * width).toDp() } - Tokens.seekKnob / 2
            Box(
                Modifier.offset(x = knobX).size(Tokens.seekKnob)
                    .boxShadow(scheme.shadowKnob, Shapes.circle)
                    .background(scheme.card, Shapes.circle),
            )
        }
        Row {
            BasicText(formatDuration(((dragging?.let { it * durationMs })?.toLong()) ?: positionMs), style = SquirrelTheme.type.caption.tabular(), modifier = Modifier.weight(1f))
            BasicText(formatDuration(durationMs), style = SquirrelTheme.type.caption.tabular())
        }
    }
}

/** MASTER.md "Now playing": the cover, title, artist, the seek bar, transport, and the queue. */
@Composable
fun NowPlayingSheet(playback: Playback, player: MusicPlatform, onClose: () -> Unit) {
    val track = playback.current ?: return onClose()
    val scheme = SquirrelTheme.scheme
    Sheet("Now playing", onDismiss = onClose) {
        Cover(track.id.takeIf { track.hasCover }, Modifier.fillMaxWidth().aspectRatio(Tokens.musicCoverRatio).clip(Shapes.card), preview = true)
        BasicText(track.title, style = SquirrelTheme.type.sectionTitle.copy(fontWeight = Tokens.weightStrong), maxLines = 2, overflow = TextOverflow.Ellipsis)
        BasicText("${track.artist} · ${track.album}", style = SquirrelTheme.type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        SeekBar(playback.positionMs, playback.durationMs.takeIf { it > 0 } ?: track.durationMs, track.title, player::seekTo)
        playback.error?.let { BasicText(it, style = SquirrelTheme.type.caption.copy(color = scheme.danger)) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            ToggleIcon(SquirrelIcon.Shuffle, if (playback.shuffle) "Shuffle off" else "Shuffle on", playback.shuffle) { player.setShuffle(!playback.shuffle) }
            IconButton(SquirrelIcon.SkipBack, label = "Previous track", onClick = player::previous)
            PlayButton(playback.playing, track.title, Tokens.playButtonLg, player::toggle)
            IconButton(SquirrelIcon.SkipForward, label = "Next track", onClick = player::next)
            val next = RepeatMode.entries[(playback.repeat.ordinal + 1) % RepeatMode.entries.size]
            ToggleIcon(
                if (playback.repeat == RepeatMode.One) SquirrelIcon.Repeat1 else SquirrelIcon.Repeat,
                "Repeat ${next.name.lowercase()}",
                playback.repeat != RepeatMode.Off,
            ) { player.setRepeat(next) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText("Queue", style = SquirrelTheme.type.cardTitle, modifier = Modifier.weight(1f))
            Button("Clear queue", onClick = { player.clearQueue(); onClose() }, variant = ButtonVariant.Quiet, size = ButtonSize.Sm)
        }
        val from = (playback.index - QUEUE_BEFORE).coerceAtLeast(0)
        playback.queue.drop(from).take(QUEUE_SHOWN).forEachIndexed { offset, item ->
            val i = from + offset
            TrackItem(item, i + 1, i == playback.index, onPlay = { player.skipTo(i) }, onMore = null)
        }
    }
}

/** Queue rows shown before the current track and in all (a long queue stays light). */
private const val QUEUE_BEFORE = 5
private const val QUEUE_SHOWN = 100

/** A quiet icon button whose active state is an `--accent` icon (shuffle, repeat). */
@Composable
private fun ToggleIcon(icon: SquirrelIcon, label: String, active: Boolean, onClick: () -> Unit) {
    val scheme = SquirrelTheme.scheme
    Box(
        Modifier.size(MinTouchTarget).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) scheme.accent else scheme.inkMuted)
    }
}
