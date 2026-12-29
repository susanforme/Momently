package app.momently.data

import app.momently.data.providers.checkedCoverUrl
import app.momently.db.MomentlyDatabase
import app.momently.media.ArtworkSource
import app.momently.media.ArtworkRole
import app.momently.media.MAX_BACKUP_BYTES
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
) {
    fun validate(links: Map<Triple<String, String, String>, PortableLink>) {
        val type = ArtworkSource.valueOf(source)
        require(type != ArtworkSource.SERVER)
        require(ArtworkRole.valueOf(role) == ArtworkRole.COVER || type == ArtworkSource.FILE || type == ArtworkSource.URL)
        require(width in 1..4096 && height in 1..4096 && width * height <= 8_000_000)
        if (type == ArtworkSource.FILE) {
            require(url == null)
            val image = inspectArtwork(Base64.decode(requireNotNull(original)))
            require(image.width.toLong() == width && image.height.toLong() == height)
            return
        }
        require(original == null && checkedCoverUrl(type, requireNotNull(url)) == url)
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
    fun validate(owners: Map<String, Set<String>>) {
        val index = links.associateBy { Triple(it.kind, it.owner, it.provider) }
        require(index.size == links.size && covers.distinctBy { Triple(it.kind, it.owner, it.role) }.size == covers.size)
        for (link in links) {
            require(link.owner in owners[link.kind].orEmpty())
            link.validate()
        }
        for (cover in covers) {
            require(cover.owner in owners[cover.kind].orEmpty())
            cover.validate(index)
        }
    }

    fun restore(database: MomentlyDatabase, files: ArtworkFiles, staged: MutableList<String>) {
        val queries = database.enrichmentQueries
        for (link in links) with(link) {
            queries.saveLink(kind, owner, provider, id, title, description, language, source, image)
        }
        for (cover in covers) with(cover) {
            // Never interpret an archive field as a path or fetch any URL during restore.
            val key = original?.let { files.save(true, Base64.decode(it)).also(staged::add) }
            queries.saveArtwork(kind, owner, role, source, url, width, height, key, null, null)
        }
    }
}

internal fun MomentlyDatabase.portableArtwork(files: ArtworkFiles): PortableArtwork {
    val links = enrichmentQueries.exportLinks(::PortableLink).executeAsList()
    var budget = MAX_BACKUP_BYTES
    val covers = enrichmentQueries.exportCovers().executeAsList().map { row ->
        val original = if (row.art_source == ArtworkSource.FILE.name) {
            val bytes = checkNotNull(files.read(true, checkNotNull(row.file_key)))
            budget -= (bytes.size + 2) / 3 * 4
            require(budget >= 0)
            Base64.encode(bytes)
        } else null
        PortableCover(row.media_kind, row.media_id, row.art_source, row.url, row.width, row.height, original, row.role)
    }
    return PortableArtwork(links, covers)
}
