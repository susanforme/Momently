package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Rectangle
import java.awt.Toolkit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

private const val WindowKey = "window.layout"
private const val NormalWidth = 1160
private const val NormalHeight = 760

internal data class WindowLayout(
    val x: Int, val y: Int, val width: Int, val height: Int, val maximized: Boolean,
) {
    fun encode() = "$x,$y,$width,$height,$maximized"

    fun update(state: WindowState): WindowLayout {
        if (state.isMinimized || state.placement == WindowPlacement.Fullscreen) return this
        if (state.placement == WindowPlacement.Maximized) return copy(maximized = true)
        if (!state.position.isSpecified) return this
        val width = state.size.width.value
        val height = state.size.height.value
        if (!width.isFinite() || !height.isFinite() || width < 320 || height < 440) return this
        return WindowLayout(state.position.x.value.roundToInt(), state.position.y.value.roundToInt(),
            width.roundToInt(), height.roundToInt(), false)
    }
}

internal fun restoreLayout(value: String?, screens: List<Rectangle>): WindowLayout {
    val parts = value?.split(',').orEmpty()
    val numbers = parts.take(4).mapNotNull { it.toIntOrNull() }
    val maximized = parts.getOrNull(4)?.toBooleanStrictOrNull()
    val saved = if (parts.size == 5 && numbers.size == 4 && maximized != null &&
        numbers[2] in 320..65535 && numbers[3] in 440..65535
    ) WindowLayout(numbers[0], numbers[1], numbers[2], numbers[3], maximized) else null
    val best = saved?.let { last ->
        val old = Rectangle(last.x, last.y, last.width, last.height)
        screens.map { screen ->
            val overlap = screen.intersection(old)
            screen to if (overlap.isEmpty) 0L else overlap.width.toLong() * overlap.height
        }.maxByOrNull { it.second }?.takeIf { it.second > 0 }?.first
    }
    val screen = best ?: screens.first()
    val width = minOf(saved?.width ?: NormalWidth, screen.width)
    val height = minOf(saved?.height ?: NormalHeight, screen.height)
    // Recenter on the primary display if a previous monitor was disconnected.
    val x = if (best == null) screen.x + (screen.width - width) / 2
        else saved.x.coerceIn(screen.x, screen.x + screen.width - width)
    val y = if (best == null) screen.y + (screen.height - height) / 2
        else saved.y.coerceIn(screen.y, screen.y + screen.height - height)
    return WindowLayout(x, y, width, height, saved?.maximized == true)
}

internal fun workArea(bounds: Rectangle, insets: Insets) = Rectangle(
    bounds.x + insets.left, bounds.y + insets.top,
    bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom,
)

internal fun GraphicsConfiguration.workArea(): Rectangle = workArea(bounds, Toolkit.getDefaultToolkit().getScreenInsets(this))

private fun availableScreens(): List<Rectangle> {
    val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
    return (listOf(env.defaultScreenDevice) + env.screenDevices).distinct().map { device ->
        device.defaultConfiguration.workArea()
    }.filter { it.width >= 320 && it.height >= 440 }.ifEmpty { listOf(env.maximumWindowBounds) }
}

@Composable
fun rememberMomentlyWindowState(): WindowState {
    val initial = remember {
        restoreLayout(runCatching { DesktopAppearance.read(WindowKey) }.getOrNull(), availableScreens())
    }
    val state = rememberWindowState(
        placement = if (initial.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = WindowPosition(initial.x.dp, initial.y.dp),
        width = initial.width.dp, height = initial.height.dp,
    )
    // Persist only normal bounds. Minimized, hidden and full-screen are transient states.
    val last = remember { arrayOf(initial) }
    fun save() {
        runCatching { DesktopAppearance.write(WindowKey, last[0].encode()) }
    }
    LaunchedEffect(state) {
        snapshotFlow { last[0].update(state) }.collectLatest {
            last[0] = it
            delay(350)
            save()
        }
    }
    DisposableEffect(state) { onDispose { save() } }
    return state
}
