package app.momently

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal actual fun Modifier.platformScrollbar(state: ScrollableState, vertical: Boolean): Modifier = this
