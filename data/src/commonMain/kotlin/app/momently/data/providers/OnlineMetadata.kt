package app.momently.data.providers

import app.momently.data.servers.TokenVault
import app.momently.data.servers.StoreSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import app.momently.data.DownloadedImage
import app.momently.data.PlatformSnapshot
import app.momently.data.SteamIconSource
import app.momently.data.imageExpiry
import app.momently.data.privateHttpClient
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray

private const val USER_AGENT = "Momently/0.1 (https://github.com/susanforme/Momently)"
private const val MAX_METADATA_BYTES = 2 * 1024 * 1024
private val gameThumbnail = Regex("https://www[.]freetogame[.]com/g/[1-9][0-9]{0,17}/thumbnail[.]jpg")

internal class MetadataResponseTooLarge : IllegalArgumentException()

private class ArchiveRedirect(val location: String) : Exception()

private fun defaultClient() = privateHttpClient {
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = 15_000
        connectTimeoutMillis = 8_000
        socketTimeoutMillis = 10_000
    }
}

internal class ProviderTransport(private val client: HttpClient) : MetadataHttp {
    override suspend fun get(url: String, parameters: Map<String, String>): String =
        fetch(url, parameters, MAX_METADATA_BYTES, image = false).decodeToString(throwOnInvalidSequence = true)

    suspend fun cover(url: String, archive: Boolean = false, retainOffline: Boolean = false): DownloadedImage {
        var deadline = 0L
        val bytes = fetch(url, emptyMap(), MAX_ARTWORK_BYTES, image = true, archive = archive,
            retainOffline = retainOffline) { deadline = it }
        return DownloadedImage(bytes, deadline)
    }

    suspend fun tmdbConfiguration(token: String) = tmdbRequest("configuration", emptyMap(), token)

    suspend fun tmdb(
        kind: MediaKind, params: Map<String, String>, token: String, id: String? = null,
        season: Int? = null, images: Boolean = false,
    ): String {
        val path = when (kind) {
            MediaKind.MOVIE -> "movie"
            MediaKind.SERIES -> "tv"
            else -> throw IllegalArgumentException("Invalid catalog")
        }
        require(id == null || id.matches(Regex("[1-9][0-9]{0,17}")))
        require(season == null || (kind == MediaKind.SERIES && id != null && season in 0..9999))
        require(!images || (id != null && season == null))
        val route = when {
            id == null -> "search/$path"
            season != null -> "$path/$id/season/$season"
            images -> "$path/$id/images"
            else -> "$path/$id"
        }
        return tmdbRequest(route, params, token)
    }

    private suspend fun tmdbRequest(route: String, params: Map<String, String>, token: String): String {
        if (!token.matches(Regex("[a-zA-Z0-9._~-]{32,4096}"))) throw ProviderAccessException()
        return fetch(
            "https://api.themoviedb.org/3/$route", params, MAX_METADATA_BYTES, image = false, bearer = token,
        ).decodeToString(throwOnInvalidSequence = true)
    }

    // CAA delegates only the chosen release's numbered JPEG thumbnail to the Internet Archive.
    // Do not follow Location on a manual URL, on other providers or on credentialed requests.
    suspend fun releaseCover(url: String): DownloadedImage {
        val id = archiveReleaseId(url)
        val allowed = Regex(
            "https://(?:[a-z0-9-]+[.])*archive[.]org/(?:download|[0-9]+/items)/" +
                "mbid-$id/mbid-$id-[0-9]+(?:_thumb500|-500)[.]jpg",
        )
        var address = url
        repeat(4) {
            try {
                return cover(address, archive = true, retainOffline = true)
            } catch (redirect: ArchiveRedirect) {
                require(redirect.location.length <= 1024 && allowed.matches(redirect.location))
                address = redirect.location
            }
        }
        error("Too many cover redirects")
    }

