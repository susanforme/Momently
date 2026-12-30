package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

enum class GameCatalog(val label: String, val docs: String) {
    WIKI("Wikidata", "https://www.wikidata.org/wiki/Wikidata:Licensing"),
    RAWG("RAWG", "https://rawg.io/apidocs"),
    IGDB("IGDB", "https://api-docs.igdb.com/"),
    MOBY("MobyGames", "https://www.mobygames.com/api/subscribe/"),
    GRID("SteamGridDB", "https://www.steamgriddb.com/profile/preferences/api"),
}

enum class GameFact { DEVELOPER, PUBLISHER, GENRE, RELEASE, PLATFORM, EDITION, OVERVIEW, SCORE }

val GameFact.catalogOnly get() = this == GameFact.OVERVIEW || this == GameFact.SCORE

fun GameFactOrigin.appliesTo(draft: GameDraft) = field.catalogOnly || draft.valueOf(field) == value

fun GameDraft.valueOf(field: GameFact): String = when (field) {
    GameFact.DEVELOPER -> developer
    GameFact.PUBLISHER -> publisher
    GameFact.GENRE -> genre
    GameFact.RELEASE -> releaseDate?.toString().orEmpty()
    GameFact.PLATFORM -> platform
    GameFact.EDITION -> edition
    GameFact.OVERVIEW, GameFact.SCORE -> ""
}

@Serializable
data class CatalogIdentity(val source: GameCatalog, val id: String, val slug: String = "") {
    init {
        require(id.matches(Regex("[1-9][0-9]{0,17}")))
        require(slug.matches(Regex("[a-zA-Z0-9_-]{0,180}")))
        if (source == GameCatalog.IGDB) require(slug.isNotEmpty())
    }

    val credit: String get() = if (source == GameCatalog.MOBY) "Data by MobyGames.com" else source.label

    val page: String get() = when (source) {
        GameCatalog.WIKI -> "https://www.wikidata.org/wiki/Q$id"
        GameCatalog.RAWG -> "https://rawg.io/games/${slug.ifBlank { id }}"
        GameCatalog.IGDB -> "https://www.igdb.com/games/$slug"
        GameCatalog.MOBY -> "https://www.mobygames.com/game/$id/"
        GameCatalog.GRID -> "https://www.steamgriddb.com/game/$id"
    }
}

data class CatalogGame(
    val identity: CatalogIdentity,
    val title: String,
    val original: String = "",
    val platforms: List<String> = emptyList(),
    val released: LocalDate? = null,
    val developer: String = "",
    val publisher: String = "",
    val genre: String = "",
    val edition: String = "",
    val matchedPage: MetadataCandidate? = null,
    val overview: String = "",
    val scoreTenths: Int? = null,
) {
    fun missingIn(draft: GameDraft, origins: List<GameFactOrigin> = emptyList()): Map<GameFact, String> = mapOf(
        GameFact.DEVELOPER to developer,
        GameFact.PUBLISHER to publisher,
        GameFact.GENRE to genre,
        GameFact.RELEASE to released?.toString().orEmpty(),
        GameFact.PLATFORM to platforms.singleOrNull().orEmpty(),
        GameFact.EDITION to edition,
        GameFact.OVERVIEW to overview,
        GameFact.SCORE to scoreTenths?.let { "${it / 10}.${it % 10}" }.orEmpty(),
    ).filter { (field, value) ->
        value.isNotBlank() && draft.valueOf(field).isBlank() &&
            origins.none { it.field == field && it.appliesTo(draft) }
    }

    /** Ranking helps the user review ambiguous titles. It never establishes identity. */
    fun relevanceTo(draft: GameDraft): Int =
        (if (listOf(title, original).any { it.equals(draft.title, true) }) 8 else 0) +
            (if (platforms.any { it.equals(draft.platform, true) }) 4 else 0) +
            (if (released != null && released.year == draft.releaseDate?.year) 2 else 0) +
            (if (edition.isNotBlank() && edition.equals(draft.edition, true)) 1 else 0)
}

@Serializable
data class GameFactOrigin(
    val identity: CatalogIdentity, val field: GameFact, val value: String,
    val originalTitle: String, val savedAtMillis: Long,
) {
    init {
        require(identity.source != GameCatalog.GRID && savedAtMillis > 0)
        require(value.isNotBlank() && value.length <= 4096 && value.none(Char::isISOControl))
        if (field.catalogOnly) require(identity.source == GameCatalog.IGDB || identity.source == GameCatalog.RAWG)
        if (field == GameFact.SCORE) require(value.matches(Regex("([0-9][.][0-9]|10[.]0)")))
        require(originalTitle.isNotBlank() && originalTitle.length <= 2048 && originalTitle.none(Char::isISOControl))
    }
}

interface GameCatalogStore {
    fun origins(gameId: String): Flow<List<GameFactOrigin>>
    suspend fun fill(expected: Game, candidate: CatalogGame, fields: Set<GameFact>)
}

enum class GridRole(val route: String, val assetPath: String) {
    COVER("grids", "grid"), BACKDROP("heroes", "hero"), LOGO("logos", "logo"), ICON("icons", "icon"),
}

/** Session-only references. No permission to persist, sync or export the binary is inferred. */
data class GridImage(
    val game: CatalogIdentity, val id: String, val role: GridRole, val author: String,
    val width: Int?, val height: Int?, val url: String, val language: String = "und",
) {
    val canPersist: Boolean get() = false
    val sourcePage get() = "https://www.steamgriddb.com/${role.assetPath}/$id"
}
