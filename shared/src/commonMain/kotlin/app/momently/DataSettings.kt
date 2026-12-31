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

// Missing choices select all. An explicit offline choice survives restarts.
@Stable
internal class DataPreferences(private val store: AppearanceStore) {
    private fun read(key: String) = runCatching { store.read("data.$key") }.getOrNull()
    private val choices = mutableStateMapOf<MediaKind, List<ProviderId>>()
    var tmdbConnected by mutableStateOf(false)
    var automatic by mutableStateOf(read("automatic") == "true")
        private set
    var autoCovers by mutableStateOf(runCatching { store.read("data.autoCovers") != "false" }.getOrDefault(false))
        private set
    var vaultArtwork by mutableStateOf(read("vaultArtwork") == "true")
        private set
    var failed by mutableStateOf(false)
        private set

    init {
        MediaKind.entries.forEach { kind ->
            val available = kind.searchProviders()
            val raw = runCatching { store.read("data." + kind.name) }.getOrDefault("off")
            choices[kind] = raw?.split(',')?.mapNotNull { name -> available.find { it.name == name } }
                ?.distinct() ?: available
        }
    }

    operator fun get(kind: MediaKind) = choices.getValue(kind)

    private fun persist(key: String, value: String): Boolean {
        failed = runCatching { store.write("data.$key", value) }.isFailure
        return !failed
    }

    fun select(kind: MediaKind, providers: List<ProviderId>) {
        require(providers.all { it in kind.searchProviders() })
        val next = providers.distinct()
        val stored = persist(kind.name, next.joinToString(",") { it.name }.ifEmpty { "off" })
        // A failed write may narrow network access for this session, never expand it.
        choices[kind] = if (stored) next else this[kind].filter { it in next }
    }

    fun chooseVaultArtwork(enabled: Boolean) {
        if (persist("vaultArtwork", enabled.toString()) || !enabled) vaultArtwork = enabled
    }

    fun chooseAutoCovers(enabled: Boolean) {
        if (persist("autoCovers", enabled.toString()) || !enabled) autoCovers = enabled
    }

    fun setAuto(enabled: Boolean) {
        if (persist("automatic", enabled.toString()) || !enabled) automatic = enabled
    }
}

