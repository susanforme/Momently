package app.momently

import androidx.compose.runtime.staticCompositionLocalOf
import java.nio.file.Path
import kotlinx.coroutines.flow.StateFlow

enum class MoveOutcome { NONE, OPENED_COPY, KEPT_SOURCE, RESTORED, ROLLBACK_FAILED }

data class DesktopMoveStatus(
    val pending: Path? = null, val outcome: MoveOutcome = MoveOutcome.NONE,
    val rollback: Boolean = false, val unmatched: Int = 0, val leftover: Path? = null,
)

/** A request applies before opening the next desktop session. Null cancels a pending request. */
interface DesktopMove {
    val status: StateFlow<DesktopMoveStatus>
    suspend fun request(target: Path?)
}

val LocalDesktopMove = staticCompositionLocalOf<DesktopMove?> { null }
