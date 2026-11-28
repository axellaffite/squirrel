package app.squirrel.ui.sharing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.squirrel.ui.ios.topViewController
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIPasteboard

@Composable
actual fun rememberShareText(): (String) -> Unit = remember {
    { text ->
        topViewController()?.presentViewController(UIActivityViewController(listOf(text), null), animated = true, completion = null)
    }
}

@Composable
actual fun rememberCopyText(): (String) -> Unit = remember { { text -> UIPasteboard.generalPasteboard.string = text } }
