package app.momently.data

import app.momently.data.servers.MediaTransportPolicy
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

internal actual fun privateHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient {
        install(MediaTransportPolicy)
        configure()
    }
