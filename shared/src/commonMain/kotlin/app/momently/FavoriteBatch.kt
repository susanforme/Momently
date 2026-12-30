package app.momently

import androidx.compose.runtime.*
import app.momently.media.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class ReviewField {
    Favorite, Position, Rating;

    fun accepts(kind: MediaKind) = kind == MediaKind.MOVIE || (kind == MediaKind.SERIES && this != Position)
}
internal enum class PositionRisk { Clear, Rewind }
internal enum class FavoriteStage { Ready, Reading, Review, Writing, Complete, Stopped, Failed }

/** One explicit request for a fixed account and the rows matching the user's filters. */
internal class FavoriteBatch(
    val profile: ServerProfile,
    rows: List<ServerBinding>,
    private val compare: suspend (ServerProfile, ServerBinding) -> FavoriteReview,
    private val write: suspend (ServerProfile, FavoriteReview, SyncDirection) -> Unit,
    val field: ReviewField = ReviewField.Favorite,
) {
    private val snapshot = rows.filter { field.accepts(it.ref.kind) }
    val canPush = field == ReviewField.Favorite || profile.kind == ServerKind.JELLYFIN
    var ignored by mutableIntStateOf(0)
        private set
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
            if (field == ReviewField.Rating && profile.kind != ServerKind.JELLYFIN) {
                throw ServerFailure(ServerError.UNSUPPORTED)
            }
            if (snapshot.any { it.profileId != profile.id } ||
                snapshot.distinctBy { it.remoteId }.size != total) stale()
            val changes = mutableListOf<FavoriteReview>()
            for (row in snapshot) {
                currentCoroutineContext().ensureActive()
                if (stage != FavoriteStage.Reading) return@guarded
                current = row
                val review = compare(profile, row)
                if (review.binding != row) stale()
                when (different(review)) {
                    true -> changes += review
                    false -> Unit
                    null -> ignored++
                }
                checked++
            }
            if (stage != FavoriteStage.Reading) return@guarded
            current = null
            differences = changes
            stage = FavoriteStage.Review
        }
    }

    // A batch never guesses an empty rating, rounds an unsupported score or
    // treats a missing position as the start of a movie.
    private fun different(review: FavoriteReview): Boolean? = when (field) {
        ReviewField.Favorite -> review.remoteFavorite != review.binding.localFavorite
        ReviewField.Position -> {
            val local = review.binding.localPositionTicks
            val remote = review.positionTicks
            if (local == null || remote == null || local < 0 || remote < 0) null else local != remote
        }
        ReviewField.Rating -> {
            val local = review.binding.localRating
            val remote = review.remoteRating
            if (review.ratingUnsupported || local == null || remote == null || local !in 0..20 || remote !in 0..20) {
                null
            } else local != remote
        }
    }

    fun direction(review: FavoriteReview) = choices[review.binding.remoteId]

    fun risk(review: FavoriteReview): PositionRisk? {
        if (field != ReviewField.Position) return null
        val pull = when (direction(review)) {
            SyncDirection.PULL -> true
            SyncDirection.PUSH -> false
            null -> return null
        }
        val local = review.binding.localPositionTicks ?: return null
        val remote = review.positionTicks ?: return null
        val target = if (pull) remote else local
        return when {
            target == 0L -> PositionRisk.Clear
            target < (if (pull) local else remote) -> PositionRisk.Rewind
            else -> null
        }
    }

    fun choose(review: FavoriteReview, direction: SyncDirection?) {
        if (stage != FavoriteStage.Review || pending || differences.none { it === review }) return
        if (direction == SyncDirection.PUSH && !canPush) return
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
                // Revalidate the entire snapshot even though only one field is authorized.
                val fresh = compare(profile, preview.binding)
                if (fresh != preview || different(fresh) != true) stale()
                if (!canPush && direction == SyncDirection.PUSH) throw ServerFailure(ServerError.UNSUPPORTED)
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

internal fun ServerManager.reviewBatch(
    profile: ServerProfile, rows: List<ServerBinding>, field: ReviewField,
) = FavoriteBatch(
    profile, rows, this::compare,
    write = { owner, fresh, direction ->
        when (field) {
            ReviewField.Favorite -> syncFavorite(owner, fresh, direction)
            ReviewField.Position -> syncField(owner, fresh, PlaybackField.POSITION, direction)
            ReviewField.Rating -> syncField(owner, fresh, PlaybackField.RATING, direction)
        }
    },
    field = field,
)
