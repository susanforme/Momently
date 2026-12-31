package app.momently.data

import app.momently.media.GamePage
import app.momently.media.ProviderId
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable

@Serializable
internal data class WorkAliasRow(val kind: String, val mediaId: String, val alias: String)

@Serializable
internal data class WorkIdentityRow(
    val kind: String, val mediaId: String, val provider: String, val externalId: String,
) {
    val slot get() = Triple(kind, mediaId, provider)

    fun validate() {
        val id = externalId
        val source = ProviderId.valueOf(provider)
        require(when (source) {
            ProviderId.TMDB -> kind in setOf("MOVIE", "SERIES") && numeric.matches(id)
            ProviderId.TVMAZE -> kind == "SERIES" && numeric.matches(id)
            ProviderId.FREETOGAME -> kind == "GAME" && numeric.matches(id)
            ProviderId.WIKIDATA -> item.matches(id)
            ProviderId.MUSICBRAINZ -> kind == "MUSIC" && Uuid.parse(id).toString() == id
            ProviderId.STEAM, ProviderId.IGDB, ProviderId.STEAMGRIDDB ->
                kind == "GAME" && GamePage.forProvider(source)?.resolve(id)?.externalId == id
        })
    }

    companion object {
        private val numeric = Regex("[1-9][0-9]{0,17}")
        private val item = Regex("Q[1-9][0-9]{0,17}")
    }
}

internal data class ScopedIdentity(
    val kind: String, val provider: String, val id: String, val platform: String, val edition: String, val roles: String,
)

internal fun scopedIdentity(kind: String, provider: String, id: String, platform: String?, edition: String?, roles: String?) =
    ScopedIdentity(kind, provider, id, platform.orEmpty().trim().lowercase(), edition.orEmpty().trim().lowercase(), roles.orEmpty())

internal fun Iterable<String>.roleKey() = distinct().sorted().joinToString("") { "$it," }
