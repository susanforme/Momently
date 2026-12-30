package app.momently.media

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A time-limited catalog snapshot, independent of personal ratings and progress. */
@Serializable
data class ScreenInfo(
    val original: String = "",
    val date: String = "",
    val votes: Int = 0,
    val scoreTenths: Int? = null,
    val genres: String = "",
    val creators: String = "",
    val cast: String = "",
    val minutes: Int? = null,
    val countries: String = "",
    val language: String = "",
    val seasons: Int? = null,
    val episodes: Int? = null,
    val complete: Boolean = false,
    val aliases: List<String> = emptyList(),
    val imdb: String = "",
    val tvdb: String = "",
    val seasonIndex: List<ScreenSeason> = emptyList(),
) {
    fun encode() = Json.encodeToString(this)
    companion object {
        fun decode(json: String) = Json.decodeFromString<ScreenInfo>(json)
    }
}
