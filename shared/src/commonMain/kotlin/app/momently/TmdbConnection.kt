package app.momently

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class ConnectionStep { View, Edit, Remove }

@Composable
internal fun TmdbConnection(data: DataPreferences) {
    val sources = LocalSources.current
    val service = sources.service
    val scope = rememberCoroutineScope()
    val handler = LocalUriHandler.current
    val token = remember { TextFieldState() }
    var step by remember { mutableStateOf(ConnectionStep.View) }
    var busy by remember { mutableStateOf(true) }
    var removed by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    val connected = data.tmdbConnected
    val kinds = listOf(MediaKind.MOVIE, MediaKind.SERIES)
    LaunchedEffect(service) {
        try {
            data.tmdbConnected = service.hasTmdbToken()
        } catch (c: CancellationException) { throw c }
        catch (_: Exception) { error = Res.string.tmdb_secure }
        finally { busy = false }
    }

    fun switch(next: ConnectionStep) {
        token.clearText()
        error = null
        step = next
    }
    fun submit() {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                if (step == ConnectionStep.Remove) {
                    service.disconnectTmdb()
                    data.tmdbConnected = false
                    kinds.filter { data[it] == ProviderId.TMDB }.forEach { data.choose(it, null) }
                    sources.store.clearTmdb()
                    removed = true
                } else {
                    service.connectTmdb(token.text.toString().trim())
                    if (!connected) kinds.forEach { data.choose(it, ProviderId.TMDB) }
                    data.tmdbConnected = true
                    removed = false
                }
                switch(ConnectionStep.View)
            } catch (c: CancellationException) { throw c }
            catch (_: ProviderAccessException) { error = Res.string.metadata_token_error }
            catch (_: ProviderBusyException) { error = Res.string.metadata_busy }
            catch (_: Exception) { error = Res.string.tmdb_error }
            finally { busy = false }
        }
    }
    fun browse(url: String) {
        if (runCatching { handler.openUri(url) }.isFailure) error = Res.string.metadata_browse_failed
    }
    HorizontalDivider()
    TmdbLogo()
    Text(stringResource(when {
        connected -> Res.string.tmdb_saved
        removed -> Res.string.tmdb_disconnected
        else -> Res.string.tmdb_preview
    }),
        Modifier.testTag(if (connected) "tmdbSaved" else "tmdbIntro").semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall)
    when (step) {
        ConnectionStep.View -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ switch(ConnectionStep.Edit) }, Modifier.testTag("tmdbConnect"), enabled = !busy) {
                Text(stringResource(if (connected) Res.string.tmdb_change else Res.string.tmdb_connect))
            }
            if (connected || kinds.any { data[it] == ProviderId.TMDB }) {
                TextButton({ switch(ConnectionStep.Remove) }, Modifier.testTag("tmdbDisconnect"), enabled = !busy) {
                    Text(stringResource(Res.string.tmdb_remove))
                }
            }
        }
        ConnectionStep.Edit -> {
            Text(stringResource(Res.string.tmdb_help), style = MaterialTheme.typography.bodySmall)
            val label = stringResource(Res.string.metadata_token)
            val focus = remember { FocusRequester() }
            Text(label, style = MaterialTheme.typography.labelLarge)
            BasicSecureTextField(state = token, textObfuscationMode = TextObfuscationMode.Hidden,
                modifier = Modifier.fillMaxWidth().testTag("tmdbToken").focusRequester(focus)
                    .semantics { contentDescription = label }
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small).padding(16.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                enabled = !busy)
            LaunchedEffect(Unit) { focus.requestFocus() }
            FlowRow {
                TextButton({ browse("https://www.themoviedb.org/settings/api") }) { Text(stringResource(Res.string.tmdb_terms)) }
                TextButton({ browse("https://www.themoviedb.org/api-terms-of-use") }) { Text(stringResource(Res.string.tmdb_policy)) }
            }
        }
        ConnectionStep.Remove -> Text(stringResource(Res.string.tmdb_confirm))
    }
    if (step != ConnectionStep.View) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(::submit, Modifier.testTag("tmdbSubmit"),
            enabled = !busy && (step == ConnectionStep.Remove || token.text.isNotBlank())) {
            Text(stringResource(if (step == ConnectionStep.Remove) Res.string.tmdb_remove else Res.string.tmdb_save))
        }
        TextButton({ switch(ConnectionStep.View) }, enabled = !busy) { Text(stringResource(Res.string.cancel_label)) }
    }
    if (busy) BusyBar(Modifier.fillMaxWidth())
    error?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error) }
    Text("This product uses the TMDB API but is not endorsed or certified by TMDB.",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
