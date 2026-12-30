package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

internal fun MediaKind.searchProviders() = when (this) {
    MediaKind.MOVIE -> listOf(ProviderId.TMDB, ProviderId.WIKIDATA)
    MediaKind.SERIES -> listOf(ProviderId.TMDB, ProviderId.TVMAZE, ProviderId.WIKIDATA)
    MediaKind.GAME -> listOf(ProviderId.WIKIDATA, ProviderId.FREETOGAME)
    MediaKind.MUSIC -> listOf(ProviderId.MUSICBRAINZ, ProviderId.WIKIDATA)
}

// Only provider names and opt-ins live here. A missing/invalid preference is offline.
@Stable
internal class DataPreferences(private val store: AppearanceStore) {
    private fun read(key: String) = runCatching { store.read("data.$key") }.getOrNull()
    private val choices = mutableStateMapOf<MediaKind, ProviderId>()
    var tmdbConnected by mutableStateOf(false)
    var automatic by mutableStateOf(read("automatic") == "true")
        private set
    var vaultArtwork by mutableStateOf(read("vaultArtwork") == "true")
        private set
    var failed by mutableStateOf(false)
        private set

    init {
        MediaKind.entries.forEach { kind ->
            val raw = read(kind.name)
            kind.searchProviders().firstOrNull { it.name == raw }?.let { choices[kind] = it }
        }
    }

    operator fun get(kind: MediaKind) = choices[kind]

    private fun persist(key: String, value: String): Boolean {
        failed = runCatching { store.write("data.$key", value) }.isFailure
        return !failed
    }

    fun choose(kind: MediaKind, provider: ProviderId?) {
        require(provider == null || provider in kind.searchProviders())
        if (persist(kind.name, provider?.name ?: "off") || provider == null) {
            if (provider == null) choices.remove(kind) else choices[kind] = provider
        }
    }

    fun chooseVaultArtwork(enabled: Boolean) {
        if (persist("vaultArtwork", enabled.toString()) || !enabled) vaultArtwork = enabled
    }

    fun setAuto(enabled: Boolean) {
        if (persist("automatic", enabled.toString()) || !enabled) automatic = enabled
    }
}

@Composable
internal fun DataSettings() {
    val data = LocalAppearance.current?.data ?: return
    val colors = MaterialTheme.colorScheme
    SettingsSection(Res.string.stitch_settings_sources) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.data_privacy), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().testTag("dataAuto")
                .toggleable(data.automatic, role = Role.Switch, onValueChange = data::setAuto),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.data_auto), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Switch(data.automatic, null)
            }
            if (data.failed) Text(stringResource(Res.string.data_failed),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
            TmdbConnection(data)
            MediaKind.entries.forEach { kind ->
                HorizontalDivider()
                Text(kind.label(), style = MaterialTheme.typography.titleSmall)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (option in listOf(null) + kind.searchProviders()) {
                        FilterChip(data[kind] == option, { data.choose(kind, option) },
                            { Text(option?.label ?: stringResource(Res.string.data_local)) },
                            Modifier.testTag("data-${kind.name}-${option?.name ?: "off"}"),
                            enabled = option != ProviderId.TMDB || data.tmdbConnected)
                    }
                }
                data[kind]?.let { provider -> key(kind, provider) { TestProvider(kind, provider) } }
            }
        }
    }
    Text(stringResource(Res.string.data_limits), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
private fun TestProvider(kind: MediaKind, provider: ProviderId) {
    val service = LocalSources.current.service
    var count by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    val pending = count > 0 && result == null
    if (pending) LaunchedEffect(count) {
        result = try {
            // A public sample, never the user's current draft.
            service.search(provider, kind, "Ocean", "en")
            true
        } catch (c: CancellationException) { throw c } catch (_: Exception) { false }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ result = null; count++ }, Modifier.testTag("test-${kind.name}"), enabled = !pending) {
            Text(stringResource(Res.string.data_test))
        }
        if (pending) BusySpinner(Modifier.size(20.dp))
        result?.let {
            Text(stringResource(if (it) Res.string.data_ok else Res.string.data_error),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun CompactSources(enabled: Boolean, open: () -> Unit) {
    val data = LocalAppearance.current?.data ?: return
    val service = LocalSources.current.service
    val colors = MaterialTheme.colorScheme
    var status by remember(service) { mutableStateOf(Res.string.tmdb_connect) }
    LaunchedEffect(service) {
        status = try {
            if (service.hasTmdbToken()) Res.string.tmdb_saved else Res.string.tmdb_connect
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { Res.string.tmdb_secure }
    }
    SettingsSection(Res.string.sync_artwork_title) {
        Row(Modifier.fillMaxWidth().testTag("syncArtwork")
            .toggleable(data.vaultArtwork, enabled = enabled, role = Role.Switch, onValueChange = data::chooseVaultArtwork).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(Res.string.sync_artwork), style = MaterialTheme.typography.labelLarge)
                Text(stringResource(Res.string.sync_artwork_info), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
                if (data.failed) Text(stringResource(Res.string.data_failed),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
            }
            Switch(data.vaultArtwork, null, enabled = enabled)
        }
    }
    SettingsSection(Res.string.stitch_settings_sources) {
        SettingsEntry(stringResource(Res.string.stitch_settings_source_games), "sourceGames",
            stringResource(Res.string.sync_games), enabled = enabled, click = open)
        HorizontalDivider()
        SettingsEntry(stringResource(Res.string.sync_film), "sourceFilm",
            stringResource(status), enabled = enabled, click = open)
        HorizontalDivider()
        SettingsEntry(stringResource(Res.string.stitch_settings_source_music), "sourceMusic",
            "MusicBrainz · Cover Art Archive · Wikidata", enabled = enabled, click = open)
    }
}
