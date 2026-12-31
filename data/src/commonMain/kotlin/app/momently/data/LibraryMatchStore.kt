package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.media.EnrichmentStore
import app.momently.media.GamePage
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.media.MetadataCandidate
import app.momently.media.ProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** Only the title and local disambiguation hints, never notes, account IDs or viewing history. */
data class MatchTarget(
    val ref: MediaRef,
    val title: String,
    val year: Int? = null,
    val platform: String? = null,
    val edition: String? = null,
    val wikiId: String? = null,
)

suspend fun EnrichmentStore.matchTargets(): List<MatchTarget> =
    (this as? SqlEnrichment)?.libraryMatches?.scan().orEmpty()

suspend fun EnrichmentStore.linkMatch(target: MatchTarget, candidate: MetadataCandidate) =
    checkNotNull(this as? SqlEnrichment).libraryMatches.attach(target, candidate)

internal class LibraryMatchStore(private val db: MomentlyDatabase) {
    private val queries = db.libraryMatchesQueries

    private fun targets(ref: MediaRef? = null) =
        queries.matchableTargets(ref?.kind?.name.orEmpty(), ref?.id.orEmpty()) { kind, id, title, year, platform, edition, wikiId ->
            MatchTarget(MediaRef(MediaKind.valueOf(kind), id), title, year?.toInt(),
                platform.takeIf { it.isNotBlank() }, edition.takeIf { it.isNotBlank() }, wikiId)
        }

    suspend fun scan() = withContext(Dispatchers.IO) {
        targets().executeAsList().filter { it.title.isNotBlank() }
    }

    suspend fun attach(target: MatchTarget, candidate: MetadataCandidate) = withContext(Dispatchers.IO) {
        val ref = target.ref
        require(target.title.isNotBlank() && candidate.title.isNotBlank())
        val source = when (candidate.provider) {
            ProviderId.TMDB -> candidate.also { require(it.screen?.complete == true) }
            ProviderId.STEAM -> {
                // The search result's localized title is for display only.
                val page = requireNotNull(GamePage.Steam.resolve(candidate.externalId))
                require(page.copy(title = candidate.title) == candidate)
                page
            }
            else -> candidate
        }
        db.transaction {
            check(targets(ref).executeAsOneOrNull() == target)
            check(target.wikiId == null || source.provider != ProviderId.WIKIDATA)
            if (source.provider == ProviderId.STEAM) {
                check(!queries.conflictingSteamHolding(ref.id, source.externalId).executeAsOne())
            }
            // Reuse the same kind, provider, duplicate and game edition checks as creating an entry.
            // No changes to personal records, selected artwork or explicit cover removal.
            db.attachInitialSource(ref.kind, ref.id, source)
        }
    }
}
