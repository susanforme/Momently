package app.momently.media

data class StoreBatch(val games: List<StoreGame>, val skipped: Int = 0)

/** Credentials never enter the imported records or a saved UI state. */
interface PlatformLibrary {
    fun supportsSignIn(store: GameStore): Boolean

    /** The QR challenge is transient. Cancelling the caller must end the sign-in attempt. */
    suspend fun signIn(store: GameStore, remember: Boolean = false, showQr: (String) -> Unit): StoreBatch
    suspend fun signIn(
        store: GameStore, remember: Boolean, language: String, showQr: (String) -> Unit,
    ): StoreBatch = signIn(store, remember, showQr)
    suspend fun signedInAccount(store: GameStore): String?
    suspend fun syncSignedIn(store: GameStore): StoreBatch
    suspend fun syncSignedIn(store: GameStore, language: String): StoreBatch = syncSignedIn(store)
    suspend fun forgetSignIn(store: GameStore)

    suspend fun steamAccount(): String?
    suspend fun forgetSteam()
    suspend fun steamGames(account: String, key: String, remember: Boolean): StoreBatch
    suspend fun steamGames(account: String, key: String, remember: Boolean, language: String): StoreBatch =
        steamGames(account, key, remember)
    suspend fun readStoreFile(store: GameStore, account: String, text: String): StoreBatch
}

class StoreHiddenException : Exception()
class StoreCredentialException : Exception()
class StoreSignInUnavailableException : Exception()
class StoreSignInCancelledException : Exception()
class StoreSessionExpiredException : Exception()
