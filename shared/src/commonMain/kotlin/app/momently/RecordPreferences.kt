package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

// Personal ratings are stored in half points out of ten. Keep quarter stars exact.
internal enum class RatingScale(val tag: String, val maximum: Int) {
    Points("ratingTenPoints", 10), Stars("ratingFiveStars", 5);

    fun number(value: Int, decimal: Boolean = false): String {
        val result = if (this == Stars) (value / 4.0).toString().removeSuffix(".0") else ratingText(value)
        return if (decimal && '.' !in result) "$result.0" else result
    }

    fun label(value: Int, decimal: Boolean = false, compact: Boolean = false): String =
        number(value, decimal) + (if (compact) "/" else " / ") + maximum
}

@Stable
internal class RecordDisplay(private val store: AppearanceStore) {
    private fun read(key: String) = runCatching { store.read("records.$key") }.getOrNull()
    private var unsaved by mutableStateOf(emptySet<String>())
    val temporary get() = unsaved.isNotEmpty()
    var relative by mutableStateOf(read("relative") != "false")
        private set
    var marquee by mutableStateOf(read("marquee") != "false")
        private set
    var scale by mutableStateOf(if (read("scale") == "5") RatingScale.Stars else RatingScale.Points)
        private set

    private fun save(key: String, value: String) {
        val success = runCatching { store.write("records.$key", value) }.isSuccess
        unsaved = if (success) unsaved - key else unsaved + key
    }

    fun changeRelative(value: Boolean) {
        relative = value
        save("relative", value.toString())
    }

    fun changeMarquee(value: Boolean) {
        marquee = value
        save("marquee", value.toString())
    }

    fun changeScale(value: RatingScale) {
        scale = value
        save("scale", value.maximum.toString())
    }
}

internal val personalRatingScale: RatingScale
    @Composable get() = LocalAppearance.current?.records?.scale ?: RatingScale.Points

internal val allowTitleMarquee: Boolean
    @Composable get() = !LocalReducedMotion.current && LocalAppearance.current?.records?.marquee != false

@Composable
internal fun RecordPreferences(enabled: Boolean) {
    val preferences = LocalAppearance.current?.records ?: return
    RecordDisplayToggle("relativeTime", stringResource(Res.string.records_relative_time),
        preferences.relative, enabled, stringResource(Res.string.records_relative_example), preferences::changeRelative)
    HorizontalDivider()
    val options = listOf(
        RatingScale.Points.tag to stringResource(Res.string.records_ten_points),
        RatingScale.Stars.tag to stringResource(Res.string.records_five_stars),
    )
    SettingsSegments(stringResource(Res.string.records_rating_scale), options, preferences.scale.tag, enabled = enabled) { tag ->
        preferences.changeScale(RatingScale.entries.first { it.tag == tag })
    }
    if (!LocalShellCompact.current) {
        HorizontalDivider()
        RecordDisplayToggle("titleMarquee", stringResource(Res.string.records_marquee),
            preferences.marquee, enabled, change = preferences::changeMarquee)
    }
    if (preferences.temporary) Text(stringResource(Res.string.language_temporary),
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun RecordDisplayToggle(
    tag: String, label: String, checked: Boolean, enabled: Boolean, detail: String? = null, change: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change)
        .heightIn(min = 48.dp).padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 12.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Box(Modifier.size(44.dp, 24.dp)
            .background(if (checked) colors.primary else colors.surfaceContainerHighest, CircleShape).padding(4.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
            Spacer(Modifier.size(16.dp).background(if (checked) colors.onPrimary else colors.onSurfaceVariant, CircleShape))
        }
    }
}
