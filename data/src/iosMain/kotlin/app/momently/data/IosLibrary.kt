package app.momently.data

import app.cash.sqldelight.driver.native.NativeSqliteDriver
import app.momently.db.MomentlyDatabase
import app.momently.media.MediaLibrary
import app.momently.data.vault.VaultHome
import app.momently.data.vault.scheduleKey
import platform.Foundation.NSHomeDirectory

fun openMediaLibrary(): MediaLibrary {
    val driver = NativeSqliteDriver(
        schema = MomentlyDatabase.Schema,
        name = DATABASE_NAME,
        onConfiguration = { config ->
            config.copy(extendedConfig = config.extendedConfig.copy(foreignKeyConstraints = true))
        },
    )
    val library = NSHomeDirectory() + "/Library"
    return SqlMediaLibrary(
        driver, ArtworkFiles("$library/Application Support/Momently/originals", "$library/Caches/Momently/artwork"),
        // Container UUIDs can change when iOS replaces the app bundle.
        VaultHome("$library/Application Support/Momently/vault", scheduleKey(), id = "app.momently.ios.vault.v1"),
    )
}
