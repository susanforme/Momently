package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class CustomFieldsUiTest {
    @Test
    fun legacyValuesRemainIntactButHaveNoEntryPoint() {
        val folder = Files.createTempDirectory("momently-legacy-fields")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val ref = runBlocking { MediaRef(MediaKind.MOVIE, library.movies.addMovie("Movie", null, null, null)) }
            val field = CustomField("Private label", "Private value")
            runBlocking { library.enrichment.saveCustomField(ref, field) }
            runComposeUiTest {
                setContent {
                    WithMetadata(library.enrichment, NoDocuments) {
                        Column { MediaKind.entries.forEach { EntryMetadata(it, ref.id, "Movie") } }
                    }
                }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("metadataOpen").fetchSemanticsNodes().size == 4 }
                onNodeWithTag("customFields").assertDoesNotExist()
                onNodeWithTag("customAdd").assertDoesNotExist()
                onNodeWithText(field.name).assertDoesNotExist()
                onNodeWithText(field.value).assertDoesNotExist()
            }
            assertEquals(listOf(field), runBlocking { library.enrichment.customFields(ref).first() })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
