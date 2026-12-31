package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class WorkMatchSettingsTest {
    private class Memory : AppearanceStore {
        val data = mutableMapOf<String, String>()
        var writable = true
        override fun read(key: String) = data[key]
        override fun write(key: String, value: String) {
            check(writable)
            data[key] = value
        }
    }

    @Test
    fun savesIndependentFieldOrdersAndKeepsLastGoodPolicyOnFailure() {
        val store = Memory()
        val prefs = MatchPreferences(store)
        val custom = MatchPolicy(MatchMode.CUSTOM,
            MediaKind.entries.associateWith { if (it == MediaKind.SERIES) emptyList() else matchFields(it).reversed() },
            ask = false)
        prefs.change(custom)
        assertEquals(custom, MatchPreferences(store).policy)
        store.writable = false
        prefs.change(MatchPolicy())
        assertTrue(prefs.failed)
        assertEquals(custom, prefs.policy)
        store.writable = true
        prefs.change(MatchPolicy())
        assertFalse(prefs.failed)
        assertEquals(MatchPolicy(), MatchPreferences(store).policy)
        store.data[store.data.keys.single()] = "CUSTOM|false|MOVIE=ALBUM"
        assertEquals(MatchPolicy(), MatchPreferences(store).policy)
    }

    @Test
    fun scansActiveEntriesInEveryCategoryWithoutTouchingData() {
        val directory = Files.createTempDirectory("work-scan")
        val library = openMediaLibrary(directory.resolve("media.db"))
        try {
            runBlocking {
                for (title in listOf("Waves", "Waves!")) {
                    library.movies.addMovie(title, 2010, null, null)
                    library.games.saveGame(null, GameDraft(title, platform = "PC"))
                    library.series.addSeries(SeriesDraft(title))
                    library.music.addSong(SongDraft(title, "Artist"))
                }
                library.games.saveGame(null, GameDraft("Waves", platform = "Switch"))
                library.movies.addMovie("Waves", 1980, null, null)
                val pairs = library.scanDuplicates(MatchPolicy(ask = false))
                assertEquals(MediaKind.entries.toSet(), pairs.map { it.first.kind }.toSet())
                assertEquals(4, pairs.size)
                assertTrue(pairs.all { it.first.kind == it.second.kind && it.first.id != it.second.id })
                assertTrue(library.scanDuplicates(MatchPolicy(MatchMode.STRICT)).isEmpty())
                assertEquals(3, library.movies.entries.first().size)
                assertEquals(3, library.games.games.first().size)
                assertEquals(2, library.series.entries.first().size)
                assertEquals(2, library.music.songs.first().size)
            }
        } finally {
            library.close()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun settingsConfigureScanAndOpenAnEntry() {
        val directory = Files.createTempDirectory("work-matching")
        val library = openMediaLibrary(directory.resolve("media.db"))
        val store = Memory()
        val appearance = AppearanceState(store)
        try {
            runBlocking {
                library.movies.addMovie("Waves", 2010, null, null)
                library.movies.addMovie("Waves!", 2010, null, null)
            }
            runComposeUiTest {
                setContent { CompositionLocalProvider(LocalAppearance provides appearance) { App(library, NoDocuments) } }
                fun find(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) {
                    find("matchingContent").performScrollToNode(hasTestTag(tag))
                    find(tag).performClick()
                }
                find("librarySettings").performClick()
                find("appearanceMatching").performScrollTo().performClick()
                click("matchModeCUSTOM")
                click("matchingKeep")
                click("matchFieldMOVIE-CREATOR-up")
                click("matchKindMUSIC")
                click("matchFieldMUSIC-ALBUM")
                val policy = MatchPreferences(store).policy
                assertFalse(policy.ask)
                assertEquals(MatchMode.CUSTOM, policy.mode)
                assertEquals(listOf(MatchField.CREATOR, MatchField.YEAR), policy.fields[MediaKind.MOVIE])
                assertEquals(listOf(MatchField.CREATOR, MatchField.TRACK), policy.fields[MediaKind.MUSIC])
                click("matchingScan")
                find("matchingResult")
                click("matchPair0-1")
                find("movieBack").performClick()
                find("matchingBack").performClick()
                find("appearanceMatching")
            }
        } finally {
            library.close()
            directory.toFile().deleteRecursively()
        }
    }
}
