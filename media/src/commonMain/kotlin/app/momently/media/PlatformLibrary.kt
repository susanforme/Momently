package app.momently.media

data class StoreBatch(val games: List<StoreGame>, val skipped: Int = 0)

/** Credentials never enter the imported records or a saved UI state. */
interface PlatformLibrary {
    suspend fun steamAccount(): String?
    suspend fun forgetSteam()
    suspend fun steamGames(account: String, key: String, remember: Boolean): StoreBatch
    suspend fun readStoreFile(store: GameStore, account: String, text: String): StoreBatch
}

class StoreHiddenException : Exception()
class StoreCredentialException : Exception()
