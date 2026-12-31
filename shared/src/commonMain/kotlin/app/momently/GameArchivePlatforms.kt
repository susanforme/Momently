package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.Game
import app.momently.media.GameHolding
import app.momently.media.GameSession
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

@Composable
internal fun GameArchivePlatforms(
    archive: GameArchive,
    current: Game,
    log: (Game) -> Unit,
    edit: (Game) -> Unit,
    editSession: (Game, GameSession) -> Unit,
    removeSession: (Game, GameSession) -> Unit,
    add: () -> Unit,
    manage: (Game) -> Unit,
) {
    val rows = archive.platforms
    var filter by rememberSaveable(current.id) { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable(current.id) { mutableStateOf(true) }
    val selected = rows.firstOrNull { it.name == filter }
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("gamePlatforms"), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (compact) Res.string.archive_platform_short else Res.string.archive_platform_records),
                Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            val addLabel: @Composable RowScope.() -> Unit = {
                StitchIcon(Glyph.Plus, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(if (compact) Res.string.archive_platform_add_short else Res.string.archive_platform_add),
                    style = MaterialTheme.typography.labelSmall)
            }
            if (compact) StitchTextButton(add, Modifier.testTag("gamePlatformAdd").archiveActionSize(), contentPadding = PaddingValues(0.dp),
                content = addLabel)
            else StitchOutlinedButton(add, Modifier.testTag("gamePlatformAdd").archiveActionSize(), shape = PanelShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), content = addLabel)
        }
        ShelfRows {
            rows.forEachIndexed { index, row ->
                key(row.name) {
                    if (index > 0) HorizontalDivider()
                    PlatformRecord(row, archive.today, row == selected, {
                        filter = if (row == selected) null else row.name
                        expanded = true
                    }, log, edit, manage)
                }
            }
        }
        if (archive.games.any { it.storeMinutes != null && it.manualMinutes > 0 })
            Text(stringResource(Res.string.store_overlap), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Column(Modifier.padding(top = if (compact) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
            PlatformSessions(archive, selected, current, expanded, { expanded = !expanded }, { filter = null },
                log, editSession, removeSession)
        }
    }
}

@Composable
private fun Modifier.archiveActionSize() = if (layoutFontScale <= 1f) height(32.dp) else heightIn(min = 32.dp)

@Composable
private fun PlatformRecord(
    row: ArchivePlatform, today: LocalDate, selected: Boolean, select: () -> Unit,
    log: (Game) -> Unit, edit: (Game) -> Unit, manage: (Game) -> Unit,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val name = row.name.ifBlank { stringResource(Res.string.archive_platform_unassigned) }
    val gap = if (compact) 8.dp else 12.dp
    val single = row.games.singleOrNull()
    Surface(color = if (selected) colors.surfaceContainerLow else colors.surfaceContainerLowest) {
        Row(Modifier.fillMaxWidth().testTag("gamePlatform-" + row.name)
            .selectable(selected, role = Role.Button, onClick = select)
            .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(if (compact) 36.dp else 40.dp), shape = PanelShape,
                color = if (selected) colors.surfaceContainerLowest else colors.surfaceContainerLow) {
                Box(contentAlignment = Alignment.Center) {
                    ArchivePlatformLogo(name, Modifier.size(if (compact) 20.dp else 24.dp))
                }
            }
            Spacer(Modifier.width(gap))
            BoxWithConstraints(Modifier.weight(1f)) {
                if (maxWidth < 236.dp * layoutFontScale) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PlatformIdentity(row, name)
                        PlatformTimeLabel(row.minutes, row.holdings, row.games, today, stacked = true)
                    }
                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Box(Modifier.weight(1f)) { PlatformIdentity(row, name) }
                    PlatformTimeLabel(row.minutes, row.holdings, row.games, today, stacked = false)
                }
            }
            if (single != null) PlatformMenu(single, name, log, edit, manage)
            else StitchIcon(Glyph.ChevronRight, Modifier.padding(horizontal = 12.dp).size(18.dp)
                .rotate(if (selected) 90f else 0f))
        }
    }
    if (single == null) {
        for (game in row.games) key(game.id) {
            val accounts = remember(row, game) { row.holdings.filter { it in game.holdings } }
            val amount = accounts.sumOf { it.item.minutes ?: 0L } +
                if (game.storeMinutes == null) game.manualMinutes else 0L
            val inset = if (compact) 16.dp else 72.dp
            HorizontalDivider(Modifier.padding(start = inset))
            Row(Modifier.fillMaxWidth().testTag("gamePlatformEdition-" + game.id)
                .selectable(selected, role = Role.Button, onClick = select)
                .padding(start = inset, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(game.details.edition.ifBlank { game.details.displayTitle }, style = MaterialTheme.typography.titleSmall)
                    EditionDetails(game, name, accounts, showEdition = false)
                    if (compact) PlatformTimeLabel(amount, accounts, listOf(game), today, stacked = true)
                }
                if (!compact) PlatformTimeLabel(amount, accounts, listOf(game), today, stacked = false)
                PlatformMenu(game, name, log, edit, manage)
            }
        }
    }
}

