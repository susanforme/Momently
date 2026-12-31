package app.momently.data

import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.momently.db.MomentlyDatabase

class UnsupportedLibraryVersion internal constructor(found: Long) :
    IllegalStateException("Unsupported database version $found (expected ${CurrentSchema.version})")

/** SQLDelight defaults to version 1 without migration files. Keep the current library ID distinct. */
internal object CurrentSchema : SqlSchema<QueryResult.Value<Unit>> {
    override val version = 49L

    override fun create(driver: SqlDriver): QueryResult.Value<Unit> {
        // A zero user_version alone does not imply a new library.
        val empty = driver.executeQuery(null, """
            SELECT NOT EXISTS (
                SELECT 1 FROM sqlite_master
                WHERE type = 'table' AND name NOT GLOB 'sqlite_*' AND name <> 'android_metadata'
            )
        """.trimIndent(), { cursor ->
            QueryResult.Value(cursor.next().value && cursor.getLong(0) == 1L)
        }, 0).value
        if (!empty) throw UnsupportedLibraryVersion(0)
        return MomentlyDatabase.Schema.create(driver)
    }

    override fun migrate(
        driver: SqlDriver,
        oldVersion: Long,
        newVersion: Long,
        vararg callbacks: AfterVersion,
    ): QueryResult.Value<Unit> = throw UnsupportedLibraryVersion(oldVersion)
}
