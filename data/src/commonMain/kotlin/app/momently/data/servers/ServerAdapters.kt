package app.momently.data.servers

import app.momently.data.DownloadedImage
import app.momently.data.imageExpiry
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.http.content.TextContent
import io.ktor.util.AttributeKey
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

private const val PAGE_SIZE = 40
private const val MAX_BYTES = 2 * 1024 * 1024
private val identifier = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,127}")
private val tokenPattern = Regex("[A-Za-z0-9._~+/=-]{1,1024}")
private val endpoint = Regex("(https?)://([A-Za-z0-9.-]+)(?::([0-9]{1,5}))?((?:/[A-Za-z0-9._~-]+)*)/?")
private val dnsLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
private val knownProviders = setOf("tmdb", "imdb", "tvdb", "wikidata", "tvmaze")

private fun fail(reason: ServerError = ServerError.RESPONSE): Nothing = throw ServerFailure(reason)
private fun String.checkedId() = takeIf(identifier::matches) ?: fail()

internal fun serverBaseUrl(kind: ServerKind, address: String): String {
    val input = address.trim()
    if (input.length > 1024) fail(ServerError.ADDRESS)
    val match = endpoint.matchEntire(input) ?: fail(ServerError.ADDRESS)
    val (scheme, domain, explicitPort, path) = match.destructured
    val host = domain.lowercase()
    val labels = host.split('.')
    if (host.length > 253 || labels.any { !dnsLabel.matches(it) }) fail(ServerError.ADDRESS)
    if (scheme == "http" || labels.last().all { it in '0'..'9' }) {
        if (labels.size != 4 || labels.any { (it.toIntOrNull() ?: -1) !in 0..255 || it.toInt().toString() != it }) {
            fail(ServerError.ADDRESS)
        }
        // Require a canonical RFC 1918 literal. Never trust a DNS lookup for cleartext access.
        if (scheme == "http") {
            val local = when (labels[0]) {
                "10" -> true
                "172" -> labels[1].toInt() in 16..31
                "192" -> labels[1] == "168"
                else -> false
            }
            if (!local) fail(ServerError.ADDRESS)
        }
    }
    val defaultPort = if (scheme == "https") 443 else 80
    val port = explicitPort.toIntOrNull() ?: defaultPort
    if (port !in 1..65535) fail(ServerError.ADDRESS)
    if (path.split('/').any { it == "." || it == ".." }) fail(ServerError.ADDRESS)
    val prefix = if (kind == ServerKind.EMBY && !path.endsWith("/emby", ignoreCase = true)) "/emby" else ""
    return "$scheme://$host" + (if (port == defaultPort) "" else ":$port") + path + prefix
}

// Android cannot express private IPv4 ranges in its network security XML. Bind the exception
// to each validated library request so no other client can send plaintext over HTTP.
private val lanServerBase = AttributeKey<String>("MomentlyLanServerBase")
internal val MediaTransportPolicy = createClientPlugin("MomentlyMediaTransportPolicy") {
    on(SendingRequest) { request, _ ->
        if (request.url.protocol != URLProtocol.HTTPS) {
            val base = request.attributes.getOrNull(lanServerBase) ?: fail(ServerError.ADDRESS)
            if (!request.url.buildString().startsWith("$base/")) fail(ServerError.ADDRESS)
        }
    }
}

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.id(key: String) = text(key)?.checkedId() ?: fail()
private fun JsonObject.name() = text("Name")?.trim()?.takeIf { it.length in 1..512 } ?: fail()
private fun JsonObject.rows() = this["Items"] as? JsonArray ?: fail()

private fun JsonObject.verifyServer(expected: String) {
    if ("ServerId" in this && text("ServerId") != expected) fail(ServerError.ACCOUNT)
}

private fun JsonObject.userData(id: String): JsonObject? {
    val user = this["UserData"] as? JsonObject
    if (user != null && "ItemId" in user && user.text("ItemId") != id) fail()
    return user
}

// Omitted fields are unknown. Never coerce strings into consent for a watched or playback change.
private fun JsonObject?.flag(key: String) = (this?.get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonObject?.score(): Int? {
    val field = this?.get("Rating") as? JsonPrimitive ?: return null
    if (field.isString) return null
    val score = field.doubleOrNull ?: return null
    if (score !in 0.0..10.0 || score * 2 != (score * 2).toInt().toDouble()) return null
    return (score * 2).toInt()
}

private fun JsonObject?.position() =
    (this?.get("PlaybackPositionTicks") as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 }

private fun JsonObject.remoteItem(serverId: String): RemoteItem {
    verifyServer(serverId)
    val id = id("Id")
    val type = when (text("Type")) {
        "Movie" -> MediaKind.MOVIE
        "Series" -> MediaKind.SERIES
        else -> fail(ServerError.UNSUPPORTED)
    }
    val external = (this["ProviderIds"] as? JsonObject).orEmpty().entries
        .groupBy { it.key.lowercase() }
        .mapNotNull { (key, entries) ->
            if (key !in knownProviders) return@mapNotNull null
            val value = (entries.singleOrNull()?.value as? JsonPrimitive)?.contentOrNull
            value?.takeIf(identifier::matches)?.let { key to it }
        }.toMap()
    val user = userData(id)
    return RemoteItem(
        id, type, name(), (this["ProductionYear"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..9999 },
        external, user.flag("IsFavorite"),
        user.flag("Played"), user.position(),
    )
}

private val mbid = Regex("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}")

private fun JsonObject.remoteTrack(serverId: String): RemoteItem {
    verifyServer(serverId)
    if (text("Type") != "Audio") fail(ServerError.UNSUPPORTED)
    fun labels(key: String) = (this[key] as? JsonArray).orEmpty().mapNotNull {
        (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content?.trim()?.takeIf(String::isNotEmpty)
    }.distinct()
    fun number(key: String) = (this[key] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
    val names = labels("Artists").ifEmpty {
        (this["ArtistItems"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonObject)?.text("Name")?.trim()?.takeIf(String::isNotEmpty)
        }.distinct()
    }
    val artist = names.firstOrNull().orEmpty()
    val artistId = (this["ArtistItems"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        .singleOrNull { it.text("Name")?.trim() == artist }?.text("Id")?.takeIf(identifier::matches)
    val album = text("Album")?.trim().orEmpty()
    val providers = (this["ProviderIds"] as? JsonObject).orEmpty()
    fun provider(name: String) = (providers.entries.singleOrNull { it.key.equals(name, true) }?.value as? JsonPrimitive)
        ?.contentOrNull?.lowercase()?.takeIf(mbid::matches)
    val track = RemoteTrack(
        artist, names.drop(1), album, text("AlbumArtist")?.trim().orEmpty(),
        number("ParentIndexNumber")?.takeIf { album.isNotEmpty() }, number("IndexNumber")?.takeIf { album.isNotEmpty() },
        labels("Genres").firstOrNull().orEmpty(), artistId, text("AlbumId")?.takeIf(identifier::matches),
        provider("MusicBrainzTrack"), provider("MusicBrainzAlbum"),
    )
    // Deliberately ignore UserData. PlayCount and LastPlayedDate are not listening events.
    return RemoteItem(id("Id"), MediaKind.MUSIC, name(), number("ProductionYear")?.takeIf { it <= 9999 }, track = track)
}

private fun JsonObject.remoteEpisode(serverId: String, seriesId: String): RemoteEpisode? {
    verifyServer(serverId)
    if (text("Type") != "Episode") fail(ServerError.UNSUPPORTED)
    if (text("SeriesId") != seriesId) fail(ServerError.STALE)
    val id = id("Id")
    val user = userData(id)
    val season = (this["ParentIndexNumber"] as? JsonPrimitive)?.intOrNull ?: return null
    val number = (this["IndexNumber"] as? JsonPrimitive)?.intOrNull ?: return null
    if (season < 0 || number <= 0) return null
    val end = this["IndexNumberEnd"]
    if (end != null && end != JsonNull && (end as? JsonPrimitive)?.intOrNull != number) return null
    return RemoteEpisode(id, season, number, name(), user.flag("Played"), user.position())
}

private fun clientInfo(deviceId: String) =
    "Client=\"Momently\", Device=\"Momently\", DeviceId=\"$deviceId\", Version=\"0.1\""

internal class EmbyApi(client: HttpClient) : LibraryApi(client, ServerKind.EMBY) {
    override fun authorize(builder: HttpRequestBuilder, deviceId: String, session: ServerSession?) {
        val user = session?.let { ", UserId=\"" + it.profile.userId + "\"" }.orEmpty()
        builder.header(HttpHeaders.Authorization, "Emby " + clientInfo(deviceId) + user)
        if (session != null) builder.header("X-Emby-Token", session.token)
    }

    override fun viewsPath(userId: String) = "/Users/$userId/Views"
    override fun itemsPath(userId: String) = "/Users/$userId/Items"
    override fun favoritePath(userId: String, id: String) = "/Users/$userId/FavoriteItems/$id"
    override fun scope(userId: String) = emptyMap<String, String>()
    override fun param(key: String) = key

    override suspend fun supportsEmbyPosition(session: ServerSession): Boolean {
        val info = request(session.profile, "/System/Info/Public", HttpMethod.Get)
        if (info.id("Id") != session.profile.serverId) fail(ServerError.ACCOUNT)
        return info.text("Version") == "4.10.3.0"
    }

    override suspend fun updateEmbyPosition(
        session: ServerSession, review: FavoriteReview, verify: suspend (RemoteItem) -> Unit,
    ) {
        val binding = review.binding
        val target = binding.localPositionTicks ?: fail(ServerError.UNSUPPORTED)
        if (!review.embyPositionWrite || binding.ref.kind != MediaKind.MOVIE) fail(ServerError.UNSUPPORTED)
        updatePosition(session, binding, binding.remoteId, review.played, review.positionTicks, target) { item, _ ->
            val remote = item.remoteItem(session.profile.serverId)
            if (remote.kind != MediaKind.MOVIE || remote.title != binding.remoteTitle ||
                remote.favorite != review.remoteFavorite
            ) fail(ServerError.STALE)
            verify(remote)
        }
    }

    override suspend fun updateEmbyEpisode(
        session: ServerSession, binding: ServerBinding, episode: RemoteEpisode, target: Long, verify: suspend () -> Unit,
    ) {
        if (binding.ref.kind != MediaKind.SERIES) fail(ServerError.UNSUPPORTED)
        updatePosition(session, binding, episode.id, episode.played, episode.positionTicks, target) { item, position ->
            if (item.remoteEpisode(session.profile.serverId, binding.remoteId) != episode.copy(positionTicks = position)) {
                fail(ServerError.STALE)
            }
            verify()
        }
    }

    private suspend fun updatePosition(
        session: ServerSession, binding: ServerBinding, id: String, played: Boolean?, initial: Long?, target: Long,
        verify: suspend (JsonObject, Long) -> Unit,
    ) {
        val profile = session.profile
        if (profile.id != binding.profileId || played == null || binding.conflict || target < 0 ||
            initial == null || !supportsEmbyPosition(session)
        ) fail(ServerError.UNSUPPORTED)
        restore(profile, session.token)
        val path = itemsPath(profile.userId) + "/" + id.checkedId()
        suspend fun snapshot(position: Long): Map<String, JsonElement> {
            val item = request(profile, path, HttpMethod.Get, session)
            val user = item.userData(id) ?: fail(ServerError.STALE)
            val duration = (item["RunTimeTicks"] as? JsonPrimitive)?.longOrNull ?: fail(ServerError.UNSUPPORTED)
            if (target >= duration || item.text("ServerId") != profile.serverId || item.id("Id") != id ||
                user.position() != position || user.flag("Played") != played
            ) fail(ServerError.STALE)
            verify(item, position)
            return user - "PlaybackPositionTicks" - "PlayedPercentage"
        }
        val before = snapshot(initial)
        // Emby defaults an omitted Played to false. Never issue a ticks-only patch.
        request(profile, "$path/UserData", HttpMethod.Post, session, credentials = buildJsonObject {
            put("PlaybackPositionTicks", target)
            put("Played", played)
        })
        if (snapshot(target) != before) fail(ServerError.STALE)
    }
}

internal class JellyfinApi(client: HttpClient) : LibraryApi(client, ServerKind.JELLYFIN) {
    override fun authorize(builder: HttpRequestBuilder, deviceId: String, session: ServerSession?) {
        val token = session?.let { ", Token=\"" + it.token + "\"" }.orEmpty()
        builder.header(HttpHeaders.Authorization, "MediaBrowser " + clientInfo(deviceId) + token)
    }

    override fun viewsPath(userId: String) = "/UserViews"
    override fun itemsPath(userId: String) = "/Items"
    override fun favoritePath(userId: String, id: String) = "/UserFavoriteItems/$id"
    override fun scope(userId: String) = mapOf("userId" to userId)
    override fun param(key: String) = key.replaceFirstChar { it.lowercaseChar() }

    override suspend fun updateField(session: ServerSession, id: String, field: PlaybackField, value: Long) {
        val patch = buildJsonObject {
            when (field) {
                PlaybackField.POSITION -> {
                    if (value < 0L) fail()
                    put("PlaybackPositionTicks", value)
                }
                PlaybackField.RATING -> {
                    if (value !in 0..20) fail()
                    put("Rating", value / 2.0)
                }
                PlaybackField.PLAYED -> fail(ServerError.UNSUPPORTED)
            }
        }
        val profile = session.profile
        val result = request(profile, "/UserItems/" + id.checkedId() + "/UserData", HttpMethod.Post,
            session, scope(profile.userId), patch)
        if (result.text("ItemId") != id) fail(ServerError.STALE)
        if (field == PlaybackField.POSITION && result.position() != value ||
            field == PlaybackField.RATING && result.score() != value.toInt()
        ) fail(ServerError.STALE)
    }

}

/** Only the common wire fields and response guards are shared across server families. */
internal abstract class LibraryApi(private val client: HttpClient, private val kind: ServerKind) : ServerApi {
    protected abstract fun authorize(builder: HttpRequestBuilder, deviceId: String, session: ServerSession?)
    protected abstract fun viewsPath(userId: String): String
    protected abstract fun itemsPath(userId: String): String
    protected abstract fun favoritePath(userId: String, id: String): String
    protected abstract fun scope(userId: String): Map<String, String>
    protected abstract fun param(key: String): String

    protected suspend fun request(
        profile: ServerProfile,
        path: String,
        method: HttpMethod,
        session: ServerSession? = null,
        params: Map<String, String> = emptyMap(),
        credentials: JsonObject? = null,
    ): JsonObject = requestJson(profile, path, method, session, params, credentials) as? JsonObject ?: fail()

    protected suspend fun requestJson(
        profile: ServerProfile,
        path: String,
        method: HttpMethod,
        session: ServerSession?,
        params: Map<String, String>,
        credentials: JsonObject? = null,
        itemLookup: Boolean = false,
    ): JsonElement {
        val bytes = requestBytes(profile, path, method, session, params, credentials, image = false, itemLookup = itemLookup)
        if (path == "/Sessions/Logout" || bytes.isEmpty()) return JsonObject(emptyMap())
        return try {
            Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (_: Exception) {
            fail()
        }
    }

    override suspend fun poster(session: ServerSession, remoteId: String): DownloadedImage {
        var deadline = 0L
        val bytes = requestBytes(
            session.profile, "/Items/" + remoteId.checkedId() + "/Images/Primary", HttpMethod.Get, session,
            mapOf(param("MaxWidth") to "800", param("MaxHeight") to "1200", param("Format") to "Jpg"),
            credentials = null, image = true,
        ) { deadline = it }
        return DownloadedImage(bytes, deadline)
    }

    private suspend fun requestBytes(
        profile: ServerProfile,
        path: String,
        method: HttpMethod,
        session: ServerSession?,
        params: Map<String, String>,
        credentials: JsonObject?,
        image: Boolean,
        itemLookup: Boolean = false,
        expires: (Long) -> Unit = {},
    ): ByteArray {
        if (profile.kind != kind || serverBaseUrl(kind, profile.baseUrl) != profile.baseUrl) fail(ServerError.ACCOUNT)
        profile.id.checkedId()
        if (session != null) {
            profile.userId.checkedId()
            profile.serverId.checkedId()
            if (!tokenPattern.matches(session.token)) fail(ServerError.AUTH)
        }
        // Do not propagate HTTP engine diagnostics or parser excerpts to UI or logs.
        try {
            return client.prepareRequest(profile.baseUrl + path) {
                if (profile.baseUrl.startsWith("http://")) attributes.put(lanServerBase, profile.baseUrl)
                this.method = method
                authorize(this, profile.id, session)
                header(HttpHeaders.Accept, if (image) "image/jpeg, image/png" else "application/json")
                if (image) header(HttpHeaders.CacheControl, "no-store")
                params.forEach { (key, value) -> parameter(key, value) }
                if (credentials != null) setBody(TextContent(credentials.toString(), ContentType.Application.Json))
            }.execute { response ->
                when (response.status.value) {
                    200, 204 -> Unit
                    401 -> fail(ServerError.AUTH)
                    403 -> fail(ServerError.FORBIDDEN)
                    404, 410 -> fail(when {
                        response.status.value == 410 && !itemLookup -> ServerError.RESPONSE
                        session == null -> ServerError.ADDRESS
                        image -> ServerError.UNSUPPORTED
                        itemLookup && method == HttpMethod.Get -> ServerError.ITEM_UNAVAILABLE
                        else -> ServerError.STALE
                    })
                    408, 429, in 500..599 -> fail(ServerError.OFFLINE)
                    in 300..399 -> fail(ServerError.ADDRESS)
                    else -> fail()
                }
                if (path == "/Sessions/Logout" ||
                    kind == ServerKind.EMBY && method == HttpMethod.Post && path.endsWith("/UserData") &&
                    response.status.value == 204
                ) return@execute byteArrayOf()
                val type = response.contentType()?.withoutParameters()
                if (image) {
                    if (type != ContentType.Image.JPEG && type != ContentType.Image.PNG) fail()
                    val deadline = try {
                        imageExpiry(response.headers, retainOffline = true)
                    } catch (_: Exception) {
                        fail(ServerError.RESPONSE)
                    }
                    expires(deadline)
                } else if (type != ContentType.Application.Json) fail()
                val limit = if (image) MAX_ARTWORK_BYTES else MAX_BYTES
                response.contentLength()?.let { if (it !in 1L..limit.toLong()) fail() }
                val bytes = response.bodyAsChannel().readRemaining(limit.toLong() + 1).readByteArray()
                if (bytes.size !in 1..limit) fail()
                bytes
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ServerFailure) {
            throw failure
        } catch (_: Exception) {
            fail(ServerError.OFFLINE)
        }
    }

    override suspend fun authenticate(
        id: String, name: String, baseUrl: String, username: String, password: String,
    ): ServerSession {
        val profile = ServerProfile(id, kind, name.trim(), serverBaseUrl(kind, baseUrl), "", "", username.trim())
        val result = request(profile, "/Users/AuthenticateByName", HttpMethod.Post, credentials = buildJsonObject {
            put("Username", profile.username)
            put("Pw", password)
        })
        val user = result["User"] as? JsonObject ?: fail()
        val serverId = result.id("ServerId")
        val userId = user.id("Id")
        val account = user.name()
        if (!profile.username.equals(account, ignoreCase = true)) fail(ServerError.ACCOUNT)
        user.verifyServer(serverId)
        val info = result["SessionInfo"] as? JsonObject
        info?.let {
            it.verifyServer(serverId)
            if (it.text("UserId")?.let { value -> value != userId } == true) fail(ServerError.ACCOUNT)
            if (it.text("DeviceId")?.let { value -> value != id } == true) fail(ServerError.ACCOUNT)
            // Jellyfin marks every additional session participant as played in the same request.
            val others = it["AdditionalUsers"]
            if (kind == ServerKind.JELLYFIN && others != null && others != JsonNull &&
                (others !is JsonArray || others.isNotEmpty())
            ) fail(ServerError.ACCOUNT)
        }
        val token = result.text("AccessToken")?.takeIf(tokenPattern::matches) ?: fail()
        val sessionId = info?.text("Id")?.takeIf(identifier::matches)
        return ServerSession(profile.copy(serverId = serverId, userId = userId, username = account), token, sessionId)
    }

    override suspend fun restore(profile: ServerProfile, token: String): ServerSession {
        val candidate = ServerSession(profile, token, restored = true)
        val path = if (kind == ServerKind.JELLYFIN) "/Users/Me" else "/Users/" + profile.userId.checkedId()
        val user = request(profile, path, HttpMethod.Get, candidate)
        if (user.id("Id") != profile.userId || user.id("ServerId") != profile.serverId ||
            !user.name().equals(profile.username, ignoreCase = true)
        ) fail(ServerError.ACCOUNT)
        return candidate
    }

    // MarkPlayed may propagate to every session participant, even if login was single-user.
    private suspend fun verifySoloSession(session: ServerSession) {
        val profile = session.profile
        if (session.sessionId == null && !session.restored) fail(ServerError.UNSUPPORTED)
        val result = requestJson(profile, "/Sessions", HttpMethod.Get, session, mapOf(param("DeviceId") to profile.id))
        val row = (result as? JsonArray)?.singleOrNull() as? JsonObject ?: fail(ServerError.UNSUPPORTED)
        val others = row["AdditionalUsers"] as? JsonArray ?: fail(ServerError.UNSUPPORTED)
        if (row.text("Id")?.let(identifier::matches) != true ||
            session.sessionId != null && row.text("Id") != session.sessionId ||
            row.text("UserId") != profile.userId || row.text("DeviceId") != profile.id ||
            row.text("ServerId") != profile.serverId || others.isNotEmpty() ||
            kind == ServerKind.JELLYFIN && row["IsActive"] != JsonPrimitive(true)
        ) fail(ServerError.UNSUPPORTED)
    }

    override suspend fun markPlayed(session: ServerSession, remoteId: String) {
        val profile = session.profile
        val path = if (kind == ServerKind.JELLYFIN) "/UserPlayedItems/" else "/Users/" + profile.userId.checkedId() + "/PlayedItems/"
        remoteId.checkedId()
        verifySoloSession(session)
        val result = request(profile, path + remoteId, HttpMethod.Post, session, scope(profile.userId))
        // Emby 4.10 omits ItemId here. Every caller re-reads the exact movie or episode after the POST.
        val expectsId = kind == ServerKind.JELLYFIN || "ItemId" in result
        if (result["Played"] != JsonPrimitive(true) || (expectsId && result.text("ItemId") != remoteId)) {
            fail(ServerError.STALE)
        }
    }

    override suspend fun logout(session: ServerSession) {
        request(session.profile, "/Sessions/Logout", HttpMethod.Post, session)
    }

    override suspend fun views(session: ServerSession): List<ServerView> {
        val profile = session.profile
        val body = request(profile, viewsPath(profile.userId), HttpMethod.Get, session, scope(profile.userId))
        return body.rows().mapNotNull {
            val view = it as? JsonObject ?: fail()
            view.verifyServer(profile.serverId)
            if (view.text("CollectionType")?.lowercase() !in setOf(null, "", "movies", "tvshows", "mixed", "unknown", "music")) {
                return@mapNotNull null
            }
            ServerView(view.id("Id"), view.name(), music = view.text("CollectionType").equals("music", true))
        }.distinctBy { it.id }
    }

    override suspend fun items(session: ServerSession, viewId: String, offset: Int) = page(session, viewId, offset, false)
    override suspend fun tracks(session: ServerSession, viewId: String, offset: Int) = page(session, viewId, offset, true)

    private suspend fun page(session: ServerSession, viewId: String, offset: Int, music: Boolean): ServerPage {
        val profile = session.profile
        if (offset !in 0..(Int.MAX_VALUE - PAGE_SIZE)) fail()
        val params = scope(profile.userId) + mapOf(
            param("ParentId") to viewId.checkedId(), param("Recursive") to "true",
            param("IncludeItemTypes") to if (music) "Audio" else "Movie,Series",
            param("Fields") to if (music) "ProviderIds,Genres" else "ProviderIds",
            param("EnableUserData") to (!music).toString(), param("EnableImages") to "false",
            param("SortBy") to "SortName", param("SortOrder") to "Ascending",
            param("StartIndex") to offset.toString(), param("Limit") to PAGE_SIZE.toString(),
        )
        val result = request(profile, itemsPath(profile.userId), HttpMethod.Get, session, params)
        val rows = result.rows()
        if (rows.size > PAGE_SIZE) fail()
        val items = rows.map {
            val row = it as? JsonObject ?: fail()
            if (music) row.remoteTrack(profile.serverId) else row.remoteItem(profile.serverId)
        }
        if (items.distinctBy { it.id }.size != items.size) fail()
        val total = (result["TotalRecordCount"] as? JsonPrimitive)?.intOrNull
        val next = offset + items.size
        val more = if (total == null) items.size == PAGE_SIZE else next < total
        return ServerPage(items, next.takeIf { items.isNotEmpty() && more }, total?.takeIf { it >= next })
    }

    override suspend fun episodes(session: ServerSession, seriesId: String, offset: Int): EpisodePage {
        if (offset !in 0..(Int.MAX_VALUE - PAGE_SIZE)) fail()
        val profile = session.profile
        val path = "/Shows/" + seriesId.checkedId() + "/Episodes"
        val params = mapOf(
            param("UserId") to profile.userId, param("IsMissing") to "false",
            param("EnableUserData") to "true", param("EnableImages") to "false",
            param("StartIndex") to offset.toString(), param("Limit") to PAGE_SIZE.toString(),
        )
        val result = request(profile, path, HttpMethod.Get, session, params)
        val rows = result.rows()
        if (rows.size > PAGE_SIZE) fail()
        val items = rows.mapNotNull { (it as? JsonObject ?: fail()).remoteEpisode(profile.serverId, seriesId) }
        if (items.distinctBy { it.id }.size != items.size) fail()
        // The server counts all returned rows, including packs and unnumbered extras.
        val next = offset + rows.size
        val total = (result["TotalRecordCount"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= next }
        val more = if (total == null) rows.size == PAGE_SIZE else next < total
        return EpisodePage(items, next.takeIf { rows.isNotEmpty() && more }, total, rows.size - items.size)
    }

    override suspend fun item(session: ServerSession, remoteId: String): RemoteItem {
        val profile = session.profile
        val path = itemsPath(profile.userId) + "/" + remoteId.checkedId()
        val result = requestJson(profile, path, HttpMethod.Get, session, scope(profile.userId), itemLookup = true)
            as? JsonObject ?: fail()
        val item = result.remoteItem(profile.serverId)
        if (item.id != remoteId) fail(ServerError.STALE)
        if (kind == ServerKind.EMBY) return item
        val user = result["UserData"] as? JsonObject
        val raw = user?.get("Rating")
        val rating = user.score()
        // An existing but unrepresentable personal rating must not look like an empty slot.
        return item.copy(rating = rating, ratingUnsupported = raw != null && raw != JsonNull && rating == null)
    }

    override suspend fun favorite(session: ServerSession, remoteId: String, value: Boolean) {
        val profile = session.profile
        val path = favoritePath(profile.userId, remoteId.checkedId())
        val method = if (value) HttpMethod.Post else HttpMethod.Delete
        val result = request(profile, path, method, session, scope(profile.userId))
        if ("ItemId" in result && result.text("ItemId") != remoteId) fail(ServerError.STALE)
        if (result.flag("IsFavorite") != value) fail(ServerError.STALE)
    }
}
