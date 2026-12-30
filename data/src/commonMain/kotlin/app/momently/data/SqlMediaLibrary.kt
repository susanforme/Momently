package app.momently.data

import app.cash.sqldelight.db.SqlDriver
import app.momently.db.MomentlyDatabase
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
    override fun search(term: String, filter: SearchFilter) = database.searchMedia(term, filter)

    override fun searchPage(term: String, filter: SearchFilter, limit: Int) =
        database.searchMediaPage(term, filter, limit)

    override fun close() = driver.close()
}