@Composable
private fun PlatformIdentity(row: ArchivePlatform, name: String) {
    val compact = LocalShellCompact.current
    val single = row.games.singleOrNull()
    val imported = row.holdings.isNotEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(if (compact) shortPlatform(name) else name, style = MaterialTheme.typography.titleMedium)
            if (single == null) {
                PlatformBadge(stringResource(Res.string.archive_platform_editions, row.games.size))
            } else {
                if (!compact) {
                    if (imported) PlatformBadge(stringResource(Res.string.archive_platform_owned), owned = true)
                    else single.details.ownership?.let { PlatformBadge(it.label(), owned = true) }
                }
                PlatformBadge(stringResource(if (imported) Res.string.archive_platform_imported else Res.string.archive_platform_manual))
            }
        }
        if (single != null) EditionDetails(single, name, row.holdings, showEdition = true)
    }
}

@Composable
private fun EditionDetails(game: Game, name: String, holdings: List<GameHolding>, showEdition: Boolean) {
    val compact = LocalShellCompact.current
    val info = game.details
    val imported = holdings.isNotEmpty()
    val local = stringResource(Res.string.v2_game_local)
    fun account(holding: GameHolding): String {
        val id = holding.item.accountId
        return if (id == "local") local else "…" + id.takeLast(4)
    }
    val single = holdings.singleOrNull()
    val details = listOfNotNull(
        single?.let(::account),
        info.device.takeIf { it.isNotBlank() },
        info.platform.takeUnless { it.isBlank() || it.equals(name, true) },
        info.edition.takeIf { showEdition && it.isNotBlank() },
        if (!showEdition) stringResource(if (imported) Res.string.archive_platform_imported else Res.string.archive_platform_manual) else null,
        if (!showEdition || compact) {
            if (imported) stringResource(Res.string.archive_platform_owned) else info.ownership?.label()
        } else null,
        if (game.sessions.isNotEmpty()) stringResource(
            if (compact) Res.string.analysis_sessions_count else Res.string.v2_game_sessions, game.sessions.size,
        ) else null,
        if (info.priorMinutes > 0) stringResource(Res.string.game_prior_display, mediaDuration(info.priorMinutes.toLong())) else null,
        if (single != null && single.item.minutes == null) mediaDuration(null) else null,
    )
    if (details.isNotEmpty()) PlatformDetail(details.joinToString(" · "))
    if (single == null) holdings.forEach { holding ->
        val item = holding.item
        PlatformDetail(listOf(account(holding), mediaDuration(item.minutes)).joinToString(" · "))
    }
}

@Composable
private fun PlatformBadge(text: String, owned: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(4.dp),
        border = if (owned) BorderStroke(1.dp, colors.outlineVariant) else null,
        color = if (owned) colors.surfaceContainer else colors.surfaceContainerLow) {
        Text(text, Modifier.padding(horizontal = if (LocalShellCompact.current) 6.dp else 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, color = if (owned) colors.onSurface else colors.onSurfaceVariant)
    }
}

@Composable
private fun PlatformDetail(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PlatformTimeLabel(
    minutes: Long, holdings: List<GameHolding>, games: List<Game>, today: LocalDate, stacked: Boolean,
) {
    val compact = LocalShellCompact.current
    val update = remember(holdings) {
        holdings.maxOfOrNull { it.updatedAt }?.let {
            Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.currentSystemDefault())
        }
    }
    val latest = remember(games, today) {
        games.asSequence().flatMap { it.sessions.asSequence() }.filter { it.date <= today }.maxWithOrNull(playSessionOrder)
    }
    val last = update?.date ?: latest?.date
    Column(Modifier.widthIn(max = if (compact) 102.dp else 210.dp),
        horizontalAlignment = if (stacked) Alignment.Start else Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (minutes > 0 || games.any { it.sessions.isNotEmpty() }) {
            Text(mediaDuration(minutes, if (compact) DurationStyle.Compact else DurationStyle.Standard),
                style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
        } else {
            val unknown = games.any { it.knownPlaytimeMinutes == null }
            Text(if (unknown) mediaDuration(null) else stringResource(Res.string.archive_platform_never),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (last != null) {
            val date = when {
                LocalAppearance.current?.records?.relative == false -> last.toString()
                last == today -> stringResource(Res.string.film_today)
                last.year == today.year -> last.toString().takeLast(5)
                else -> last.toString()
            }
            PlatformDetail(when {
                compact -> date
                update != null -> stringResource(Res.string.archive_platform_last_import, date + " " + update.time.toString().take(5))
                else -> stringResource(Res.string.archive_platform_last_play,
                    listOfNotNull(date, latest?.startedAt?.toString()?.take(5)).joinToString(" "))
            })
        }
    }
}

@Composable
private fun PlatformMenu(
    game: Game, name: String, log: (Game) -> Unit, edit: (Game) -> Unit, manage: (Game) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.archive_platform_more,
        listOf(name, game.details.edition).filter { it.isNotBlank() }.joinToString(" · "))
    Box {
        StitchIconButton({ open = true }, Modifier.testTag("gamePlatformMenu-" + game.id)
            .semantics { contentDescription = label }) { StitchIcon(Glyph.More) }
        StitchMenu(open, { open = false }) {
            StitchMenuItem(
                text = { Text(stringResource(Res.string.record_play)) },
                onClick = { open = false; log(game) }, modifier = Modifier.testTag("gamePlatformLog-" + game.id),
            )
            StitchMenuItem(text = { Text(stringResource(Res.string.game_edit)) },
                onClick = { open = false; edit(game) }, modifier = Modifier.testTag("gamePlatformEdit-" + game.id))
            StitchMenuItem(text = { Text(stringResource(Res.string.archive_platform_manage)) },
                onClick = { open = false; manage(game) }, modifier = Modifier.testTag("gamePlatformManage"))
        }
    }
}

@Composable
private fun PlatformSessions(
    archive: GameArchive, selected: ArchivePlatform?, current: Game,
    expanded: Boolean, toggle: () -> Unit, clear: () -> Unit, log: (Game) -> Unit,
    editSession: (Game, GameSession) -> Unit, removeSession: (Game, GameSession) -> Unit,
) {
    val games = selected?.games ?: archive.games
    val owners = remember(games) {
        buildMap<String, Game> { games.forEach { game -> game.sessions.forEach { put(it.id, game) } } }
    }
    val sessions = remember(archive, owners) { archive.sessions.filter { it.id in owners } }
    val minutes = remember(sessions) { sessions.sumOf { it.minutes.toLong() } }
    val sessionPlatform = selected ?: remember(archive, sessions) {
        val active = sessions.mapTo(mutableSetOf()) { owners.getValue(it.id).id }
        archive.platforms.singleOrNull { row -> row.games.any { it.id in active } }
    }
    var limit by rememberSaveable(selected?.name) { mutableIntStateOf(3) }
    val state = stringResource(if (expanded) Res.string.record_expanded else Res.string.record_collapsed)
    val compact = LocalShellCompact.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).testTag("gameHistory").semantics { stateDescription = state }
            .clickable(role = Role.Button, onClick = toggle).heightIn(min = 32.dp),
            contentAlignment = Alignment.CenterStart) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (compact) Res.string.archive_platform_recent else Res.string.archive_platform_history),
                    style = MaterialTheme.typography.titleMedium)
                val platform = sessionPlatform?.name.orEmpty()
                val style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!compact && platform.isNotBlank()) Text("$platform ·", style = style)
                Text(sessions.size.toString(), style = style)
                if (minutes > 0) {
                    val total = mediaDuration(minutes, if (compact) DurationStyle.Compact else DurationStyle.Standard)
                    Text("· $total", style = style)
                }
                StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp).rotate(if (expanded) 90f else 0f))
            }
        }
        var choosing by remember(selected) { mutableStateOf(false) }
        Box {
            val start = {
                if (selected == null) log(current) else if (games.size == 1) log(games.single()) else choosing = true
            }
            val label: @Composable RowScope.() -> Unit = {
                StitchIcon(if (compact) Glyph.Plus else Glyph.Clock, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.archive_platform_new_session), style = MaterialTheme.typography.labelSmall)
            }
            if (compact) StitchTextButton(start, Modifier.testTag("gameSessionAdd").archiveActionSize(),
                contentPadding = PaddingValues(horizontal = 8.dp), content = label)
            else StitchOutlinedButton(start, Modifier.testTag("gameSessionAdd").archiveActionSize(), shape = PanelShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), content = label)
            StitchMenu(choosing, { choosing = false }) {
                for (game in games) StitchMenuItem(
                    text = { Text(game.details.edition.ifBlank { game.details.displayTitle }) },
                    onClick = { choosing = false; log(game) }, modifier = Modifier.testTag("gameSessionAdd-" + game.id),
                )
            }
        }
    }
    if (selected != null) {
        val label = stringResource(Res.string.archive_platform_clear)
        StitchChoice(selected = true, removable = true, onClick = clear, modifier = Modifier.testTag("gamePlatformClear")
            .semantics { contentDescription = label },
            label = {
                val name = selected.name.ifBlank { stringResource(Res.string.archive_platform_unassigned) }
                Text(name)
            })
    }
    if (!expanded) return
    if (sessions.isEmpty()) {
        val counter = selected?.holdings?.any { (it.item.minutes ?: 0L) > 0L }
            ?: archive.games.any { (it.storeMinutes ?: 0L) > 0L }
        PlatformDetail(stringResource(if (counter) Res.string.archive_platform_no_history else Res.string.game_no_sessions))
        return
    }
    ShelfRows {
        sessions.take(limit).forEachIndexed { index, session ->
            key(session.id) {
                val owner = owners.getValue(session.id)
                if (index > 0) HorizontalDivider()
                val source = if (games.size > 1 && (compact || sessionPlatform?.games?.size != 1)) {
                    listOf(owner.storeLabels().ifBlank { owner.details.platform }, owner.details.edition)
                        .filter { it.isNotBlank() }.joinToString(" · ")
                } else ""
                SessionLine(session, source, { editSession(owner, session) }, { removeSession(owner, session) })
            }
        }
        if (limit < sessions.size) StitchTextButton({ limit += 20 }, Modifier.testTag("gameMoreHistory")) {
            Text(stringResource(Res.string.record_more))
        }
    }
}

