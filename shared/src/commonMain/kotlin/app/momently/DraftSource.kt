package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.momently.media.GamePage
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate
import app.momently.media.ProviderId
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

// Save the explicitly selected public candidate with the form, never queries or search results.
private val sourceSaver = listSaver<MetadataCandidate?, String>(
    save = { match ->
        if (match == null) emptyList() else listOf(
            match.provider.name, match.externalId, match.title, match.description,
            match.language, match.sourceUrl, match.imageUrl.orEmpty(), match.screen?.encode().orEmpty(),
        )
    },
    restore = { values ->
        val provider = ProviderId.entries.firstOrNull { it.name == values.firstOrNull() }
        if (values.size != 8 || provider == null) null else MetadataCandidate(
            provider, values[1], values[2], values[3], values[4], values[5], values[6].ifBlank { null },
            values[7].takeIf { it.isNotEmpty() }?.let { app.momently.media.ScreenInfo.decode(it) },
        )
    },
)

@Composable
internal fun rememberDraftSource(initial: MetadataCandidate? = null): MutableState<MetadataCandidate?> =
    rememberSaveable(stateSaver = sourceSaver) { mutableStateOf(initial) }

@Composable
internal fun DraftSource(
    kind: MediaKind, title: String, source: MutableState<MetadataCandidate?>, fillTitle: (String) -> Unit,
) {
    var searching by remember { mutableStateOf(false) }
    val match = source.value
    StitchTextButton({ searching = true }, Modifier.testTag("entryLookup")) {
        StitchIcon(Glyph.Search)
        Spacer(Modifier.width(Gap))
        Text(stringResource(if (match == null) Res.string.lookup_open else Res.string.lookup_change))
    }
    if (match != null) {
        SettingsPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                Text(stringResource(Res.string.lookup_draft, match.provider.label, match.externalId),
                    Modifier.testTag("entrySource").semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelMedium)
                Text(match.title, style = MaterialTheme.typography.titleSmall)
                if (match.description.isNotBlank()) Text(match.description, maxLines = 3,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                if (kind == MediaKind.MUSIC) {
                    Text(stringResource(Res.string.lookup_artist), style = MaterialTheme.typography.bodySmall)
                }
                StitchTextButton({ source.value = null }, Modifier.testTag("entryRemoveSource")) {
                    Text(stringResource(Res.string.lookup_remove))
                }
            }
        }
    }
    if (searching) DraftLookup(kind, title, LocalSources.current.service, { searching = false }) { picked ->
        source.value = picked
        // Manual page references use a generated provider/ID label, never a real game title.
        val page = GamePage.forProvider(picked.provider)
        if (title.isBlank() && (page == null || page.resolve(picked.externalId)?.title != picked.title)) fillTitle(picked.title)
        searching = false
    }
}
