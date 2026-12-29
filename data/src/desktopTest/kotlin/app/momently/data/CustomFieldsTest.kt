package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.SQLException
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class CustomFieldsTest {
    private suspend fun <T> Path.useLibrary(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try { library.block() } finally { library.close() }
    }

    @Test
    fun validatesNamesAndMultilineValues() {
        val name = "界".repeat(CustomField.MAX_NAME)
        val value = "●".repeat(CustomField.MAX_VALUE)
        assertEquals(value, CustomField(name, value).value)
        for (bad in listOf("", " ", " x", "a\nb", "a\tb", "a\u0000b", name + "x")) {
            assertFailsWith<IllegalArgumentException> { CustomField(bad, "Value") }
        }
        for (bad in listOf("", " ", "x ", "a\u0000b", value + "x")) {
            assertFailsWith<IllegalArgumentException> { CustomField("Label", bad) }
        }
    }

    @Test
    fun persistsOrderedFieldsForAllKindsAndProtectsTrashDuplicatesAndStaleEdits() = runBlocking {
        val folder = Files.createTempDirectory("momently-fields")
        try {
            val path = folder.resolve("library.db")
            val notes = CustomField("notes", "第一行\n第二行")
            val region = CustomField("Region", "JP")
            val changed = CustomField("Location", "Tokyo")
            val refs = path.useLibrary {
                listOf(
                    MediaRef(MediaKind.MOVIE, movies.addMovie("Film", null, null, null)),
                    MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Game"))),
                    MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("Series"))),
                    MediaRef(MediaKind.MUSIC, music.addSong(SongDraft("Song", "Artist"))),
                ).also { refs ->
                    for (ref in refs) {
                        enrichment.saveCustomField(ref, region)
                        enrichment.saveCustomField(ref, notes)
                    }
                    val film = refs.first()
                    assertFailsWith<SQLException> { enrichment.saveCustomField(film, region.copy(value = "UK")) }
                    assertFailsWith<SQLException> { enrichment.saveCustomField(film, region, notes) }
                    assertEquals(listOf(notes, region), enrichment.customFields(film).first())
                    enrichment.saveCustomField(film, changed, region)
                    assertFailsWith<IllegalStateException> { enrichment.saveCustomField(film, region, region) }
                    assertFailsWith<IllegalStateException> { enrichment.deleteCustomField(film, region) }
                    management.trash(setOf(film))
                    assertFailsWith<IllegalStateException> { enrichment.deleteCustomField(film, changed) }
                    assertFailsWith<IllegalStateException> { enrichment.saveCustomField(film.copy(id = "missing"), notes) }
                }
            }
            path.useLibrary {
                val film = refs.first()
                management.restore(setOf(film))
                assertEquals(listOf(changed, notes), enrichment.customFields(film).first())
                for (ref in refs.drop(1)) assertEquals(listOf(notes, region), enrichment.customFields(ref).first())
                enrichment.deleteCustomField(film, changed)
            }
            path.useLibrary {
                assertEquals(listOf(notes), enrichment.customFields(refs.first()).first())
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