@Composable
private fun SessionLine(session: GameSession, source: String, edit: () -> Unit, remove: () -> Unit) {
    val date = session.dateLabel()
    val duration = mediaDuration(session.minutes.toLong(), DurationStyle.Exact)
    val editLabel = stringResource(Res.string.game_edit_session_action, date, duration)
    val removeLabel = stringResource(Res.string.archive_platform_remove_session, date, duration)
    val compact = LocalShellCompact.current
    Row(Modifier.fillMaxWidth().testTag("gameSession-" + session.id)
        .padding(start = if (compact) 12.dp else 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (compact && session.note.isNotBlank()) Text(session.note, style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(date, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (source.isNotBlank()) PlatformDetail(source)
                if (!compact && session.note.isNotBlank()) Text(session.note, style = MaterialTheme.typography.bodySmall)
            }
        }
        // A tenth of an hour is six minutes. Never round away part of a single session.
        val displayTime = if (session.minutes % 6 != 0) duration else
            mediaDuration(session.minutes.toLong(), if (compact) DurationStyle.Compact else DurationStyle.Standard)
        Text(displayTime,
            Modifier.padding(horizontal = if (compact) 4.dp else 8.dp),
            style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
        StitchIconButton(edit, Modifier.testTag("gameSessionEdit").semantics { contentDescription = editLabel }) {
            StitchIcon(Glyph.Edit, Modifier.size(16.dp))
        }
        StitchIconButton(remove, Modifier.testTag("gameSessionRemove-" + session.id).semantics { contentDescription = removeLabel }) {
            StitchIcon(Glyph.Trash, Modifier.size(16.dp))
        }
    }
}
