package app.momently

import androidx.compose.runtime.*
import app.momently.media.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class FavoriteStage { Ready, Reading, Review, Writing, Complete, Stopped, Failed }

/** One explicit request for a fixed account and the rows matching the user's filters. */
internal class FavoriteBatch(
    val profile: ServerProfile,
    rows: List<ServerBinding>,
    private val compare: suspend (ServerProfile, ServerBinding) -> FavoriteReview,
    private val write: suspend (ServerProfile, FavoriteReview, SyncDirection) -> Unit,
) {
    private val snapshot = rows.toList()
    val total get() = snapshot.size
    var stage by mutableStateOf(FavoriteStage.Ready)
        private set
    var differences by mutableStateOf<List<FavoriteReview>>(emptyList())
        private set
    private val choices = mutableStateMapOf<String, SyncDirection>()
    val count get() = choices.size
    val pushes get() = choices.values.count { it == SyncDirection.PUSH }
    var pending by mutableStateOf(false)
        private set
    var checked by mutableIntStateOf(0)
        private set
    var applied by mutableIntStateOf(0)
        private set
    var current by mutableStateOf<ServerBinding?>(null)
        private set
    var failure by mutableStateOf<ServerError?>(null)
        private set
    var stopRequested by mutableStateOf(false)
        private set
    var uncertain by mutableStateOf(false)
        private set

    private fun stale(): Nothing = throw ServerFailure(ServerError.STALE)

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = (error as? ServerFailure)?.reason
            stage = FavoriteStage.Failed
        }
    }

    suspend fun scan() {
        if (stage != FavoriteStage.Ready) return
        stage = FavoriteStage.Reading
        guarded {
            if (snapshot.any { it.profileId != profile.id } ||
                snapshot.distinctBy { it.remoteId }.size != total) stale()
            val changes = mutableListOf<FavoriteReview>()
            for (row in snapshot) {
                currentCoroutineContext().ensureActive()
                if (stage != FavoriteStage.Reading) return@guarded
                current = row
                val review = compare(profile, row)
                if (review.binding != row) stale()
                if (review.remoteFavorite != row.localFavorite) changes += review
                checked++
            }
            if (stage != FavoriteStage.Reading) return@guarded
            current = null
            differences = changes
            stage = FavoriteStage.Review
        }
    }

    fun direction(review: FavoriteReview) = choices[review.binding.remoteId]

    fun choose(review: FavoriteReview, direction: SyncDirection?) {
        if (stage != FavoriteStage.Review || pending || differences.none { it === review }) return
        val id = review.binding.remoteId
        if (direction == null) choices.remove(id) else choices[id] = direction
    }

    fun ask() {
        if (stage == FavoriteStage.Review && count > 0) pending = true
    }

    fun dismiss() { pending = false }

    fun stop() { stopRequested = true }

    fun disconnected() {
        pending = false
        if (stage == FavoriteStage.Writing) stop()
        else if (stage in listOf(FavoriteStage.Ready, FavoriteStage.Reading, FavoriteStage.Review)) {
            failure = ServerError.OFFLINE
            stage = FavoriteStage.Failed
        }
    }

    suspend fun confirm() {
        if (!pending || stage != FavoriteStage.Review) return
        pending = false
        stage = FavoriteStage.Writing
        guarded {
            for (preview in differences) {
                val direction = direction(preview) ?: continue
                if (stopRequested) break
                currentCoroutineContext().ensureActive()
                current = preview.binding
                // The manager accepts only the exact latest review for this session.
                // Compare all fields, including playback, but never write any of them here.
                val fresh = compare(profile, preview.binding)
                if (fresh != preview) stale()
                currentCoroutineContext().ensureActive()
                if (stopRequested) break
                uncertain = direction == SyncDirection.PUSH
                write(profile, fresh, direction)
                uncertain = false
                applied++
            }
            current = null
            stage = if (applied == count) FavoriteStage.Complete else FavoriteStage.Stopped
        }
    }
}
