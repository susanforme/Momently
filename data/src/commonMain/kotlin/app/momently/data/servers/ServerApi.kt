package app.momently.data.servers

import app.momently.data.DownloadedImage
import app.momently.media.*

internal class ServerSession(val profile: ServerProfile, val token: String, val sessionId: String? = null, val restored: Boolean = false)

internal interface ServerApi {
    suspend fun authenticate(id: String, name: String, baseUrl: String, username: String, password: String): ServerSession
    suspend fun restore(profile: ServerProfile, token: String): ServerSession = throw ServerFailure(ServerError.UNSUPPORTED)
    suspend fun supportsEmbyPosition(session: ServerSession): Boolean = false
    suspend fun updateEmbyPosition(
        session: ServerSession, review: FavoriteReview, verify: suspend (RemoteItem) -> Unit,
    ) {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
    suspend fun updateEmbyEpisode(
        session: ServerSession, binding: ServerBinding, episode: RemoteEpisode, target: Long, verify: suspend () -> Unit,
    ) {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
    suspend fun updateField(session: ServerSession, id: String, field: PlaybackField, value: Long) {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
    suspend fun logout(session: ServerSession)
    suspend fun views(session: ServerSession): List<ServerView>
    suspend fun items(session: ServerSession, viewId: String, offset: Int): ServerPage
    suspend fun tracks(session: ServerSession, viewId: String, offset: Int): ServerPage =
        throw ServerFailure(ServerError.UNSUPPORTED)
    suspend fun episodes(session: ServerSession, seriesId: String, offset: Int): EpisodePage {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
    suspend fun poster(session: ServerSession, remoteId: String): DownloadedImage =
        throw ServerFailure(ServerError.UNSUPPORTED)
    suspend fun item(session: ServerSession, remoteId: String): RemoteItem
    suspend fun favorite(session: ServerSession, remoteId: String, value: Boolean)
    suspend fun markPlayed(session: ServerSession, remoteId: String) {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
}
