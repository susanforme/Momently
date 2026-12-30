package app.momently

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester

// Local queries may contain titles and private notes. Keep them out of platform saved state.
internal fun interface ShelfSearchFocus {
    fun requestFocus()
}

internal class ShelfSession {
    private val shelves = mutableMapOf<String, ShelfBrowsing>()
    fun shelf(key: String) = shelves.getOrPut(key) { ShelfBrowsing() }
    var focus: ShelfSearchFocus? = null
}

internal val LocalShelfSession = compositionLocalOf<ShelfSession?> { null }

@Composable
internal fun rememberShelfBrowsing(key: String): ShelfBrowsing {
    val session = LocalShelfSession.current
    return remember(session, key) { session?.shelf(key) ?: ShelfBrowsing() }
}

@Composable
internal fun ShelfSearchTarget(
    requester: FocusRequester, enabled: Boolean, request: () -> Unit = { requester.requestFocus() },
) {
    val session = LocalShelfSession.current ?: return
    val latest by rememberUpdatedState(request)
    if (enabled) DisposableEffect(session, requester) {
        val target = ShelfSearchFocus { latest() }
        session.focus = target
        onDispose { if (session.focus === target) session.focus = null }
    }
}

internal enum class ShelfFacet { Status, Favorite, Rating, Platform }

internal class ShelfFilter<T>(
    val label: String,
    val facet: ShelfFacet = ShelfFacet.Status,
    val accepts: (T) -> Boolean,
)

internal class ShelfBrowsing {
    val field = TextFieldState()
    var order by mutableIntStateOf(0)
    // Index zero is the toolbar's "All" action. Other indices identify stable, localized options.
    var selected by mutableStateOf(emptySet<Int>())
        private set

    fun reset() {
        field.clearText()
        selected = emptySet()
    }

    fun toggle(index: Int, options: List<ShelfFilter<*>>) {
        selected = when {
            index == 0 -> emptySet()
            index in selected -> selected - index
            else -> selected.filterTo(mutableSetOf()) { options[it - 1].facet != options[index - 1].facet } + index
        }
    }
}

internal fun <T> List<T>.byRating(highest: Boolean, rating: (T) -> Int?): List<T> =
    sortedBy { item -> rating(item)?.let { if (highest) -it else it } ?: Int.MAX_VALUE }
