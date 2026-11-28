package app.squirrel.ui.sharing

import androidx.compose.runtime.Composable

/** Hands a text (a link) to the system's share sheet, to send it with another app. */
@Composable
expect fun rememberShareText(): (String) -> Unit

/** Puts a text (a link) on the system clipboard. */
@Composable
expect fun rememberCopyText(): (String) -> Unit
