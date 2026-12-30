package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MovieEditionUiTest {
    @Test
    fun filmWithTwoCutsHasTwoDistinctViewingsOnOneDay() {
        val folder = Files.createTempDirectory("edition-ui")
        val library = openMediaLibrary(folder.resolve("journal.db"))
        try {
            fun film() = runBlocking { library.movies.entries.first().single() }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = node(tag).performScrollTo().performClick()
                fun save(tag: String) {
                    click(tag)
                    waitUntil(timeoutMillis = 10000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }
                }
                click("addMovie")
                click("addManual")
                node("movieTitle").performTextInput("Crossing")
                save("save")
                for (name in listOf("Cinema", "Extended")) {
                    node("movieDetails").performScrollToNode(hasTestTag("movieEditions"))
                    click("movieEditions")
                    node("addEdition").performClick()
                    node("editionName").performTextInput(name)
                    node("editionLength").performTextInput(if (name == "Cinema") "90" else "117")
                    save("saveEdition")
                    val cut = film().editions.single { it.details.name == name }
                    val version = "version-" + cut.id
                    node(version).assertExists()
                    val remainingMinutes = if (name == "Cinema") "30" else "57"
                    onNode(hasAnyAncestor(hasTestTag(version)) and hasText(remainingMinutes, substring = true)).assertExists()
                    node("versionsBack").performClick()
                    node("movieDetails").performScrollToNode(hasTestTag("logWatch"))
                    click("logWatch")
                    click("chooseEdition-" + cut.id)
                    save("save")
                }
                val movie = film()
                node("movieHistory").assertTextContains("2", substring = true)
                click("movieHistory")
                click("editWatch")
                val current = movie.watches.first()
                node("chooseEdition-" + current.editionId).assertIsSelected()
                click("chooseEdition-none")
                node("watchNote").performTextInput("Updated note")
                save("save")
                val corrected = film().watches.single { it.id == current.id }
                assertEquals(null, corrected.editionId)
                assertEquals("Updated note", corrected.note)
                assertEquals(2, movie.watches.size)
                assertEquals(movie.editions.map { it.id }.toSet(), movie.watches.map { it.editionId }.toSet())
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
