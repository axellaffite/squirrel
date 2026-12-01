package app.squirrel.ui.backup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squirrel.shared.sync.BackupStatus
import app.squirrel.shared.sync.MediaAccess
import app.squirrel.shared.sync.SyncState
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.SquirrelTheme
import app.squirrel.theme.Tokens
import app.squirrel.theme.components.Icon
import app.squirrel.theme.components.MinTouchTarget
import app.squirrel.theme.tabular
import app.squirrel.ui.AppGraph
import app.squirrel.ui.shell.AppTab
import app.squirrel.ui.shell.LocalSelectTab

/**
 * Pure: the one line Photos shows about backup once Backup left the bottom bar ("Everything is
 * backed up", "Backing up · 1 204 left", "Backup paused: waiting for Wi-Fi").
 */
fun backupLine(status: BackupStatus): String {
    val state = status.state
    return when {
        status.access == MediaAccess.None -> "Backup needs access to your photos"
        state is SyncState.Paused -> "Backup paused: ${pauseText(state.reason).replaceFirstChar { it.lowercase() }}"
        state is SyncState.Error -> errorText(state.reason)
        state is SyncState.Uploading || state is SyncState.Hashing || state is SyncState.Scanning || state is SyncState.Checking ->
            "Backing up · ${status.leftLabel()}"
        state == SyncState.WaitingForNetwork -> "Backup waiting for your Squirrel"
        status.failed > 0 -> "${status.leftLabel()} · ${status.failed} failed"
        else -> status.leftLabel()
    }
}

/** The backup status line under the Photos title; a tap opens Backup. */
@Composable
fun BackupLine(graph: AppGraph) {
    val flow = remember(graph) { graph.backupStatus() }
    val status by flow.collectAsStateWithLifecycle(BackupStatus())
    val select = LocalSelectTab.current
    Row(
        modifier = Modifier
            .heightIn(min = MinTouchTarget)
            .clickable(role = Role.Button, onClickLabel = "Open Backup") { select(AppTab.Backup) },
        horizontalArrangement = Arrangement.spacedBy(Tokens.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(SquirrelIcon.Upload, contentDescription = null, tint = SquirrelTheme.scheme.inkMuted, size = Tokens.iconSm)
        BasicText(backupLine(status), style = SquirrelTheme.type.caption.tabular(), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
