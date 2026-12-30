package app.momently

import app.momently.media.GameStore
import app.momently.resources.*

internal actual fun additionalStoreSignIn(store: GameStore): StoreSignInOption? =
    if (store == GameStore.EPIC) epicSignIn else null

private val epicSignIn = StoreSignInOption(
    summary = Res.string.store_epic_options,
    action = Res.string.store_epic_sign_in,
    help = Res.string.store_epic_sign_in_help,
    waiting = Res.string.store_epic_wait,
    safety = Res.string.store_epic_safety,
    retry = Res.string.store_epic_retry,
    unavailable = Res.string.store_epic_unavailable,
)
