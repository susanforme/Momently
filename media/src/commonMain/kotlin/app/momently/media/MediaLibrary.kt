package app.momently.media

/** All collections share the same local database and connection lifetime. */
interface MediaLibrary : MovieLibrary {
    val games: GameLibrary
    val series: SeriesLibrary
    val music: MusicLibrary
}