    private suspend fun fetch(
        url: String, params: Map<String, String>, limit: Int, image: Boolean, archive: Boolean = false, bearer: String? = null,
        retainOffline: Boolean = false, expires: (Long) -> Unit = {},
    ): ByteArray {
        require(Url(url).protocol == URLProtocol.HTTPS)
        return client.prepareGet(url) {
            header(HttpHeaders.UserAgent, USER_AGENT)
            if (bearer != null) header(HttpHeaders.Authorization, "Bearer $bearer")
            header(HttpHeaders.Accept, if (image) "image/jpeg, image/png" else "application/json")
            params.forEach { (key, value) -> parameter(key, value) }
        }.execute { response ->
            if (response.status.value in listOf(429, 503)) throw ProviderBusyException()
            if (bearer != null && response.status.value in listOf(401, 403)) throw ProviderAccessException()
            if (archive && response.status.value in listOf(301, 302, 303, 307, 308)) {
                throw ArchiveRedirect(checkNotNull(response.headers[HttpHeaders.Location]))
            }
            check(response.status == HttpStatusCode.OK)
            val type = response.contentType()?.withoutParameters()
            if (image) {
                require(type == ContentType.Image.JPEG || type == ContentType.Image.PNG)
                val deadline = try {
                    imageExpiry(response.headers, retainOffline = retainOffline)
                } catch (_: Exception) {
                    throw ImageCacheDenied()
                }
                expires(deadline)
            } else require(type == ContentType.Application.Json)
            response.contentLength()?.let {
                if (!image && it > limit) throw MetadataResponseTooLarge()
                require(it in 1L..limit.toLong())
            }
            val bytes = response.bodyAsChannel().readRemaining(limit.toLong() + 1).readByteArray()
            if (!image && bytes.size > limit) throw MetadataResponseTooLarge()
            require(bytes.size in 1..limit)
            bytes
        }
    }
}

internal fun checkedCoverUrl(source: ArtworkSource, input: String): String {
    val address = input.trim()
    require(source != ArtworkSource.FILE && source != ArtworkSource.SERVER && address.length <= 2048)
    require(address.startsWith("https://") && address.none { it.isWhitespace() || it.isISOControl() || it in "?#\\@" })
    val url = Url(address)
    require(url.protocol == URLProtocol.HTTPS && url.port == 443 && url.user == null && url.password == null)
    val host = url.host.lowercase()
    require(host.matches(Regex("[a-z0-9-]+(?:[.][a-z0-9-]+)*[.][a-z]{2,}")))
    require(!host.endsWith(".local") && !host.endsWith(".localhost") && !host.endsWith(".internal"))
    if (source == ArtworkSource.TMDB) require(tmdbPoster.matches(address))
    if (source == ArtworkSource.STEAM) require(isSteamCover(address.substringBeforeLast('/').substringAfterLast('/'), address))
    if (source == ArtworkSource.EPIC) require(isEpicArtwork(address))
    if (source == ArtworkSource.TVMAZE) require(host == "static.tvmaze.com")
    if (source == ArtworkSource.FREETOGAME) require(gameThumbnail.matches(address))
    if (source == ArtworkSource.COVER_ART_ARCHIVE) archiveReleaseId(address)
    return address
}

internal interface AdditionalStoreLogin {
    val store: GameStore
    val configured: Boolean
    suspend fun login(client: HttpClient, save: suspend (StoreSession) -> Unit): StoreBatch
    suspend fun sync(client: HttpClient, session: StoreSession): StoreBatch
    suspend fun achievements(client: HttpClient, session: StoreSession, language: String): List<PlatformSnapshot> =
        throw StoreSignInUnavailableException()
}

internal expect val additionalStoreLogin: AdditionalStoreLogin?

/** Opening a local library does not initialize an HTTP engine or contact a provider. */
class OnlineMetadata internal constructor(private val vault: TokenVault?, create: () -> HttpClient) : MetadataService, PlatformLibrary, AchievementSource, SteamIconSource, SteamPosterSource {
    constructor(vault: TokenVault? = null) : this(vault, ::defaultClient)

    private val client = lazy(create)
    private val tmdb by lazy { TmdbProvider(transport) { vault?.tmdbToken() ?: throw ProviderAccessException() } }
    private val transport by lazy { ProviderTransport(client.value) }
    private val posters by lazy { SteamPosters(transport) }
    override suspend fun chinesePoster(appId: String) = posters.chinese(appId)
    private val providers by lazy {
        listOf(
            tmdb,
            WikidataProvider(transport), TvMazeProvider(transport), MusicBrainzProvider(transport), FreeToGameProvider(transport),
        ).associateBy { it.id }
    }

