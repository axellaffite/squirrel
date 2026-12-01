package app.squirrel.ui.photos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squirrel.shared.api.SquirrelApi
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
import app.squirrel.ui.OnForeground
import app.squirrel.ui.PullableColumn

/** Whether the mini player floats above the rail (the music queue is not empty). */
val LocalMiniPlayer = androidx.compose.runtime.compositionLocalOf { false }

/** Bottom space so the last row clears the floating rail, and the mini player above it when shown. */
val RailClearance: androidx.compose.ui.unit.Dp
    @Composable get() = Tokens.railBarH + Tokens.frame * 2 +
        if (LocalMiniPlayer.current) Tokens.playerH + Tokens.space2 else androidx.compose.ui.unit.Dp(0f)

/**
 * The timeline: month headings, justified rows, placeholder rows until each month loads.
 * [header] adds items above the first month (the album strip), scrolling away with it.
 */
@Composable
fun TimelineList(api: SquirrelApi, vm: PhotosViewModel, actions: TileActions, header: LazyListScope.() -> Unit = {}) {
    val state by vm.state.collectAsStateWithLifecycle()
    OnForeground(vm::resumed)
    when {
        state.loadingMonths -> return Loading()
        state.months.isEmpty() && state.error != null -> {
            PullableColumn(state.refreshing, vm::refresh) { ErrorRetry(state.error!!, vm::retry) }
            return
        }
        state.empty -> {
            PullableColumn(state.refreshing, vm::refresh) {
                EmptyState(SquirrelIcon.Images, "No photos yet", "Backed-up photos appear here.")
            }
            return
        }
    }
    PullToRefresh(state.refreshing, vm::refresh) { TimelineBlocks(api, vm, state, actions, header) }
}

@Composable
private fun TimelineBlocks(api: SquirrelApi, vm: PhotosViewModel, state: PhotosState, actions: TileActions, header: LazyListScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value.toInt()
        val layout = remember { TimelineLayout() }
        val blocks = remember(state.months, width) { layout.blocks(state.months, width) }
        val rows = remember(blocks) { blocks.filterIsInstance<TimelineBlock.Row>().associate { it.key to it.tiles } }
        val list = rememberLazyListState()
        val select = rememberDragToSelect(list, actions, order = { state.loaded().map { it.id } }, tilesOf = { rows[it] })
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().then(select),
            verticalArrangement = Arrangement.spacedBy(Tokens.space1),
            contentPadding = PaddingValues(bottom = RailClearance),
        ) {
            header()
            state.error?.let { error -> item(key = "error") { ErrorRetry(error, vm::retry) } }
            items(blocks, key = { it.key }, contentType = { it::class }) { block ->
                when (block) {
                    is TimelineBlock.Header -> {
                        LaunchedEffect(block.month) { vm.ensure(block.month) }
                        MonthHeading(block.label)
                    }
                    is TimelineBlock.Row -> PhotoRow(api, block.height, block.tiles, actions)
                    is TimelineBlock.Placeholder -> {
                        LaunchedEffect(block.month) { vm.ensure(block.month) }
                        PlaceholderRow(block.height)
                    }
                }
            }
        }
    }
}

/** A month's heading in a timeline ("July 2024"). */
@Composable
fun MonthHeading(label: String) {
    BasicText(
        label,
        style = SquirrelTheme.type.cardTitle,
        modifier = Modifier
            .height(Tokens.photoMonthHead)
            .wrapContentHeight(Alignment.Bottom)
            .padding(bottom = Tokens.space2)
            .semantics { heading() },
    )
}

@Composable
fun ErrorRetry(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
        Alert(message, tone = AlertTone.Error) {
            Button("Try again", onClick = onRetry, variant = ButtonVariant.Secondary, size = ButtonSize.Sm)
        }
    }
}

