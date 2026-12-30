package app.momently.media

import kotlinx.datetime.LocalDate

data class ServerEvent(val id: String, val kind: MediaKind, val title: String, val date: LocalDate)
open class HistoryPreview(val events: List<ServerEvent>, val skipped: Int)

interface ServerHistoryControls {
    suspend fun previewEvents(profile: ServerProfile, document: String): HistoryPreview =
        throw ServerFailure(ServerError.UNSUPPORTED)

    suspend fun importEvents(profile: ServerProfile, review: HistoryPreview, selected: Set<String>): Int =
        throw ServerFailure(ServerError.UNSUPPORTED)
}
