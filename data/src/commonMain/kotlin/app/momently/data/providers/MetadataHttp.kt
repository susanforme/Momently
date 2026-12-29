package app.momently.data.providers

internal fun interface MetadataHttp {
    suspend fun get(url: String, parameters: Map<String, String>): String
}
