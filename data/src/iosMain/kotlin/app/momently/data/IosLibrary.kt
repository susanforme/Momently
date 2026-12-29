package app.momently.data

import app.cash.sqldelight.driver.native.NativeSqliteDriver
import app.momently.db.MomentlyDatabase
import app.momently.media.MediaLibrary

fun openMediaLibrary(): MediaLibrary {
    val driver = NativeSqliteDriver(
        schema = MomentlyDatabase.Schema,
        name = DATABASE_NAME,
        onConfiguration = { config ->
            config.copy(extendedConfig = config.extendedConfig.copy(foreignKeyConstraints = true))
        },
    )
    return SqlMediaLibrary(driver)
}
