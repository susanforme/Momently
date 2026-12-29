package app.momently.media

import kotlinx.datetime.LocalDate

/** Transient choices. The editor copies only the fields explicitly selected by the user. */
data class WikiFacts(
    val originalTitles: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val developers: List<String> = emptyList(),
    val publishers: List<String> = emptyList(),
    val platforms: List<String> = emptyList(),
    val dates: List<LocalDate> = emptyList(),
    val directors: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val gamePages: List<MetadataCandidate> = emptyList(),
)
