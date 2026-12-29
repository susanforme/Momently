package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate

/** Called inside the entry transaction. A malformed or wrong-kind source aborts the entire creation. */
internal fun MomentlyDatabase.attachInitialSource(kind: MediaKind, owner: String, source: MetadataCandidate) {
    with(source) {
        val link = PortableLink(kind.name, owner, provider.name, externalId, title, description, language, sourceUrl, imageUrl)
        link.validate()
        enrichmentQueries.saveLink(
            kind.name, owner, provider.name, externalId, title, description, language, sourceUrl, imageUrl,
        )
    }
}
