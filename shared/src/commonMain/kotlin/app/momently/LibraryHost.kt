package app.momently

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.momently.data.UnsupportedLibraryVersion
import app.momently.data.servers.TokenVault
import app.momently.media.MediaLibrary
import app.momently.resources.Res
import app.momently.resources.library_open_failed
import app.momently.resources.library_retry
import app.momently.resources.library_version_unsupported
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The platform root owns one database connection for the lifetime of its composition. */
@Composable
fun LibraryHost(
    files: BackupFiles,
    serverPermissions: @Composable () -> Unit = {},
    vault: TokenVault? = null,
    schedule: (Boolean) -> Unit = {},
    open: () -> MediaLibrary,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var library by remember(attempt) { mutableStateOf<MediaLibrary?>(null) }
    var failure by remember(attempt) { mutableStateOf<StringResource?>(null) }

    LaunchedEffect(attempt) {
        var connection: MediaLibrary? = null
        try {
            // Retain the connection even if cancellation races the dispatcher handoff.
            withContext(Dispatchers.Default) { connection = open() }
            library = connection
            awaitCancellation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: UnsupportedLibraryVersion) {
            failure = Res.string.library_version_unsupported
        } catch (_: Exception) {
            failure = Res.string.library_open_failed
        } finally {
            withContext(NonCancellable + Dispatchers.Default) { connection?.close() }
        }
    }

    val active = library
    if (active != null) {
        App(active, files, serverPermissions, vault, schedule)
        return
    }

    MomentlyTheme {
        PageSurface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.safeDrawingPadding()) {
                if (LocalDesktopWindow.current != null) {
                    DesktopBar(ShellPage.Library, search = null)
                    HorizontalDivider()
                }
                LibraryLoading(failure) { attempt++ }
            }
        }
    }
}

@Composable
private fun LibraryLoading(failure: StringResource?, retry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        if (failure != null) {
            Text(stringResource(failure))
            StitchButton(onClick = retry) { Text(stringResource(Res.string.library_retry)) }
        } else {
            BusySpinner()
        }
    }
}
