package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun GameOwnership.label() = stringResource(when (this) {
    GameOwnership.OWNED -> Res.string.archive_platform_owned
    GameOwnership.SUBSCRIPTION -> Res.string.game_form_subscription
    GameOwnership.LENT -> Res.string.game_form_lent
    GameOwnership.WISHLIST -> Res.string.game_form_wishlist
})

@Composable
internal fun OwnershipField(value: GameOwnership?, change: (GameOwnership) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.game_form_ownership), style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            GameOwnership.entries.forEach { option ->
                val selected = option == value
                Box(Modifier.testTag("gameOwnership-" + option.name).clip(PanelShape)
                    .selectable(selected, enabled = LocalGameRecordEnabled.current, role = Role.RadioButton) { change(option) }
                    .heightIn(min = if (compact) 44.dp else 32.dp), contentAlignment = Alignment.Center) {
                    Text(option.label(), Modifier.background(if (selected) colors.primary else colors.surfaceContainerLowest, PanelShape)
                        .border(1.dp, if (selected) colors.primary else colors.outlineVariant, PanelShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) colors.onPrimary else colors.onSurfaceVariant)
                }
            }
        }
    }
}

internal val gamePlatforms = listOf("Nintendo Switch", "Steam", "Epic Games", "PlayStation", "Xbox")
private val platforms = gamePlatforms + ""

internal fun shortPlatform(name: String): String = when (name) {
    "Nintendo Switch" -> "Switch"
    "Epic Games" -> "Epic"
    else -> name
}

private fun priorMinutes(value: String): Int? {
    if (value.isBlank()) return 0
    val hours = value.trim().replace(',', '.').toDoubleOrNull() ?: return null
    val minutes = hours * 60
    return if (minutes in 0.0..Int.MAX_VALUE.toDouble() && (hours == 0.0 || minutes >= .5)) minutes.roundToInt() else null
}

@Composable
internal fun ArchivePlatformDialog(
    library: GameLibrary, game: Game, games: List<Game>, archive: GameArchive,
    relations: List<GameRelation>, dismiss: () -> Unit,
) {
    val linked = relations.mapNotNull { it.otherId(game.id) }.toSet()
    val canLink = games.any { it.id != game.id && it.id !in linked }
    var linking by rememberSaveable { mutableStateOf(false) }
    if (linking) {
        LinkGameDialog(library, game, games, linked, dismiss)
        return
    }
    val compact = LocalShellCompact.current
    val initial = rememberSaveable {
        platforms.firstOrNull { name -> name.isNotBlank() && archive.platforms.none { it.name.equals(name, true) } }
            ?: platforms.first()
    }
    var selected by rememberSaveable { mutableStateOf(initial) }
    val customField = rememberTextFieldState()
    val custom = customField.text.toString()
    val deviceField = rememberTextFieldState()
    val device = deviceField.text.toString()
    val editionField = rememberTextFieldState()
    val edition = editionField.text.toString()
    var ownership by rememberSaveable { mutableStateOf(GameOwnership.OWNED.name) }
    val hoursField = rememberTextFieldState()
    val hours = hoursField.text.toString()
    val prior = priorMinutes(hours)
    val platform = selected.ifEmpty { archivePlatformName(custom) }
    val duplicate = platform.isNotBlank() && archive.platforms.any { p ->
        p.name.equals(platform, true) && p.games.any { it.details.edition.trim().equals(edition.trim(), true) }
    }
    val title = stringResource(Res.string.archive_platform_add)
    val dirty = selected != initial || custom.isNotBlank() || device.isNotBlank() || edition.isNotBlank() ||
        hours.isNotBlank() || ownership != GameOwnership.OWNED.name
    GameRecordDialog(title, Glyph.Plus, title, dirty, platform.isNotBlank() && !duplicate && prior != null, dismiss,
        save = { library.addPlatform(game.id, platform, edition, device, GameOwnership.valueOf(ownership), checkNotNull(prior)) }) {
        val other = stringResource(Res.string.game_form_other)
        PlatformTiles(stringResource(Res.string.game_form_choose), platforms.mapIndexed { index, name ->
            PlatformTile("gamePlatformChoice-$index", shortPlatform(name).ifEmpty { other }, name, selected == name)
        }, collapseOnPhone = true, secondary = if (canLink && !dirty && layoutFontScale <= 1.2f) ({
            LinkExisting { linking = true }
        }) else null) { selected = platforms[it] }
        if (canLink && !dirty && layoutFontScale > 1.2f) LinkExisting { linking = true }
        if (selected.isBlank()) GameField(other, "gameArchivePlatform", customField)
        GameFieldPair({
            GameField(stringResource(Res.string.game_form_device), "gameArchiveDevice", deviceField)
        }, {
            GameField(stringResource(Res.string.game_form_edition), "gameArchiveEdition", editionField, invalid = duplicate)
        })
        if (duplicate) Text(stringResource(Res.string.archive_duplicate), color = MaterialTheme.colorScheme.error)
        OwnershipField(GameOwnership.valueOf(ownership)) { ownership = it.name }
        val initialHours: @Composable () -> Unit = {
            GameField(stringResource(Res.string.game_form_prior), "gameArchivePrior", hoursField,
                unit = stringResource(Res.string.game_form_hours), decimal = true, invalid = prior == null)
        }
        if (compact) initialHours() else GameFieldPair(initialHours) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val colors = MaterialTheme.colorScheme
                Text(stringResource(Res.string.game_form_origin), style = MaterialTheme.typography.labelMedium)
                FlowRow(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape)
                    .border(1.dp, colors.outlineVariant, PanelShape).heightIn(min = 40.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.archive_platform_manual), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(Res.string.game_form_append), style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant)
                }
            }
        }
        if (prior == null) Text(stringResource(Res.string.game_form_prior_error), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun LinkExisting(open: () -> Unit) {
    val height = if (LocalShellCompact.current) 40.dp else 24.dp
    StitchTextButton(open, Modifier.heightIn(min = height).testTag("gameArchiveLink"),
        enabled = LocalGameRecordEnabled.current, contentPadding = PaddingValues(horizontal = 8.dp)) {
        Text(stringResource(Res.string.archive_existing), style = MaterialTheme.typography.labelSmall)
    }
}