@Composable
internal fun DataSettings() {
    val data = LocalAppearance.current?.data ?: return
    val colors = MaterialTheme.colorScheme
    SettingsSection(Res.string.data_priority) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.data_privacy), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().testTag("dataAuto").heightIn(min = 48.dp)
                .toggleable(data.automatic, role = Role.Switch, onValueChange = data::setAuto),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.data_auto), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                StitchSwitch(data.automatic, null)
            }
            Row(Modifier.fillMaxWidth().testTag("dataAutoCovers").heightIn(min = 48.dp)
                .toggleable(data.autoCovers, role = Role.Switch, onValueChange = data::chooseAutoCovers),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(Res.string.data_covers), style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(Res.string.data_covers_hint), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                }
                StitchSwitch(data.autoCovers, null)
            }
            if (data.failed) Text(stringResource(Res.string.data_failed),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
            TmdbConnection(data)
            LibraryMatchAction()
            LocalAppearance.current?.let { MetadataPriority(it) }
            MediaKind.entries.forEach { kind ->
                HorizontalDivider()
                ProviderChoices(data, kind)
            }
        }
    }
    Text(stringResource(Res.string.data_limits), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
private fun MetadataPriority(state: AppearanceState) {
    HorizontalDivider()
    val chinese = preferredMetadataLanguage().startsWith("zh")
    val order = if (chinese) "简体中文 → English" else "English → 简体中文"
    Text(stringResource(Res.string.data_languages), style = MaterialTheme.typography.titleSmall)
    FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(order, style = MaterialTheme.typography.bodyMedium)
        SettingsAction(stringResource(Res.string.data_swap), "metadataSwap") {
            state.selectMetadataLanguage(if (chinese) LanguageChoice.English else LanguageChoice.Chinese)
        }
        SettingsAction(stringResource(Res.string.data_follow), "metadataFollow",
            enabled = state.metadataLanguage != LanguageChoice.Follow) { state.selectMetadataLanguage(LanguageChoice.Follow) }
    }
    if (state.metadataTemporary) Text(stringResource(Res.string.language_temporary), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun ProviderChoices(data: DataPreferences, kind: MediaKind) {
    val selected = data[kind]
    val available = kind.searchProviders()
    val tag = "data-" + kind.name
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(kind.label(), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        SettingsAction(stringResource(Res.string.data_all), "$tag-all", enabled = selected.size < available.size) {
            data.select(kind, selected + (available - selected.toSet()))
        }
        SettingsAction(stringResource(Res.string.data_local), "$tag-off", enabled = selected.isNotEmpty()) {
            data.select(kind, emptyList())
        }
    }
    val inline = !LocalShellCompact.current && layoutFontScale <= 1.3f
    for (source in selected + (available - selected.toSet())) key(kind, source) {
        val index = selected.indexOf(source)
        val id = "$tag-${source.name}"
        val ready = source != ProviderId.TMDB || data.tmdbConnected
        val testable = index >= 0 && ready
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).testTag(id)
                .toggleable(index >= 0, role = Role.Checkbox) {
                    data.select(kind, if (it) selected + source else selected - source)
                }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                StitchCheckbox(index >= 0, null)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(if (index < 0) source.label else "${index + 1}. ${source.label}")
                    if (!ready)
                        Text(stringResource(Res.string.data_not_connected), style = MaterialTheme.typography.labelSmall)
                }
            }
            if (inline && testable) TestProvider(kind, source)
            if (index >= 0 && selected.size > 1) {
                for (delta in listOf(-1, 1)) {
                    val label = stringResource(if (delta < 0) Res.string.data_up else Res.string.data_down, source.label)
                    StitchIconButton({
                        val next = selected.toMutableList()
                        next.add(index + delta, next.removeAt(index))
                        data.select(kind, next)
                    }, Modifier.testTag("$id-" + if (delta < 0) "up" else "down").semantics { contentDescription = label },
                        enabled = index + delta in selected.indices) {
                        Text(if (delta < 0) "↑" else "↓", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        if (!inline && testable) TestProvider(kind, source)
    }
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
    Row(Modifier.widthIn(max = 218.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsAction(stringResource(Res.string.data_test), "test-${kind.name}-${provider.name}", enabled = !pending) {
            result = null
            count++
        }
        if (pending) BusySpinner(Modifier.size(20.dp))
        result?.let {
            Text(stringResource(if (it) Res.string.data_ok else Res.string.data_error),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun tmdbStatus(): org.jetbrains.compose.resources.StringResource? {
    val service = LocalSources.current.service
    val status by produceState<org.jetbrains.compose.resources.StringResource?>(null, service) {
        value = try {
            if (service.hasTmdbToken()) Res.string.source_linked else Res.string.source_connect
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { Res.string.source_locked }
    }
    return status
}

@Composable
internal fun CompactProviderIndex(enabled: Boolean, detail: () -> Unit, configure: () -> Unit) {
    val data = LocalAppearance.current?.data ?: return
    val colors = MaterialTheme.colorScheme
    val tmdb = tmdbStatus()
    SettingsSection(Res.string.home_provider_title) {
        @Composable
        fun mark(icon: SourceMark) {
            Box(Modifier.size(28.dp).background(colors.surfaceContainerLow, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center) { SourceIcon(icon, 16.dp) }
        }
        @Composable
        fun link(provider: ProviderId, icon: SourceMark, status: String, open: () -> Unit) {
            Row(Modifier.fillMaxWidth().testTag("serverProvider-" + provider.name)
                .settingsRowAction(enabled, open).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                mark(icon)
                Text(provider.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text(status, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
            }
            HorizontalDivider()
        }
        link(ProviderId.TMDB, SourceMark.Tmdb, tmdb?.let { stringResource(it) }.orEmpty(), configure)
        val onDemand = stringResource(Res.string.source_personal)
        link(ProviderId.IGDB, SourceMark.Igdb, onDemand, detail)
        link(ProviderId.STEAMGRIDDB, SourceMark.SteamGridDb, onDemand, detail)
        val music = data[MediaKind.MUSIC]
        val selected = ProviderId.MUSICBRAINZ in music
        Row(Modifier.fillMaxWidth().testTag("serverMusicBrainz")
            .toggleable(selected, enabled, Role.Switch) { active ->
                data.select(MediaKind.MUSIC, if (active) music + ProviderId.MUSICBRAINZ else music - ProviderId.MUSICBRAINZ)
            }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            mark(SourceMark.MusicBrainz)
            Text(ProviderId.MUSICBRAINZ.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            StitchSwitch(selected, null, enabled = enabled)
        }
        if (data.failed) Text(stringResource(Res.string.data_failed),
            Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
        HorizontalDivider()
        SettingsEntry(stringResource(Res.string.sync_sources_title), "serverSourceDetail", enabled = enabled, click = detail)
    }
}

@Composable
internal fun CompactSources(enabled: Boolean, open: () -> Unit) {
    val data = LocalAppearance.current?.data ?: return
    val colors = MaterialTheme.colorScheme
    val status = tmdbStatus()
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
            StitchSwitch(data.vaultArtwork, null, enabled = enabled)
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
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (badge != null) Text(badge, Modifier
            .background(if (warning) colors.errorContainer else colors.surfaceContainerLow, CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall,
            color = if (warning) colors.onErrorContainer else colors.onSurface)
    }
}
