package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager

/** Return to the same item even if favourite, score or history edits reordered the grid. */
internal class ShelfReturnFocus {
    private var target by mutableStateOf<String?>(null)

    private var fromKeyboard = false

    fun returnTo(id: String?, keyboard: Boolean = false) {
        fromKeyboard = keyboard
        target = id
    }

    @Composable
    fun item(id: String): Modifier {
        val focus = remember(id) { FocusRequester() }
        if (target == id) LaunchedEffect(id) {
            focus.requestFocus()
            target = null
        }
        return Modifier.focusRequester(focus)
    }

    @Composable
    fun Fallback(
        search: FocusRequester, searchable: Boolean,
        request: () -> Unit = { search.requestFocus() }, visible: (String) -> Boolean,
    ) {
        val id = target ?: return
        if (visible(id)) return
        val input = LocalInputModeManager.current
        LaunchedEffect(id) {
            // An edit can exclude this item from the current filter. Never open the IME on touch dismissal.
            if (searchable && (fromKeyboard || input.inputMode == InputMode.Keyboard)) {
                // Wait for the detail overlay to release its focus restrictions on the shelf.
                withFrameNanos { }
                if (target == id) request()
            }
            target = null
        }
    }
}
