package app.momently.data

import app.momently.data.providers.checkedCoverUrl
import app.momently.db.MomentlyDatabase
import app.momently.media.ArtworkSource
import app.momently.media.ArtworkRole
import app.momently.media.GamePage
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.media.OriginalUnavailableException
import app.momently.media.ProviderId
import app.momently.media.inspectArtwork
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable

@Serializable
internal data class PortableLink(
    val kind: String, val owner: String, val provider: String, val id: String,
    val title: String, val description: String, val language: String,
    val source: String, val image: String?,
) {
    fun validate() {
        require(title.isNotBlank() && id.isNotBlank())
        when (ProviderId.valueOf(provider)) {
            ProviderId.TMDB -> error("TMDB snapshots cannot be imported")
            ProviderId.STEAM, ProviderId.IGDB, ProviderId.STEAMGRIDDB -> {
                val page = requireNotNull(GamePage.forProvider(ProviderId.valueOf(provider)))
                val expected = requireNotNull(page.resolve(id))
                require(kind == "GAME" && id == expected.externalId && source == expected.sourceUrl && image == null)
                require(title == expected.title && description.isEmpty() && language == expected.language)
            }
            ProviderId.WIKIDATA -> {
                require(id.matches(Regex("Q[1-9][0-9]{0,17}")) && image == null)
                require(source == "https://www.wikidata.org/wiki/$id")
            }
            ProviderId.MUSICBRAINZ -> {
                require(kind == "MUSIC" && Uuid.parse(id).toString() == id && image == null)
                require(source == "https://musicbrainz.org/recording/$id")
            }
            ProviderId.TVMAZE -> {
                require(kind == "SERIES" && id.toLong() > 0 && source == "https://www.tvmaze.com/shows/$id")
                image?.let { require(checkedCoverUrl(ArtworkSource.TVMAZE, it) == it) }
            }
            ProviderId.FREETOGAME -> {
                require(kind == "GAME" && id.toLong() > 0 && source.matches(Regex("https://www[.]freetogame[.]com/[a-zA-Z0-9_-]+")))
                require(image == null || image == "https://www.freetogame.com/g/$id/thumbnail.jpg")
            }
        }
    }
}

@Serializable
internal data class PortableCover(
    val kind: String, val owner: String, val source: String, val url: String?,
    val width: Long, val height: Long, val original: String?, val role: String = "COVER",
    val sha256: String? = null,
) {
    fun validate(links: Map<Triple<String, String, String>, PortableLink>, requireDigest: Boolean) {
        val type = ArtworkSource.valueOf(source)
        require(type != ArtworkSource.SERVER && type != ArtworkSource.TMDB)
        require(type != ArtworkSource.STEAM && type != ArtworkSource.EPIC)
        require(ArtworkRole.valueOf(role) == ArtworkRole.COVER || type == ArtworkSource.FILE || type == ArtworkSource.URL)
        require(width in 1..4096 && height in 1..4096 && width * height <= 8_000_000)
        if (type == ArtworkSource.FILE) {
            require(url == null)
            val bytes = Base64.decode(requireNotNull(original))
            if (requireDigest || sha256 != null) require(sha256 == bytes.originalDigest())
            val image = inspectArtwork(bytes)
            require(image.width.toLong() == width && image.height.toLong() == height)
            return
        }
        require(original == null && sha256 == null && checkedCoverUrl(type, requireNotNull(url)) == url)
        if (type == ArtworkSource.URL) return
        val album = type == ArtworkSource.COVER_ART_ARCHIVE
        val link = requireNotNull(links[Triple(kind, owner, if (album) "MUSICBRAINZ" else source)])
        if (!album) require(link.image == url)
    }
}

@Serializable
internal data class PortableArtwork(
    val links: List<PortableLink>,
    val covers: List<PortableCover>,
) {
    fun validate(owners: Map<String, Set<String>>, requireDigest: Boolean) {
        val index = links.associateBy { Triple(it.kind, it.owner, it.provider) }
        require(covers.distinctBy { Triple(it.kind, it.owner, it.role) }.size == covers.size)
        val variants = mutableSetOf<Pair<Triple<String, String, String>, String>>()
        for (link in links) {
            val key = Triple(link.kind, link.owner, link.provider)
            require(index.getValue(key).id == link.id)
            val language = if (link.provider == ProviderId.WIKIDATA.name) link.language.lowercase() else ""
            require(variants.add(key to language))
        }
        for (link in links) {
            require(link.owner in owners[link.kind].orEmpty())
            link.validate()
        }
        for (cover in covers) {
            require(cover.owner in owners[cover.kind].orEmpty())
            cover.validate(index, requireDigest)
        }
    }

    fun restore(database: MomentlyDatabase, files: ArtworkFiles, staged: MutableList<String>) {
        val queries = database.enrichmentQueries
        for (link in links) with(link) {
            queries.saveLink(kind, owner, provider, id, title, description, language, source, image)
        }
        for (cover in covers) with(cover) {
            // Never interpret an archive field as a path or fetch any URL during restore.
            val bytes = original?.let { Base64.decode(it) }
            val key = bytes?.let { files.save(true, it).also(staged::add) }
            queries.saveArtwork(kind, owner, role, source, url, width, height, key, null, null)
            if (key != null) database.recordOriginal(key, checkNotNull(bytes))
        }
    }
}

internal fun MomentlyDatabase.portableArtwork(
    files: ArtworkFiles,
    refs: Set<MediaRef>?,
    maxBytes: Int,
    embedFiles: Boolean = true,
): PortableArtwork {
    fun include(kind: String, id: String) = refs == null || MediaRef(MediaKind.valueOf(kind), id) in refs
    val links = enrichmentQueries.exportLinks(::PortableLink).executeAsList().filter { include(it.kind, it.owner) }
    val excluded = if (embedFiles) privateDigests(files) else emptySet()
    var budget = maxBytes
    val covers = enrichmentQueries.exportCovers().executeAsList().mapNotNull { row ->
        if (!include(row.media_kind, row.media_id)) return@mapNotNull null
        if (embedFiles && row.role == ArtworkRole.SCREENSHOT.name) return@mapNotNull null
        val bytes = if (row.art_source == ArtworkSource.FILE.name) {
            if (!embedFiles) return@mapNotNull null
            val bytes = row.file_key?.let { readOriginal(files, it) }
                ?: throw OriginalUnavailableException(
                    MediaRef(MediaKind.valueOf(row.media_kind), row.media_id), ArtworkRole.valueOf(row.role),
                )
            if (bytes.originalDigest() in excluded) return@mapNotNull null
            budget -= (bytes.size + 2) / 3 * 4
            require(budget >= 0)
            bytes
        } else null
        PortableCover(
            row.media_kind, row.media_id, row.art_source, row.url, row.width, row.height,
            bytes?.let { Base64.encode(it) }, row.role, bytes?.originalDigest(),
        )
    }
    return PortableArtwork(links, covers)
}
