package app.momently

import androidx.compose.animation.core.snap
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import app.momently.resources.Res
import app.momently.resources.working_static
import org.jetbrains.compose.resources.stringResource

internal val LocalSystemReducedMotion = staticCompositionLocalOf<Boolean?> { null }
internal val LocalReducedMotion = staticCompositionLocalOf { false }

internal object StillMotion : MotionScheme {
    override fun <T> defaultSpatialSpec() = snap<T>()
    override fun <T> fastSpatialSpec() = snap<T>()
    override fun <T> slowSpatialSpec() = snap<T>()
    override fun <T> defaultEffectsSpec() = snap<T>()
    override fun <T> fastEffectsSpec() = snap<T>()
    override fun <T> slowEffectsSpec() = snap<T>()
}

// Keep determinate progress intact. A static label avoids suggesting a false percentage.
@Composable
internal fun BusyBar(modifier: Modifier = Modifier) {
    if (LocalReducedMotion.current) {
        Text(stringResource(Res.string.working_static),
            modifier.progressSemantics().semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelMedium)
    } else LinearProgressIndicator(modifier)
}

@Composable
internal fun BusySpinner(modifier: Modifier = Modifier) {
    if (LocalReducedMotion.current) {
        val label = stringResource(Res.string.working_static)
        Text("…", modifier.progressSemantics().semantics { contentDescription = label })
    } else CircularProgressIndicator(modifier)
}
