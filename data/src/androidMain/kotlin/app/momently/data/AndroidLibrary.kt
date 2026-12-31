package app.momently.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.momently.media.MediaLibrary
import app.momently.data.vault.VaultHome
import app.momently.data.vault.scheduleKey

fun openMediaLibrary(context: Context): MediaLibrary {
    val schema = CurrentSchema
    val driver = AndroidSqliteDriver(
        schema = schema,
        context = context.applicationContext,
        name = DATABASE_NAME,
        callback = object : AndroidSqliteDriver.Callback(schema) {
            override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                throw UnsupportedLibraryVersion(oldVersion.toLong())
            }

            override fun onConfigure(db: SupportSQLiteDatabase) {
                db.setForeignKeyConstraintsEnabled(true)
            }
        },
    )
    return SqlMediaLibrary(driver, ArtworkFiles(
        context.filesDir.resolve("originals").absolutePath,
        context.cacheDir.resolve("artwork").absolutePath,
    ), VaultHome(context.noBackupFilesDir.resolve("vault").absolutePath, scheduleKey(context)))
}
