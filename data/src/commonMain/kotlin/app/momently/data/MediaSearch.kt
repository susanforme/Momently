package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.MediaHit
import app.momently.media.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal fun MomentlyDatabase.searchMedia(term: String): Flow<List<MediaHit>> {
    val text = term.trim()
    if (text.isEmpty()) return flowOf(emptyList())

    // SQLite LIKE folds ASCII case; escape the escape character before both wildcards.
    val literal = text.replace("!", "!!").replace("%", "!%").replace("_", "!_")
    return searchQueries.findMedia("%$literal%") { kind, id, title, detail, extra ->
        val subtitle = listOfNotNull(detail, extra).filter { it.isNotBlank() }.joinToString(" · ")
        MediaHit(MediaKind.valueOf(kind), id, title, subtitle)
    }.asFlow().mapToList(Dispatchers.IO)
}
