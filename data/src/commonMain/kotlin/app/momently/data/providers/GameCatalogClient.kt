package app.momently.data.providers

import app.momently.data.privateHttpClient
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

private const val GRID = "https://www.steamgriddb.com/api/v2"
private const val RAWG = "https://api.rawg.io/api/games"
private const val MOBY = "https://api.mobygames.com/v2/games"
private const val IGDB = "https://api.igdb.com/v4/games"
private const val LIMIT = 1_048_576L
private val gates = GameCatalog.entries.associateWith { RequestGate(if (it == GameCatalog.MOBY) 5100 else 400) }
private val validKey = Regex("[A-Za-z0-9._~-]{8,1024}")

/** One panel owns a client. Credentials are supplied per operation and never retained. */
class GameCatalogClient internal constructor(create: () -> HttpClient) {
    constructor() : this({
        privateHttpClient {
            followRedirects = false
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 10_000
            }
        }
    })

    private val client = lazy(create)
    fun close() { if (client.isInitialized()) client.value.close() }

    suspend fun search(
        source: GameCatalog, term: String, key: String,
        clientId: String = "", prior: CatalogIdentity? = null, page: MetadataCandidate? = null, language: String = "en",
    ): List<CatalogGame> = withContext(Dispatchers.Default) {
        if (source == GameCatalog.MOBY && key.isEmpty()) return@withContext mobyGames(term)
        val text = term.trim()
        require(text.length in 1..256 && text.none(Char::isISOControl))
        require(prior == null || prior.source == source)
        if (page != null) require(GamePage.forProvider(page.provider)?.resolve(page.externalId) == page)
        val rows = when (source) {
            GameCatalog.WIKI -> {
                val matched = requireNotNull(page)
                loadWikiGames(ProviderTransport(client.value), matched, language).map { result ->
                    CatalogGame(CatalogIdentity(source, result.externalId.removePrefix("Q")),
                        result.title, matchedPage = matched)
                }.filter { prior == null || it.identity == prior }
            }
            GameCatalog.RAWG -> if (prior != null) {
                listOf(details(prior, key))
            } else {
                fetch(source, RAWG, key, mapOf("search" to text, "page_size" to "12"))
                    .results("results").mapNotNull(::rawgGame).toList()
            }
            GameCatalog.IGDB -> {
                require(clientId.matches(validKey))
                val filter = when {
                    prior != null -> "where id = ${prior.id};"
                    page?.provider == ProviderId.IGDB -> "where slug = \"${page.externalId}\";"
                    else -> {
                        val escaped = text.replace("\\", "\\\\").replace("\"", "\\\"")
                        "search \"$escaped\";"
                    }
                }
                val body = "fields name,slug,summary,rating,rating_count,version_title,platforms.name,genres.name,first_release_date," +
                    "involved_companies.company.name,involved_companies.developer,involved_companies.publisher; " +
                    "$filter limit 12;"
                fetch(source, IGDB, key, clientId = clientId, body = body).results()
                    .mapNotNull(::igdbGame).filter {
                        (prior == null || it.identity.id == prior.id) &&
                            (page?.provider != ProviderId.IGDB || it.identity.slug == page.externalId)
                    }.toList()
            }
            GameCatalog.GRID -> {
                val path = when (page?.provider) {
                    ProviderId.STEAM -> "games/steam/${page.externalId}"
                    ProviderId.STEAMGRIDDB -> "games/id/${page.externalId}"
                    else -> {
                        require(text != "." && text != "..")
                        "search/autocomplete/${text.encodeURLPathPart()}"
                    }
                }
                gridGames(fetch(source, "$GRID/$path", key).jsonObject).filter {
                    page?.provider != ProviderId.STEAMGRIDDB || it.identity.id == page.externalId
                }
            }
            GameCatalog.MOBY -> {
                val filter = when {
                    prior != null -> "id" to prior.id
                    page?.provider == ProviderId.STEAM -> "steam_app_id" to page.externalId
                    else -> "title" to text
                }
                val fields = "game_id,title,genres,developers,publishers,platforms,release_date"
                val response = fetch(source, MOBY, key, mapOf(filter, "include" to fields, "limit" to "10"))
                mobyResponse(response).filter { prior == null || it.identity.id == prior.id }
                    .map { if (filter.first == "steam_app_id") it.copy(matchedPage = page) else it }
            }
        }
        rows.distinctBy { it.identity.id }.take(12)
    }

    suspend fun wikiDetails(candidate: CatalogGame, language: String): CatalogGame = withContext(Dispatchers.Default) {
        require(candidate.identity.source == GameCatalog.WIKI)
        val facts = loadWikiFacts(ProviderTransport(client.value), MediaKind.GAME, "Q${candidate.identity.id}", language)
        check(candidate.matchedPage in facts.gamePages)
        candidate.copy(
            developer = facts.developers.joinToString(" / "), publisher = facts.publishers.joinToString(" / "),
            genre = facts.genres.joinToString(" / "), platforms = facts.platforms,
            original = facts.originalTitles.firstOrNull().orEmpty(), released = facts.dates.firstOrNull(),
        )
    }

    suspend fun details(identity: CatalogIdentity, key: String): CatalogGame = withContext(Dispatchers.Default) {
        require(identity.source == GameCatalog.RAWG)
        val game = rawgGame(fetch(GameCatalog.RAWG, "$RAWG/${identity.id}", key).jsonObject)
        checkNotNull(game).also { check(it.identity.id == identity.id) }
    }

    suspend fun images(identity: CatalogIdentity, role: GridRole, key: String): List<GridImage> =
        withContext(Dispatchers.Default) {
            require(identity.source == GameCatalog.GRID)
            val args = mapOf("types" to "static", "nsfw" to "false", "epilepsy" to "false", "humor" to "false")
            val route = "$GRID/${role.route}/game/${identity.id}"
            gridImages(identity, role, fetch(GameCatalog.GRID, route, key, args).jsonObject)
        }

    private suspend fun fetch(
        source: GameCatalog, url: String, key: String, params: Map<String, String> = emptyMap(),
        clientId: String? = null, body: String? = null,
    ): JsonElement {
        val accepted = if (source == GameCatalog.MOBY) Regex("[A-Za-z0-9._~+/=-]{8,1024}") else validKey
        if (!accepted.matches(key)) throw ProviderAccessException()
        return try {
            gates.getValue(source).read {
                client.value.prepareRequest(url) {
                    header(HttpHeaders.Accept, "application/json")
                    when (source) {
                        GameCatalog.RAWG -> parameter("key", key)
                        GameCatalog.MOBY -> header("api_key", key)
                        else -> header(HttpHeaders.Authorization, "Bearer $key")
                    }
                    if (clientId != null) header("Client-ID", clientId)
                    params.forEach { (name, value) -> parameter(name, value) }
                    if (body != null) {
                        method = HttpMethod.Post
                        contentType(ContentType.Text.Plain)
                        setBody(body)
                    }
                }.execute { response ->
                    when (response.status.value) {
                        401, 403 -> throw ProviderAccessException()
                        429, 503 -> throw ProviderBusyException()
                        200 -> Unit
                        else -> error("Game catalog unavailable")
                    }
                    check(response.contentType()?.withoutParameters() == ContentType.Application.Json)
                    response.contentLength()?.let { check(it in 1..LIMIT) }
                    val bytes = response.bodyAsChannel().readRemaining(LIMIT + 1).readByteArray()
                    check(bytes.size.toLong() in 1..LIMIT)
                    bytes.decodeToString(throwOnInvalidSequence = true)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: ProviderBusyException) { throw e }
        catch (e: ProviderAccessException) { throw e }
        catch (_: Exception) {
            // The original exception may include an authenticated URL.
            error("Game catalog unavailable")
        }
    }
}

fun storeBrowseUrl(store: GameStore, query: String): String {
    val term = query.trim().take(256).encodeURLParameter()
    return when (store) {
        GameStore.STEAM -> "https://store.steampowered.com/search/?term=$term"
        GameStore.EPIC -> "https://store.epicgames.com/en-US/browse?q=$term&sortBy=relevancy"
    }
}
