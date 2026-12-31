package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.data.providers.checkedCoverUrl
import app.momently.media.ArtworkSource
import app.momently.media.ProviderId
import app.momently.media.AlreadyLinked
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate

/** Called inside the entry transaction. A malformed or wrong-kind source aborts the entire creation. */
internal fun MomentlyDatabase.attachInitialSource(kind: MediaKind, owner: String, source: MetadataCandidate) {
    with(source) {
        if (provider == ProviderId.TMDB) {
            saveScreen(kind, owner, source)
            return
        }
        val link = PortableLink(kind.name, owner, provider.name, externalId, title, description, language, sourceUrl, imageUrl)
        link.validate()
        checkIdentity(kind, owner, provider, externalId)
        enrichmentQueries.saveLink(
            kind.name, owner, provider.name, externalId, title, description, language, sourceUrl, imageUrl,
        )
    }
}

private const val SCREEN_CACHE_MS = 150L * 24 * 60 * 60 * 1000

/** Only a confirmed catalog identity and its expiring snapshot are written here. */
internal fun MomentlyDatabase.saveScreen(kind: MediaKind, owner: String, match: MetadataCandidate) {
    val path = when (kind) {
        MediaKind.MOVIE -> "movie"
        MediaKind.SERIES -> "tv"
        else -> throw IllegalArgumentException()
    }
    with(match) {
        require(provider == ProviderId.TMDB && title.isNotBlank() && language in listOf("zh-CN", "en-US"))
        require(externalId.matches(Regex("[1-9][0-9]{0,17}")))
        require(sourceUrl == "https://www.themoviedb.org/$path/$externalId")
        imageUrl?.let { require(checkedCoverUrl(ArtworkSource.TMDB, it) == it) }
        val info = requireNotNull(screen)
        if (enrichmentQueries.candidateOwners(kind.name, provider.name, listOf(externalId))
                .executeAsList().any { it.media_id != owner }) throw AlreadyLinked()
        enrichmentQueries.saveScreen(kind.name, owner, externalId, title, description, language,
            sourceUrl, imageUrl, info.encode(), artworkNow() + SCREEN_CACHE_MS)
    }
}

internal fun MomentlyDatabase.checkIdentity(kind: MediaKind, owner: String, provider: ProviderId, externalId: String) {
    val existing = enrichmentQueries.candidateOwners(kind.name, provider.name, listOf(externalId)).executeAsList()
    if (existing.any { it.media_id != owner && (kind != MediaKind.GAME ||
            enrichmentQueries.sameGameEdition(owner, it.media_id).executeAsOneOrNull() != null) }) {
        throw AlreadyLinked()
    }
}
