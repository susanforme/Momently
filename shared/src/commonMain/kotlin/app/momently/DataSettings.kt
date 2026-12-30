package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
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
                        StitchChoice(data[kind] == option, { data.choose(kind, option) },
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
    val status by produceState<org.jetbrains.compose.resources.StringResource?>(null, service) {
        value = try {
            if (service.hasTmdbToken()) Res.string.source_linked else Res.string.source_connect
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { Res.string.source_locked }
    }
    SettingsSection(Res.string.sync_artwork_title) {
        Row(Modifier.fillMaxWidth().testTag("syncArtwork")
            .toggleable(data.vaultArtwork, enabled = enabled, role = Role.Switch, onValueChange = data::chooseVaultArtwork)
            .padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(Res.string.sync_artwork), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(Res.string.sync_artwork_info), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
                if (data.failed) Text(stringResource(Res.string.data_failed),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
            }
            val track = if (data.vaultArtwork) colors.primary else colors.surfaceVariant
            Box(Modifier.size(44.dp, 24.dp).background(track, CircleShape).padding(4.dp),
                contentAlignment = if (data.vaultArtwork) Alignment.CenterEnd else Alignment.CenterStart) {
                Spacer(Modifier.size(16.dp).background(
                    if (data.vaultArtwork) colors.onPrimary else colors.surfaceContainerLowest, CircleShape))
            }
        }
    }
    SettingsSection(Res.string.source_catalog_title) {
        SourceStatusRow("Steam / IGDB / SteamGridDB", "sourceGames", SourceMark.Steam, stringResource(Res.string.source_game_features),
            stringResource(Res.string.source_personal), enabled = enabled, open = open)
        HorizontalDivider()
        SourceStatusRow(stringResource(Res.string.sync_film), "sourceFilm", SourceMark.Tmdb,
            stringResource(if (status == Res.string.source_locked) Res.string.tmdb_secure else Res.string.source_film_features),
            status?.let { stringResource(it) }, warning = status == Res.string.source_locked, enabled = enabled, open = open)
        HorizontalDivider()
        SourceStatusRow("Giant Bomb / PCGamingWiki", "sourceRestricted", SourceMark.Public, stringResource(Res.string.source_links_only),
            stringResource(Res.string.source_blocked), warning = true)
        HorizontalDivider()
        SourceStatusRow(stringResource(Res.string.stitch_settings_source_music), "sourceMusic", SourceMark.MusicBrainz,
            "MusicBrainz · Cover Art Archive · Wikidata", stringResource(Res.string.source_public), enabled = enabled, open = open)
    }
}

@Composable
private fun SourceStatusRow(
    title: String, tag: String, mark: SourceMark, detail: String, badge: String?, warning: Boolean = false,
    enabled: Boolean = true, open: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val click = if (open != null) Modifier.clickable(enabled, role = Role.Button, onClick = open)
        else Modifier.semantics(mergeDescendants = true) {}
    Row(Modifier.fillMaxWidth().testTag(tag).then(click).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceBadge(mark, compact = true)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (badge != null) Text(badge, Modifier
            .background(if (warning) colors.errorContainer else colors.surfaceContainerLow, CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall,
            color = if (warning) colors.onErrorContainer else colors.onSurface)
    }
}
