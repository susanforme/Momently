package app.momently.data

import app.cash.sqldelight.db.SqlDriver
import app.momently.db.MomentlyDatabase
import app.momently.media.MediaHit
import kotlinx.coroutines.flow.map
import app.momently.media.MediaLibrary
import app.momently.media.SearchFilter

internal const val DATABASE_NAME = "momently.db"

internal class SqlMediaLibrary(connection: SqlDriver, files: ArtworkFiles, home: app.momently.data.vault.VaultHome, file: String = DATABASE_NAME) : MediaLibrary {
    private val driver = ObservableDriver(connection, file)
    private val database = MomentlyDatabase(driver)
    override val management = SqlLibraryManagement(database)
    override val servers = SqlServers(database, files)
    override val backup = SqlLibraryBackup(database, files, home)
    override val enrichment = SqlEnrichment(database, files)
    override val movies = SqlMovieLibrary(database)
    override val games = SqlGameLibrary(database)
    override val series = SqlSeriesLibrary(database)
    override val music = SqlMusicLibrary(database)

    override val searchHistory = SqlSearchHistory(database)
    override val searchTags = database.availableTags()
    private val index = MediaSearch(database)
    override fun search(term: String, filter: SearchFilter) = index.pages(term, filter, Int.MAX_VALUE).map { it.hits }

    override fun searchPage(term: String, filter: SearchFilter, limit: Int) =
        index.pages(term, filter, limit)

    override fun searchAfter(term: String, filter: SearchFilter, limit: Int, after: MediaHit?) =
        index.pages(term, filter, limit, after)

    override fun rebuildSearchIndex() = index.invalidate()

    override fun close() {
        index.close()
        driver.close()
    }
}
