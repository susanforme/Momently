package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.GameStore
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

internal actual fun additionalStoreSignIn(store: GameStore): StoreSignInOption? =
    if (store == GameStore.EPIC) epicSignIn else null

private val epicSignIn = StoreSignInOption(
    summary = Res.string.store_epic_options,
    action = Res.string.store_epic_sign_in,
    help = Res.string.store_epic_sign_in_help,
    waiting = Res.string.store_epic_wait,
    safety = Res.string.store_epic_safety,
    retry = Res.string.store_epic_retry,
    unavailable = Res.string.store_epic_unavailable,
    setup = { EpicClientSetup() },
)

@Composable
private fun EpicClientSetup() {
    val code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    Column(Modifier.fillMaxWidth().testTag("storeEpicSetup"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.store_epic_callback), style = MaterialTheme.typography.labelLarge)
        SelectionContainer { Text("http://127.0.0.1:47631/epic/callback", style = code) }
        Text(stringResource(Res.string.store_epic_setup), style = MaterialTheme.typography.bodyMedium)
        SelectionContainer { Text("MOMENTLY_EPIC_CLIENT_ID\nMOMENTLY_EPIC_CLIENT_SECRET", style = code) }
    }
}
