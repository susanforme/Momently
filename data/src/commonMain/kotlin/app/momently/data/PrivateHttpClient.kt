package app.momently.data

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

internal expect fun privateHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient
