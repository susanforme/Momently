package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.momently.media.Game
import app.momently.media.GameLibrary
import app.momently.media.GameRelation
import app.momently.media.GameRelationType
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val Game.linkTitle: String
    get() = listOf(details.displayTitle, details.platform, details.edition).filter(String::isNotBlank).joinToString(" · ")

/** The label always describes the game being linked, from the current game's perspective. */
private enum class LinkChoice(val type: GameRelationType, val label: StringResource, val currentIsBase: Boolean) {
    PLATFORM(GameRelationType.OTHER_PLATFORM, Res.string.game_link_platform, false),
    EDITION(GameRelationType.EDITION_OF, Res.string.game_link_edition, true),
    BASE_EDITION(GameRelationType.EDITION_OF, Res.string.game_link_edition_base, false),
    REMAKE(GameRelationType.REMAKE_OF, Res.string.game_link_remake, true),
    ORIGINAL(GameRelationType.REMAKE_OF, Res.string.game_link_remake_base, false),
    DLC(GameRelationType.DLC_OF, Res.string.game_link_dlc, true),
    BASE_GAME(GameRelationType.DLC_OF, Res.string.game_link_dlc_base, false);

    fun relation(current: String, other: String): GameRelation =
        if (currentIsBase) GameRelation(other, current, type) else GameRelation(current, other, type)
}

@Composable
internal fun GameLinks(library: GameLibrary, game: Game, games: List<Game>, open: (Game) -> Unit) {
    RecordFeed(library.relations) { relations ->
        val links = remember(game.id, relations) {
            relations.mapNotNull { relation -> relation.otherId(game.id)?.let { it to relation } }.toMap()
        }
        var adding by rememberSaveable { mutableStateOf(false) }
        var pending by remember { mutableStateOf<GameRelation?>(null) }
        val neighbors = remember(links, games) { games.filter { it.id in links } }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.game_links), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (neighbors.size < games.size - 1) {
                StitchTextButton({ adding = true }, Modifier.testTag("gameLinkAdd")) {
                    StitchIcon(Glyph.Plus)
                    Text(stringResource(Res.string.game_link_add))
                }
            }
        }
        if (games.size == 1) {
            Text(stringResource(Res.string.game_link_next), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        neighbors.forEach { other ->
            val link = links.getValue(other.id)
            val choice = LinkChoice.entries.first {
                it.type == link.type && (it.type == GameRelationType.OTHER_PLATFORM || it.currentIsBase == (link.targetId == game.id))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).testTag("linkedGame-" + other.id).clickable { open(other) }
                    .padding(vertical = 8.dp)) {
                    Text(stringResource(choice.label), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(other.linkTitle, style = MaterialTheme.typography.bodyMedium)
                }
                StitchTextButton({ pending = link }, Modifier.testTag("gameUnlink-" + other.id)) {
                    Text(stringResource(Res.string.metadata_unlink))
                }
            }
        }
        if (adding) LinkGameDialog(library, game, games, links.keys) { adding = false }
        pending?.let { link ->
            val otherId = link.otherId(game.id)
            val other = neighbors.firstOrNull { it.id == otherId }
            if (other != null && links[other.id] == link) {
                ConfirmGameUnlink(library, link, game, other) { pending = null }
            } else {
                LaunchedEffect(link) { pending = null }
            }
        }
    }
}

@Composable
internal fun LinkGameDialog(
    library: GameLibrary, game: Game, games: List<Game>, linked: Set<String>, dismiss: () -> Unit,
) {
    val queryState = rememberTextFieldState()
    val query = queryState.text.toString()
    var selected by rememberSaveable(query) { mutableStateOf<String?>(null) }
    var choiceName by rememberSaveable { mutableStateOf<String?>(null) }
    val choice = choiceName?.let(LinkChoice::valueOf)
    val results = remember(game.id, games, linked, query) {
        val term = query.trim()
        games.filter { it.id != game.id && it.id !in linked && it.linkTitle.contains(term, ignoreCase = true) }
    }
    val other = results.firstOrNull { it.id == selected }
    val relation = other?.let { choice?.relation(game.id, it.id) }
    EntryDialog(
        title = stringResource(Res.string.game_link_add),
        dirty = other != null,
        valid = relation != null,
        onDismiss = dismiss,
        onSave = { library.addRelation(checkNotNull(relation)) },
    ) {
        Text(stringResource(Res.string.game_link_explainer, game.linkTitle))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LinkChoice.entries.forEach { item ->
                StitchChoice(choice == item, { choiceName = item.name }, { Text(stringResource(item.label)) },
                    Modifier.testTag("gameLinkType-" + item.name))
            }
        }
        StitchSearch(queryState,
            stringResource(Res.string.game_link_query),
            Modifier.fillMaxWidth().testTag("gameLinkSearch"))
        if (results.isEmpty()) Text(stringResource(Res.string.game_link_no_match))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 216.dp)) {
            items(results, key = { it.id }) { candidate ->
                val chosen = candidate.id == selected
                Row(Modifier.fillMaxWidth().testTag("gameCandidate-" + candidate.id)
                    .selectable(chosen, role = Role.RadioButton) { selected = candidate.id }
                    .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    StitchRadioButton(chosen, onClick = null)
                    Text(candidate.linkTitle, Modifier.padding(start = 8.dp))
                }
            }
        }
        if (other != null && choice != null) {
            Text(stringResource(choice.label) + " · " + other.linkTitle, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun ConfirmGameUnlink(
    library: GameLibrary, link: GameRelation, game: Game, other: Game, dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    StitchAlertDialog(
        onDismissRequest = { if (!saving) dismiss() },
        title = { Text(stringResource(Res.string.game_link_remove)) },
        text = {
            Column {
                Text(stringResource(Res.string.game_link_confirm, game.linkTitle, other.linkTitle))
                if (failed) Text(stringResource(Res.string.save_error), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            StitchTextButton(dismiss, Modifier.testTag("gameUnlinkCancel"), enabled = !saving) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
        confirmButton = {
            StitchTextButton({
                if (!saving) {
                    saving = true
                    scope.launch {
                        try {
                            library.removeRelation(link)
                            dismiss()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            saving = false
                        }
                    }
                }
            }, Modifier.testTag("gameUnlinkConfirm"), enabled = !saving) {
                Text(stringResource(Res.string.game_link_remove))
            }
        },
    )
}
