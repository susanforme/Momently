package app.momently.data.servers

import app.momently.media.*

internal class ServerSession(val profile: ServerProfile, val token: String, val sessionId: String? = null)

internal interface ServerApi {
    suspend fun authenticate(id: String, name: String, baseUrl: String, username: String, password: String): ServerSession
    suspend fun logout(session: ServerSession)
    suspend fun views(session: ServerSession): List<ServerView>
    suspend fun items(session: ServerSession, viewId: String, offset: Int): ServerPage
    suspend fun episodes(session: ServerSession, seriesId: String, offset: Int): EpisodePage {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
    suspend fun item(session: ServerSession, remoteId: String): RemoteItem
    suspend fun favorite(session: ServerSession, remoteId: String, value: Boolean)
    suspend fun markPlayed(session: ServerSession, remoteId: String) {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
}
