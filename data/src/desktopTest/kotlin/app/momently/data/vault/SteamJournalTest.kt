package app.momently.data.vault

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class SteamJournalTest {
    private val day = LocalDate(2024, 5, 17)
    private val steam = checkNotNull(GamePage.Steam.resolve("620"))

    private fun devices(test: suspend (MediaLibrary, MediaLibrary, VaultSettings, Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("steam-journal")
        val pc = openMediaLibrary(root.resolve("a.db"))
        val phone = openMediaLibrary(root.resolve("b.db"))
        try {
            test(pc, phone, VaultSettings(location = root.resolve("shared").toString(), encrypted = false), root)
        } finally {
            pc.close()
            phone.close()
            root.toFile().deleteRecursively()
        }
    }

    private suspend fun MediaLibrary.review(settings: VaultSettings) = checkNotNull(backup.vault).sync(settings)

    private suspend fun MediaLibrary.sync(settings: VaultSettings) {
        val preview = review(settings)
        assertTrue(preview.conflicts.isEmpty(), preview.conflicts.map { it.field }.toString())
        preview.confirm(emptySet())
    }

    private suspend fun MediaLibrary.add(draft: GameDraft): MediaRef {
        val ref = MediaRef(MediaKind.GAME, games.saveGame(null, draft))
        enrichment.link(ref, steam)
        return ref
    }

    @Test
    fun oneSteamEditionKeepsLocalIdsBothSessionsAndPrivateScreenshotAfterReview() = devices { pc, phone, settings, root ->
        val draft = GameDraft("Puzzle", "PC", priorMinutes = 90)
        val first = pc.add(draft.copy(rating = 18, favorite = true))
        val second = phone.add(draft.copy(rating = 14, notes = "In progress"))
        assertNotEquals(first, second)
        pc.games.logSession(first.id, day, 15)
        phone.games.logSession(second.id, day, 15)
        phone.management.addTag(setOf(second), "Co-op")
        val session = phone.games.games.first().single().sessions.single()
        val image = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(16, 9, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray()
        val shot = phone.screenshots.add(
            ScreenshotDraft(second.id, "only-here.png", sessionId = session.id, description = "private-shot"), image,
        )
        pc.sync(settings)
        val before = phone.backup.exportJson()
        val skipped = phone.review(settings)
        assertEquals("rating", skipped.conflicts.single().field)
        assertEquals(before, phone.backup.exportJson())
        assertEquals(18, pc.games.games.first().single().details.rating)
        val review = phone.review(settings)
        assertEquals("9.0", review.conflicts.single().remote)
        assertTrue(review.changes.any { it.field == "gameAliases" && !it.incoming })
        review.confirm(setOf(review.conflicts.single().key))
        pc.sync(settings)
        assertContentEquals(image, phone.screenshots.read(shot.id))
        assertEquals(shot, phone.screenshots.list(second.id).first().single())
        assertTrue(pc.screenshots.list().first().isEmpty())
        for ((db, ref) in listOf(pc to first, phone to second)) {
            val saved = db.games.games.first().single()
            assertEquals(ref.id, saved.id)
            assertEquals(draft.copy(rating = 18, favorite = true, notes = "In progress"), saved.details)
            assertEquals(120L, saved.totalMinutes)
            assertEquals(2, saved.sessions.map { it.id }.distinct().size)
            assertEquals(setOf("Co-op"), db.management.entries.first().single().tags)
            val repeat = db.review(settings)
            assertTrue(repeat.changes.isEmpty() && repeat.conflicts.isEmpty())
        }
        val contents = root.resolve("shared").toFile().walkTopDown().filter { it.isFile }.joinToString { it.readText() }
        for (privateValue in listOf(shot.id, shot.sha256, shot.relativePath, shot.draft.fileName, shot.draft.description)) {
            assertFalse(privateValue in contents)
        }
        // Removing a public link and editing the edition must not break a confirmed alias.
        phone.enrichment.unlink(second, ProviderId.STEAM)
        phone.games.saveGame(second.id, phone.games.games.first().single().details.copy(edition = "Standard"))
        phone.sync(settings)
        pc.sync(settings)
        assertEquals("Standard", pc.games.games.first().single().details.edition)
        assertTrue(pc.enrichment.links(first).first().isEmpty())
        assertTrue(phone.review(settings).changes.isEmpty())
    }

    @Test
    fun separateNamesakesPlatformsEditionsVariantsAndAmbiguousCopies() = devices { pc, phone, settings, _ ->
        val draft = GameDraft("Same", "PC")
        pc.add(draft)
        pc.add(draft.copy(platform = "Deck"))
        phone.add(draft.copy(edition = "Deluxe"))
        phone.games.saveGame(null, draft)
        val dlc = phone.add(draft)
        val base = phone.games.saveGame(null, GameDraft("Base"))
        phone.games.addRelation(GameRelation(dlc.id, base, GameRelationType.DLC_OF))
        repeat(2) { phone.add(draft.copy(platform = "Deck")) }
        pc.sync(settings)
        phone.sync(settings)
        pc.sync(settings)
        for (db in listOf(pc, phone)) {
            assertEquals(8, db.games.games.first().size)
            assertEquals(GameRelationType.DLC_OF, db.games.relations.first().single().type)
            assertTrue(db.review(settings).changes.isEmpty())
        }
    }

    @Test
    fun aliasesAndSteamReferencesSurvivePartialRestoreAndRejectMalformedReferences() = devices { a, b, settings, root ->
        val draft = GameDraft("Puzzle", "PC")
        val first = a.add(draft)
        val second = b.add(draft)
        a.sync(settings)
        b.sync(settings)
        a.sync(settings)
        val other = a.games.saveGame(null, GameDraft("Extra"))
        assertFalse("gameAliases" in a.backup.exportSelection(setOf(MediaRef(MediaKind.GAME, other)), false))
        val json = a.backup.exportSelection(setOf(first), false)
        assertFalse("https:" in json)
        assertTrue(second.id in json)
        val restored = openMediaLibrary(root.resolve("restored.db"))
        try {
            assertFailsWith<IllegalArgumentException> { restored.backup.review(json.replace("\"620\"", "\"0620\"")) }
            assertFailsWith<IllegalArgumentException> { restored.backup.review(json.replace(second.id, first.id)) }
            restored.backup.restore(json)
            assertEquals(listOf(steam), restored.enrichment.links(first).first())
            assertEquals(json, restored.backup.exportJson())
            assertEquals(1, restored.backup.review(b.backup.exportJson()).skipped)
            assertTrue(restored.review(settings).changes.isEmpty())
        } finally {
            restored.close()
        }
    }

    @Test
    fun conflictingNotesAndPriorMinutesRequireSeparateChoices() = devices { a, b, settings, _ ->
        a.add(GameDraft("Game", notes = "A", priorMinutes = 60))
        b.add(GameDraft("Game", notes = "B", priorMinutes = 90))
        a.sync(settings)
        val review = b.review(settings)
        assertEquals(setOf("notes", "priorMinutes"), review.conflicts.map { it.field }.toSet())
        review.confirm(setOf(review.conflicts.single { it.field == "notes" }.key))
        a.sync(settings)
        for (db in listOf(a, b)) {
            val game = db.games.games.first().single()
            assertEquals("A", game.details.notes)
            assertEquals(90L, game.totalMinutes)
        }
    }

    @Test
    fun trashAgainstIndependentEditRequiresReviewForWorksAndSessions() = devices { a, b, settings, _ ->
        val game = a.add(GameDraft("Game"))
        a.games.logSession(game.id, day, 15)
        val event = a.games.games.first().single().sessions.single().id
        a.sync(settings)
        b.sync(settings)
        a.management.trash(setOf(game))
        b.games.saveGame(game.id, GameDraft("Updated"))
        a.sync(settings)
        val item = b.review(settings)
        assertEquals("trash", item.conflicts.single().field)
        item.confirm(emptySet())
        a.sync(settings)
        assertEquals("Updated", a.games.games.first().single().details.title)
        a.management.trashEvent(game, event)
        b.games.editSession(event, day, 20)
        a.sync(settings)
        val session = b.review(settings)
        assertEquals("trashedAt", session.conflicts.single().field)
        session.confirm(setOf(session.conflicts.single().key))
        a.sync(settings)
        for (db in listOf(a, b)) {
            assertTrue(db.games.games.first().single().sessions.isEmpty())
            assertEquals(20, db.management.trashedEvents.first().single().minutes)
            assertTrue(db.review(settings).changes.isEmpty())
        }
    }
}
