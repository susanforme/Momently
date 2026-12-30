package app.momently.data.providers

import app.momently.media.StoreBatch

internal actual val epicAccountLogin: (suspend () -> StoreBatch)? = ::epicSignIn
