package app.momently.data

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin

internal actual fun privateHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(Darwin) {
        configure()
        // Ignoring existing cache entries alone does not prevent NSURLSession from writing new ones.
        engine { configureSession { setURLCache(null) } }
    }
