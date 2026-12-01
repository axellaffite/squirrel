package app.squirrel.ui.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import app.squirrel.shared.music.Pin
import app.squirrel.shared.sync.formatBytes
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.SquirrelTheme
import app.squirrel.theme.Tokens
import app.squirrel.theme.components.Button
import app.squirrel.theme.components.ButtonSize
import app.squirrel.theme.components.ButtonVariant
import app.squirrel.theme.components.Progress
import app.squirrel.theme.components.Sheet
import app.squirrel.theme.components.Toggle
import app.squirrel.theme.tabular
import kotlinx.coroutines.launch

/** "Downloaded", "Downloading 3 of 12 · 41 MB of 120 MB", "Waiting to download". */
fun downloadText(pin: Pin): String = when {
    pin.complete -> "Downloaded · ${formatBytes(pin.size)}"
    pin.tracks == 0 -> "Waiting to download"
    else -> "Downloading ${pin.done} of ${pin.tracks} · ${formatBytes(pin.bytes)} of ${formatBytes(pin.size)}" +
        if (pin.wifiOnly) " · Wi-Fi only" else ""
}

/**
 * Keeping an album or playlist on the phone: a "Download" button that asks Wi-Fi only or not;
 * once pinned, its progress and a sheet to change the network or remove the download.
 */
@Composable
fun DownloadControl(title: String, pin: Pin?, canPin: Boolean, onPin: suspend (Boolean) -> Unit, onUnpin: suspend () -> Unit) {
    var sheet by remember { mutableStateOf(false) }
    if (pin == null) {
        if (canPin) Button("Download", onClick = { sheet = true }, variant = ButtonVariant.Secondary, size = ButtonSize.Sm, icon = SquirrelIcon.Download)
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.space1)) {
            BasicText(downloadText(pin), style = SquirrelTheme.type.caption.tabular())
            if (!pin.complete && pin.size > 0) Progress(pin.bytes.toFloat() / pin.size, label = "Download of $title")
            Button("Download settings", onClick = { sheet = true }, variant = ButtonVariant.Quiet, size = ButtonSize.Sm, icon = SquirrelIcon.Download)
        }
    }
    if (sheet) DownloadSheet(title, pin, onPin, onUnpin, onClose = { sheet = false })
}

@Composable
private fun DownloadSheet(title: String, pin: Pin?, onPin: suspend (Boolean) -> Unit, onUnpin: suspend () -> Unit, onClose: () -> Unit) {
    var wifiOnly by remember { mutableStateOf(pin?.wifiOnly ?: true) }
    val scope = rememberCoroutineScope()
    Sheet(if (pin == null) "Download $title" else "Downloaded on this phone", onDismiss = onClose) {
        BasicText("Downloaded music plays without a connection: in a tunnel, abroad, or with your VPN off.", style = SquirrelTheme.type.body)
        Toggle(
            "Only on Wi-Fi",
            checked = wifiOnly,
            onCheckedChange = { on ->
                wifiOnly = on
                if (pin != null) scope.launch { onPin(on) }
            },
            description = "Originals are large: FLAC albums are hundreds of MB.",
        )
        if (pin == null) {
            Button("Download", onClick = { scope.launch { onPin(wifiOnly) }; onClose() }, full = true, icon = SquirrelIcon.Download)
        } else {
            Button("Remove download", onClick = { scope.launch { onUnpin() }; onClose() }, variant = ButtonVariant.Danger, full = true, icon = SquirrelIcon.Trash)
        }
    }
}
