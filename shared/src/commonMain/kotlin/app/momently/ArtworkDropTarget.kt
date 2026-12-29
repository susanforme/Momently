package app.momently

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

internal fun interface ArtworkDropTarget {
    /** A transient reader is usable only for this preview. Never put a platform path in shared state. */
    @Composable
    fun Area(role: String, enabled: Boolean, receive: (suspend () -> ByteArray) -> Unit)
}

internal val LocalArtworkDropTarget = staticCompositionLocalOf<ArtworkDropTarget?> { null }
