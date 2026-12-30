package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class DraftSourceTest {
    @Test
    fun gameSeriesAndSongSaveOneChosenSourceOnlyAfterReview() {
        val folder = Files.createTempDirectory("momently-new-sources")
        val library = openMediaLibrary(folder.resolve("drafts.db"))
        val recording = "1593ac88-15c8-4358-b269-582c6455b504"
        val game = MetadataCandidate(ProviderId.FREETOGAME, "15", "Snowfield", "PC", "en",
            "https://www.freetogame.com/snowfield", "https://www.freetogame.com/g/15/thumbnail.jpg")
        val series = MetadataCandidate(ProviderId.TVMAZE, "24", "East", "Series", "und",
            "https://www.tvmaze.com/shows/24")
        val song = MetadataCandidate(ProviderId.MUSICBRAINZ, recording, "Nightfall", "Artist", "und",
            "https://musicbrainz.org/recording/$recording")
        val wiki = MetadataCandidate(ProviderId.WIKIDATA, "Q45", "Another title", "Preview", "en",
            "https://www.wikidata.org/wiki/Q45")
        val requests = mutableListOf<Pair<MediaKind, ProviderId>>()
        val service = object : MetadataService {
            override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
                requests.add(kind to provider)
                return listOf(listOf(game, series, song, wiki).single { it.provider == provider })
            }
            override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected download")
        }
        val sources = EntrySources(library.enrichment, service, NoDocuments)
        val appearance = AppearanceState(object : AppearanceStore {
            private val saved = mutableMapOf("data.GAME" to "WIKIDATA,FREETOGAME")
            override fun read(key: String) = saved[key]
            override fun write(key: String, value: String) { saved[key] = value }
        })
        try {
            runComposeUiTest {
                var category by mutableStateOf(MediaKind.GAME)
                setContent {
                    CompositionLocalProvider(LocalSources provides sources, LocalAppearance provides appearance) {
                        MomentlyTheme {
                            when (category) {
                                MediaKind.GAME -> GameShelf(library.games, library.management, null)
                                MediaKind.SERIES -> SeriesShelf(library.series, null)
                                MediaKind.MUSIC -> MusicShelf(library.music, null)
                                MediaKind.MOVIE -> error("Unexpected category")
                            }
                        }
                    }
                }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                fun choose(match: MetadataCandidate) {
                    click("metadataSearch")
                    click("pickSource-" + match.externalId)
                    await("entrySource").assertTextContains(match.externalId, substring = true)
                }
                fun save() {
                    click("saveEntry")
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty()
                    }
                }

                await("addEntry").performClick()
                await("addManual").performClick()
                click("entryLookup")
                click("metadataProvider-STEAM")
                await("gamePageReference").performTextInput("9876")
                click("pickSource-9876")
                await("gameTitle").assert(!hasText("9876", substring = true))
                await("saveEntry").assertIsNotEnabled()
                click("entryRemoveSource")
                assertTrue(requests.isEmpty())
                click("entryLookup")
                await("metadataProvider-WIKIDATA").assertIsSelected()
                click("metadataProvider-FREETOGAME")
                await("metadataQuery").performTextInput("Snow")
                choose(game)
                await("gameTitle").assertTextContains(game.title)
                click("entryLookup")
                await("metadataProvider-WIKIDATA").assertIsSelected()
                await("metadataClose").performClick()
                await("entrySource").assertTextContains(game.externalId, substring = true)
                assertTrue(runBlocking { library.games.games.first().isEmpty() })
                save()

                runOnIdle { category = MediaKind.SERIES }
                await("addEntry").performClick()
                await("addManual").performClick()
                await("seriesTitle").performTextInput("Personal title")
                click("entryLookup")
                onNodeWithTag("metadataTMDB").assertDoesNotExist()
                click("metadataProvider-WIKIDATA")
                choose(wiki)
                await("seriesTitle").assertTextContains("Personal title")
                click("entryRemoveSource")
                await("seriesTitle").assertTextContains("Personal title")
                click("entryLookup")
                choose(series)
                await("seriesTitle").assertTextContains("Personal title")
                assertTrue(runBlocking { library.series.entries.first().isEmpty() })
                save()

                runOnIdle { category = MediaKind.MUSIC }
                await("musicSongs").performClick()
                await("addEntry").performClick()
                await("addManual").performClick()
                await("musicArtist").performTextInput("My artist")
                click("entryLookup")
                await("metadataQuery").performTextInput("Night")
                choose(song)
                await("musicTitle").assertTextContains(song.title)
                await("musicArtist").assertTextContains("My artist")
                assertTrue(runBlocking { library.music.songs.first().isEmpty() })
                save()
            }
            assertEquals(listOf(
                MediaKind.GAME to game.provider, MediaKind.SERIES to wiki.provider,
                MediaKind.SERIES to series.provider, MediaKind.MUSIC to song.provider,
            ), requests)
            runBlocking {
                val show = library.series.entries.first().single()
                assertEquals("Personal title", show.details.title)
                val savedSong = library.music.songs.first().single()
                assertEquals("My artist", savedSong.details.artist)
                for ((ref, match) in listOf(
                    MediaRef(MediaKind.GAME, library.games.games.first().single().id) to game,
                    MediaRef(MediaKind.SERIES, show.id) to series,
                    MediaRef(MediaKind.MUSIC, savedSong.id) to song,
                )) {
                    assertEquals(match, library.enrichment.links(ref).first().single())
                    assertNull(library.enrichment.artwork(ref).first())
                }
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
