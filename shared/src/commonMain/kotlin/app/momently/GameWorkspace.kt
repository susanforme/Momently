package app.momently

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

private class GameTool(val back: () -> Unit, val content: @Composable () -> Unit)
private class GamePages {
    val origin = FocusRequester()
    var focusedLauncher: FocusRequester? = null
    var returnTarget: FocusRequester? = null
    var restoreFocus = false
    var active by mutableStateOf<GameTool?>(null)
}
private val LocalGamePages = staticCompositionLocalOf<GamePages?> { null }
private object ToolBack : NavigationEventInfo()

/** An enclosing scroll group can restore itself instead of its nested keyboard launcher. */
@Composable
internal fun Modifier.gameToolLauncher(): Modifier {
    val pages = LocalGamePages.current ?: return this
    val requester = remember { FocusRequester() }
    DisposableEffect(pages, requester) {
        onDispose {
            if (pages.focusedLauncher === requester) pages.focusedLauncher = null
            if (pages.returnTarget === requester) pages.returnTarget = null
        }
    }
    return focusRequester(requester).onFocusChanged {
        if (it.isFocused) pages.focusedLauncher = requester
        else if (pages.focusedLauncher === requester) pages.focusedLauncher = null
    }
}

/** Show the tool beside the rail without losing the opener's filters, scroll position or editors. */
@Composable
internal fun GameWorkspace(content: @Composable () -> Unit) {
    val pages = remember { GamePages() }
    val tool = pages.active
    val guard = if (tool == null) Modifier else Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalGamePages provides pages) {
            Box(Modifier.fillMaxSize().focusRequester(pages.origin).focusGroup().then(guard).behindPage(tool != null)) { content() }
        }
        if (tool == null && pages.restoreFocus) LaunchedEffect(pages) {
            withFrameNanos { }
            if (pages.active == null) {
                pages.returnTarget?.requestFocus() ?: pages.origin.restoreFocusedChild()
                pages.returnTarget = null
                pages.restoreFocus = false
            }
        }
        if (tool != null) key(tool) {
            // A gallery opened from an archive already has a shell back owner.
            val overlay = LocalShelfOverlay.current
            val nested = remember { overlay?.close != null }
            if (!nested) ShelfDetail(tool.back, blocksRail = false)
            if (LocalNavigationEventDispatcherOwner.current != null) {
                NavigationBackHandler(rememberNavigationEventState(ToolBack), onBackCompleted = tool.back)
            }
            val focus = remember { FocusRequester() }
            // Empty space also participates in hit testing. Never target the shelf underneath.
            Box(Modifier.fillMaxSize().pointerInput(Unit) {}.onPreviewKeyEvent {
                if (it.key != Key.Escape) false else {
                    if (it.type == KeyEventType.KeyDown) tool.back()
                    true
                }
            }.focusRequester(focus).focusGroup()) { tool.content() }
            LaunchedEffect(focus) { focus.focusAfterLayout() }
        }
    }
}

@Composable
internal fun GameToolPage(
    back: () -> Unit, blocked: Boolean, embedded: Boolean = true, content: @Composable () -> Unit,
) {
    val host = LocalGamePages.current
    if (!embedded || host == null || LocalShellCompact.current) {
        Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            PageSurface(Modifier.fillMaxSize(), content = content)
        }
        return
    }
    SettingsNavigationGuard(blocked)
    val latestBack by rememberUpdatedState(back)
    val busy by rememberUpdatedState(blocked)
    val latestContent by rememberUpdatedState(content)
    DisposableEffect(host) {
        val tool = GameTool({ if (!busy) latestBack() }) { latestContent() }
        host.returnTarget = host.focusedLauncher
        host.restoreFocus = host.origin.saveFocusedChild() || host.returnTarget != null
        host.active = tool
        onDispose { if (host.active === tool) host.active = null }
    }
}
