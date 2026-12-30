package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal enum class WikiField(val label: StringResource, val single: Boolean = false) {
    Original(Res.string.movie_original_title, true),
    Premiere(Res.string.movie_premiere, true),
    Genres(Res.string.movie_genres),
    Directors(Res.string.movie_directors),
    Cast(Res.string.movie_cast),
    Platform(Res.string.game_platform, true),
    Developer(Res.string.game_developer),
    Publisher(Res.string.game_publisher),
    Genre(Res.string.game_genre),
    Release(Res.string.game_release, true);

    fun choices(facts: WikiFacts) = when (this) {
        Original -> facts.originalTitles
        Premiere, Release -> facts.dates.filter { it.year in 1..9999 }.map { it.toString() }
        Genres, Genre -> facts.genres
        Directors -> facts.directors
        Cast -> facts.cast
        Platform -> facts.platforms
        Developer -> facts.developers
        Publisher -> facts.publishers
    }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun accepts(choice: String, year: String): Boolean =
        this != Premiere || year.isBlank() || year == choice.substringBefore('-')
}

internal class WikiTarget(val field: WikiField, val read: () -> String, val fill: (String) -> Unit)

@Composable
internal fun WikiFieldPicker(
    kind: MediaKind, owner: String?, draft: MetadataCandidate?, targets: List<WikiTarget>,
    enabled: Boolean = true, year: String = "", expand: () -> Unit,
) {
    if (owner == null && draft?.provider != ProviderId.WIKIDATA) return
    val sources = LocalSources.current
    val preferred = preferredMetadataLanguage()
    // Drafts follow the chosen snapshot. Reopening a saved item follows current preferences.
    val language = draft?.language?.substringBefore('-')?.lowercase()
        ?.takeIf { owner == null && (it == "zh" || it == "en") } ?: preferred
    val candidate = if (owner == null) draft else {
        val links by remember(kind, owner, sources.store) {
            sources.store.links(MediaRef(kind, owner)).catch { emit(emptyList()) }
        }.collectAsState(emptyList())
        links.filter { it.provider == ProviderId.WIKIDATA }
            .minByOrNull { if (it.language.substringBefore('-') == language) 0 else 1 }
    }
    if (candidate == null) return
    key(kind, owner, candidate.externalId, language) {
        var show by remember { mutableStateOf(false) }
        StitchOutlinedButton({ show = true }, Modifier.testTag("wikiLoad"), enabled = enabled) {
            Text(stringResource(Res.string.wiki_load, candidate.externalId))
        }
        if (show) {
            WikiReview(kind, sources.service, candidate, language, targets, year, { show = false }) {
                show = false
                expand()
            }
        }
    }
}

@Composable
private fun WikiReview(
    kind: MediaKind, service: MetadataService, candidate: MetadataCandidate, language: String,
    targets: List<WikiTarget>, year: String, close: () -> Unit, filled: () -> Unit,
) {
    var request by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<WikiFacts?>(null) }
    var problem by remember { mutableStateOf<StringResource?>(null) }
    var selected by remember { mutableStateOf(emptyMap<WikiField, Set<String>>()) }
    // Entering the user-opened review or pressing Retry are the only network triggers.
    LaunchedEffect(request) {
        try {
            result = service.wikiFacts(kind, candidate.externalId, language)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ProviderBusyException) {
            problem = Res.string.metadata_busy
        } catch (_: Exception) {
            problem = Res.string.wiki_failed
        }
    }
    val options = remember(result) {
        val facts = result
        if (facts == null) emptyMap() else targets.associate { it.field to it.field.choices(facts) }
    }
    val applicable = targets.filter { target ->
        val picked = selected[target.field].orEmpty()
        target.read().isBlank() && picked.isNotEmpty() && picked.all { target.field.accepts(it, year) }
    }
    Dialog(onDismissRequest = close) {
        StitchDialogSurface(Modifier.widthIn(max = 520.dp).imePadding(), shape = PanelShape) {
            Column(Modifier.fillMaxWidth().padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.wiki_review), Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    StitchTextButton(close, Modifier.testTag("wikiCancel")) { Text(stringResource(Res.string.cancel_label)) }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Gap)) {
                    Text(candidate.title + " · " + candidate.externalId + " · " + language,
                        style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.wiki_hint), style = MaterialTheme.typography.bodySmall)
                    val error = problem
                    when {
                        error != null -> {
                            Text(stringResource(error), Modifier.testTag("wikiError").semantics {
                                liveRegion = LiveRegionMode.Polite
                            }, color = MaterialTheme.colorScheme.error)
                            StitchTextButton({ problem = null; request++ }, Modifier.testTag("wikiRetry")) {
                                Text(stringResource(Res.string.load_again))
                            }
                        }
                        result == null -> BusyBar(Modifier.fillMaxWidth())
                        options.values.all { it.isEmpty() } -> Text(stringResource(Res.string.wiki_empty))
                        else -> for (target in targets) {
                            val field = target.field
                            val choices = options.getValue(field)
                            if (choices.isEmpty()) continue
                            val current = target.read()
                            val editable = current.isBlank()
                            val picked = selected[field].orEmpty()
                            HorizontalDivider()
                            Text(stringResource(field.label), Modifier.semantics { heading() },
                                style = MaterialTheme.typography.titleSmall)
                            if (!editable) {
                                Text(stringResource(Res.string.wiki_kept, current), Modifier.testTag("wikiKept-$field"),
                                    style = MaterialTheme.typography.bodySmall)
                            } else {
                                if (field.single && choices.size > 1) Text(stringResource(Res.string.wiki_choose_one),
                                    style = MaterialTheme.typography.bodySmall)
                                if (choices.any { !field.accepts(it, year) }) {
                                    Text(stringResource(Res.string.wiki_year, year), Modifier.testTag("wikiYearConflict"),
                                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                choices.forEachIndexed { index, value ->
                                    StitchChoice(value in picked, {
                                        val change = when {
                                            value in picked -> picked - value
                                            field.single -> setOf(value)
                                            else -> picked + value
                                        }
                                        selected = selected + (field to change)
                                    }, label = { Text(value) }, enabled = editable && field.accepts(value, year),
                                        modifier = Modifier.testTag("wiki-$field-$index"))
                                }
                            }
                        }
                    }
                }
                if (result != null) StitchButton({
                    for (target in applicable) {
                        // The form stays mounted beneath the preview. Recheck before modifying its draft.
                        if (target.read().isNotBlank()) continue
                        val choices = options.getValue(target.field).filter { it in selected.getValue(target.field) }
                        if (choices.all { target.field.accepts(it, year) }) target.fill(choices.joinToString(", "))
                    }
                    filled()
                }, Modifier.fillMaxWidth().testTag("wikiApply"), enabled = applicable.isNotEmpty()) {
                    Text(stringResource(Res.string.wiki_apply, applicable.size))
                }
            }
        }
    }
}