    override suspend fun search(
        provider: ProviderId,
        kind: MediaKind,
        query: String,
        language: String,
    ): List<MetadataCandidate> = withContext(Dispatchers.Default) {
        require(query.trim().length in 1..256)
        providers.getValue(provider).search(kind, query, language)
    }

    override suspend fun suggestions(provider: ProviderId, kind: MediaKind, query: String, language: String) =
        withContext(Dispatchers.Default) {
            require(query.trim().length in 1..256)
            providers.getValue(provider).suggestions(kind, query, language)
        }

    override suspend fun steamDetails(id: String, language: String) = withContext(Dispatchers.Default) {
        loadSteamDetails(transport, id, language)
    }

    override suspend fun searchSteamGames(query: String, language: String) = withContext(Dispatchers.Default) {
        searchSteamStore(transport, query, language)
    }

    override suspend fun musicBrainzRecording(id: String) = withContext(Dispatchers.Default) {
        lookupRecording(transport, id)
    }

    override suspend fun tvMazeDetails(id: String) = withContext(Dispatchers.Default) {
        loadTvMazeDetails(transport, id)
    }

    override suspend fun wikiMatchEvidence(kind: MediaKind, ids: List<String>) = withContext(Dispatchers.Default) {
        loadWikiMatchEvidence(transport, kind, ids)
    }

    override suspend fun wikiGames(page: MetadataCandidate, language: String) = withContext(Dispatchers.Default) {
        loadWikiGames(transport, page, language)
    }

    override suspend fun wikiPreview(itemId: String) = withContext(Dispatchers.Default) {
        loadWikiPreview(transport, itemId)
    }

    override suspend fun wikiFacts(kind: MediaKind, itemId: String, language: String) = withContext(Dispatchers.Default) {
        loadWikiFacts(transport, kind, itemId, language)
    }

    override suspend fun episodes(provider: ProviderId, showId: String) = withContext(Dispatchers.Default) {
        require(provider == ProviderId.TVMAZE)
        tvMazeEpisodes(transport, showId)
    }

    override suspend fun releases(recording: String, offset: Int) = withContext(Dispatchers.Default) {
        recordingReleases(transport, recording, offset)
    }

    override suspend fun positions(recording: String, release: String) = withContext(Dispatchers.Default) {
        recordingPositions(transport, recording, release)
    }

    override suspend fun releaseCovers(recordingId: String) = withContext(Dispatchers.Default) {
        availableReleases(transport, recordingId)
    }

    override fun supportsSignIn(store: GameStore) = store == GameStore.STEAM ||
        additionalStoreLogin?.let { it.store == store && it.configured } == true

    private suspend fun <T> secure(block: suspend TokenVault.() -> T): T = try {
        checkNotNull(vault).block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        throw StoreCredentialException()
    }

    override suspend fun signIn(store: GameStore, remember: Boolean, showQr: (String) -> Unit) =
        signIn(store, remember, "en", showQr)

    override suspend fun signIn(
        store: GameStore, remember: Boolean, language: String, showQr: (String) -> Unit,
    ): StoreBatch {
        val save: suspend (StoreSession) -> Unit = { session ->
            currentCoroutineContext().ensureActive()
            if (remember) secure { saveStoreSession(store, session) }
        }
        return if (store == GameStore.STEAM) steamSignIn(client.value, save, language, showQr)
        else additionalStoreLogin?.takeIf { it.store == store }?.login(client.value, save)
            ?: throw StoreSignInUnavailableException()
    }

    override suspend fun signedInAccount(store: GameStore) =
        if (vault == null || (store != GameStore.STEAM && additionalStoreLogin?.store != store)) null
        else secure { storeSession(store)?.account }

    override suspend fun forgetSignIn(store: GameStore) = secure { removeStoreSession(store) }

    override suspend fun syncSignedIn(store: GameStore) = syncSignedIn(store, "en")

    override suspend fun syncSignedIn(store: GameStore, language: String): StoreBatch {
        val session = secure { storeSession(store) } ?: throw StoreSessionExpiredException()
        return try {
            if (store == GameStore.STEAM) syncSteam(client.value, session, language)
            else additionalStoreLogin?.takeIf { it.store == store }?.sync(client.value, session)
                ?: throw StoreSignInUnavailableException()
        } catch (_: ProviderAccessException) {
            // Do not discard an authorization replaced while this request was in flight.
            secure { removeStoreSessionIfCurrent(store, session) }
            throw StoreSessionExpiredException()
        }
    }

