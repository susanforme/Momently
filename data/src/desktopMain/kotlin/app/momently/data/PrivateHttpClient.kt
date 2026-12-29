package app.momently.data

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

internal actual fun privateHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient { configure() }
