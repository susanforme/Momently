package app.momently

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private data class Thumb(val start: Float, val length: Float, val travel: Float, val maxScroll: Double)

private fun Density.thumb(state: ScrollableState, adapter: ScrollbarAdapter, extent: Float): Thumb? {
    if (!state.canScrollBackward && !state.canScrollForward) return null
    val viewport = adapter.viewportSize
    val content = adapter.contentSize
    if (viewport <= 0 || !content.isFinite() || content <= viewport || extent <= 0) return null
    val length = (extent * viewport / content).toFloat().coerceIn(minOf(24.dp.toPx(), extent / 2), extent)
    val travel = extent - length
    if (travel <= 0) return null
    val maxScroll = content - viewport
    val fraction = (adapter.scrollOffset / maxScroll).coerceIn(0.0, 1.0)
    return Thumb((fraction * travel).toFloat(), length, travel, maxScroll)
}

// A modifier keeps the original viewport, lazy item keys, parent data and scroll semantics intact.
@Composable
internal actual fun Modifier.platformScrollbar(state: ScrollableState, vertical: Boolean): Modifier {
    val adapter: ScrollbarAdapter = when (state) {
        is ScrollState -> rememberScrollbarAdapter(state)
        is LazyListState -> rememberScrollbarAdapter(state)
        is LazyGridState -> rememberScrollbarAdapter(state)
        else -> return this
    }
    var hovered by remember(adapter) { mutableStateOf(false) }
    var dragging by remember(adapter) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    return pointerInput(adapter, vertical) {
        coroutineScope {
            val jobs = this
            try {
                awaitPointerEventScope {
                    var grab: Float? = null
                    var paging = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pointer = event.changes.firstOrNull() ?: continue
                        if (pointer.type != PointerType.Mouse) continue
                        val axis = if (vertical) pointer.position.y else pointer.position.x
                        val extent = (if (vertical) size.height else size.width).toFloat()
                        val edge = if (vertical) size.width - pointer.position.x else size.height - pointer.position.y
                        val inside = event.type != PointerEventType.Exit && edge in 0f..10.dp.toPx() && axis in 0f..extent
                        val bar = if (inside || dragging) thumb(state, adapter, extent) else null
                        hovered = inside && bar != null
                        if (pointer.changedToDown() && event.buttons.isPrimaryPressed && hovered && bar != null) {
                            pointer.consume()
                            if (axis in bar.start..(bar.start + bar.length)) {
                                grab = axis - bar.start
                                dragging = true
                            } else {
                                paging = true
                                val page = if (axis < bar.start) -adapter.viewportSize else adapter.viewportSize
                                val target = (adapter.scrollOffset + page).coerceIn(0.0, bar.maxScroll)
                                jobs.launch { adapter.scrollTo(target) }
                            }
                        } else if (dragging || paging) {
                            pointer.consume()
                            if (!pointer.pressed) {
                                grab = null
                                dragging = false
                                paging = false
                            } else if (grab != null && bar != null && event.type == PointerEventType.Move) {
                                val fraction = ((axis - grab) / bar.travel).coerceIn(0f, 1f)
                                jobs.launch { adapter.scrollTo(fraction * bar.maxScroll) }
                            }
                        }
                    }
                }
            } finally {
                dragging = false
                hovered = false
            }
        }
    }.drawWithContent {
        drawContent()
        val bar = thumb(state, adapter, if (vertical) size.height else size.width) ?: return@drawWithContent
        val thickness = if (hovered || dragging) 7.dp.toPx() else 4.dp.toPx()
        val inset = thickness + 2.dp.toPx()
        val ink = when {
            dragging -> colors.primary
            hovered -> colors.onSurfaceVariant.copy(alpha = .78f)
            else -> colors.onSurfaceVariant.copy(alpha = .42f)
        }
        drawRoundRect(ink,
            topLeft = if (vertical) Offset(size.width - inset, bar.start) else Offset(bar.start, size.height - inset),
            size = if (vertical) Size(thickness, bar.length) else Size(bar.length, thickness),
            cornerRadius = CornerRadius(thickness / 2))
    }
}