    suspend fun epicAchievements(language: String): List<PlatformSnapshot> {
        val provider = additionalStoreLogin?.takeIf { it.store == GameStore.EPIC }
            ?: throw StoreSignInUnavailableException()
        val session = secure { storeSession(GameStore.EPIC) } ?: throw StoreSessionExpiredException()
        return provider.achievements(client.value, session, language)
    }

    override suspend fun steamAccount() = vault?.steamLogin()?.first

    override suspend fun achievementAccount() = steamAccount()

    override suspend fun steamAchievements(
        accountId: String, appId: String, language: String, key: String,
        known: List<GameAchievement>, refreshSchema: Boolean,
    ) = withContext(Dispatchers.Default) {
        val secret = key.ifBlank {
            if (vault == null) throw ProviderAccessException()
            secure { steamLogin() }?.takeIf { it.first == accountId }?.second ?: throw ProviderAccessException()
        }
        fetchSteamAchievements(client.value, accountId, appId, language, secret, known, refreshSchema)
    }

    override suspend fun steamIcons(appId: String) = fetchPublicSteamIcons(client.value, appId)

    override suspend fun achievementIcon(appId: String, url: String) =
        fetchSteamAchievementIcon(client.value, appId, url)

    override suspend fun forgetSteam() = checkNotNull(vault).removeSteamLogin()

    override suspend fun steamGames(account: String, key: String, remember: Boolean) =
        steamGames(account, key, remember, "en")

    override suspend fun steamGames(account: String, key: String, remember: Boolean, language: String) =
        withContext(Dispatchers.Default) {
            SteamLibrary(client.value, vault).load(account, key, remember, language)
        }

    override suspend fun readStoreFile(store: GameStore, account: String, text: String) =
        withContext(Dispatchers.Default) { parseStoreFile(store, account, text) }

    override suspend fun defaultPoster(kind: MediaKind, provider: ProviderId, id: String, language: String) =
        withContext(Dispatchers.Default) {
            when (provider) {
                ProviderId.TMDB if kind == MediaKind.MOVIE || kind == MediaKind.SERIES -> tmdb.poster(kind, id, language)
                ProviderId.TVMAZE if kind == MediaKind.SERIES -> tvMazePoster(transport, id)
                else -> null
            }
        }

    override suspend fun hasTmdbToken() = vault?.tmdbToken() != null

    override suspend fun connectTmdb(token: String) {
        // Validate the replacement before touching the previous keyring entry.
        if (token.length !in 32..1024) throw ProviderAccessException()
        withContext(Dispatchers.Default) {
            tmdbResults(transport, MediaKind.MOVIE, "Ocean", "en", token)
        }
        checkNotNull(vault).saveTmdbToken(token)
    }

    override suspend fun disconnectTmdb() = checkNotNull(vault).removeTmdbToken()

    override suspend fun tmdbImages(kind: MediaKind, selected: MetadataCandidate) =
        withContext(Dispatchers.Default) { tmdb.gallery(kind, selected) }

    override suspend fun tmdbSeason(selected: MetadataCandidate, season: ScreenSeason) =
        withContext(Dispatchers.Default) { tmdb.season(selected, season) }

    override suspend fun tmdbPreview(image: ScreenImage) =
        withContext(Dispatchers.Default) { tmdb.picture(image) }

    override suspend fun tmdbDetails(kind: MediaKind, selected: MetadataCandidate) =
        withContext(Dispatchers.Default) { tmdb.details(kind, selected) }

    override suspend fun previewTmdb(kind: MediaKind, query: String, language: String, readToken: String) =
        withContext(Dispatchers.Default) { tmdbResults(transport, kind, query.trim(), language, readToken.trim()) }

    override suspend fun download(source: ArtworkSource, url: String): Artwork = withContext(Dispatchers.Default) {
        val address = checkedCoverUrl(source, url)
        val image = if (source == ArtworkSource.COVER_ART_ARCHIVE) transport.releaseCover(address) else
            transport.cover(address, retainOffline = true)
        inspectArtwork(image.bytes, source, address).copy(expiresAtMillis = image.expiresAt)
    }

    fun close() {
        if (client.isInitialized()) client.value.close()
    }
}
