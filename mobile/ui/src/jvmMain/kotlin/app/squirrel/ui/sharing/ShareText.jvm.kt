package app.squirrel.ui.sharing

import androidx.compose.runtime.Composable

/** The JVM target runs the tests only: there is no share sheet. */
@Composable
actual fun rememberShareText(): (String) -> Unit = {}

@Composable
actual fun rememberCopyText(): (String) -> Unit = {}
