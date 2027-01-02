package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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

internal enum class ReviewTab { Changes, Scope, Logs }

@Composable
internal fun SyncReviewFrame(modifier: Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    if (compact) {
        Box(modifier) { content() }
    } else {
        Box(modifier.background(colors.onSurface.copy(alpha = .4f)).padding(24.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 672.dp).fillMaxWidth().heightIn(max = 624.dp).fillMaxHeight().testTag("syncWorkspace"),
                color = colors.surfaceContainerLowest, shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = 12.dp) {
                content()
            }
        }
    }
}

@Composable
internal fun ReviewTabs(current: ReviewTab, conflicts: Int, enabled: Boolean, select: (ReviewTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.align(Alignment.BottomCenter), color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().stitchHorizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            for (tab in ReviewTab.entries) {
                val selected = tab == current
                val title = when (tab) {
                    ReviewTab.Changes -> stringResource(Res.string.stitch_settings_source_conflicts) + " ($conflicts)"
                    ReviewTab.Scope -> stringResource(Res.string.stitch_settings_source_tab_scope)
                    ReviewTab.Logs -> stringResource(Res.string.stitch_settings_source_logs)
                }
                Column(Modifier.width(IntrinsicSize.Max).testTag("syncTab-" + tab.name).selectable(selected, enabled, Role.Tab) { select(tab) }) {
                    Text(title, Modifier.padding(vertical = 12.dp),
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    HorizontalDivider(thickness = if (selected) 2.dp else 1.dp,
                        color = if (selected) colors.primary else colors.outlineVariant)
                }
            }
        }
    }
}

@Composable
internal fun ReviewSupplement(
    tab: ReviewTab, manager: ServerManager, profile: ServerProfile, rows: List<ServerBinding>?,
    openSettings: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().stitchVerticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ProfileLabel(profile)
        if (tab == ReviewTab.Scope) {
            SettingsSection(Res.string.stitch_settings_source_linked) {
                listOf(MediaKind.MOVIE to Res.string.server_movie, MediaKind.SERIES to Res.string.server_series)
                    .forEachIndexed { index, (kind, label) ->
                        if (index > 0) HorizontalDivider()
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            if (rows != null) Text(rows.count { it.ref.kind == kind }.toString(),
                                style = MaterialTheme.typography.titleSmall)
                        }
                    }
            }
            Text(stringResource(Res.string.settings_scope), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            if (openSettings != null) SettingsAction(stringResource(Res.string.settings_action), "syncOpenSettings",
                Glyph.Settings, click = openSettings)
        } else {
            val reports by produceState<Result<List<SyncReport>>?>(null, manager, profile, rows) {
                value = try {
                    Result.success(manager.status(profile).history.sortedByDescending { it.at })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Result.failure(failure)
                }
            }
            Text(stringResource(Res.string.settings_privacy), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            val history = reports?.getOrNull()
            when {
                reports == null -> BusyBar(Modifier.fillMaxWidth())
                history == null -> Text(stringResource(Res.string.settings_status_failed), color = colors.error)
                history.isEmpty() -> Text(stringResource(Res.string.settings_empty), Modifier.testTag("syncLogsEmpty"))
                else -> history.take(10).forEachIndexed { i, report -> ReportCard(report, "syncLog-" + i) }
            }
        }
    }
}

@Composable
internal fun ReviewComparison(local: String, remote: String?, snapshot: Boolean) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 416.dp * layoutFontScale
        @Composable
        fun side(title: String, detail: String, modifier: Modifier) {
            Surface(modifier, shape = PanelShape, color = colors.surfaceContainerLow,
                border = BorderStroke(1.dp, colors.outlineVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    Text(detail, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val here = stringResource(Res.string.stitch_settings_source_local)
        val there = stringResource(if (snapshot) Res.string.stitch_settings_source_snapshot else Res.string.stitch_settings_source_remote)
        if (stack || remote == null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            side(here, local, Modifier.fillMaxWidth())
            if (remote != null) side(there, remote, Modifier.fillMaxWidth())
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            side(here, local, Modifier.weight(1f))
            side(there, remote, Modifier.weight(1f))
        }
    }
}
