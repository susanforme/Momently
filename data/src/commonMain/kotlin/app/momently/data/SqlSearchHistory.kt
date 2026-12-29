package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.SEARCH_HISTORY_LIMIT
import app.momently.media.SearchHistory
import app.momently.media.SearchHistoryStore
import app.momently.media.safeHistoryTerm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal class SqlSearchHistory(database: MomentlyDatabase) : SearchHistoryStore {
    private val queries = database.searchHistoryQueries

    override val history = queries.observeHistory().asFlow().mapToList(Dispatchers.IO).map { rows ->
        SearchHistory(enabled = rows.isNotEmpty(), terms = rows.mapNotNull { row -> row.term?.let(::safeHistoryTerm) })
    }.distinctUntilChanged()

    override suspend fun setEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        queries.transaction {
            if (enabled) {
                queries.enableHistory()
            } else {
                queries.clearHistory()
                queries.disableHistory()
            }
        }
    }

    override suspend fun record(query: String): Boolean {
        val term = safeHistoryTerm(query) ?: return false
        return withContext(Dispatchers.IO) {
            queries.transactionWithResult {
                if (queries.historyEnabled().executeAsOneOrNull() == null) return@transactionWithResult false
                queries.recordHistory(term.lowercase(), term)
                queries.trimHistory(SEARCH_HISTORY_LIMIT.toLong())
                true
            }
        }
    }

    override suspend fun remove(term: String) = withContext(Dispatchers.IO) {
        queries.forgetHistory(term.lowercase())
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        queries.clearHistory()
        Unit
    }
}
