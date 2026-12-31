package app.momently.data.vault

import app.momently.data.SteamTitle
import app.momently.data.openMediaLibrary
import app.momently.data.saveSteamTitles
import app.momently.data.savedSteamTitles
import app.momently.data.steamTitles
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
    fun steamNamesRoundTripOnlyForSelectedGamesWithUnambiguousOwnership() = devices { a, b, _, root ->
        val linked = a.add(GameDraft("Original", customTitle = "Mine"))
        val item = StoreGame(GameStore.STEAM, "local", "400", "First game")
        val held = MediaRef(MediaKind.GAME, a.games.confirmStoreGames(a.games.previewStoreGames(listOf(item))).single())
        a.enrichment.unlink(held, ProviderId.STEAM)
        val en = SteamTitle("620", "en", "Portal 2")
        val zh = SteamTitle("620", "zh-Hans", "传送门 2")
        val first = SteamTitle("400", "en", "Portal One")
        val unused = SteamTitle("999", "en", "Unused draft")
        a.enrichment.saveSteamTitles(listOf(en, zh, first, unused))
        val selected = a.backup.exportSelection(setOf(linked), false)
        assertTrue(zh.name in selected && en.name in selected)
        assertTrue(first.name !in selected && unused.name !in selected)
        assertFailsWith<IllegalArgumentException> {
            b.backup.preview(selected.replaceFirst("\"appId\":\"620\"", "\"appId\":\"999\""))
        }
        assertFailsWith<IllegalArgumentException> { b.backup.preview(selected.replace(zh.name, " ")) }
        val newer = en.copy(name = "Portal II")
        b.enrichment.saveSteamTitles(listOf(newer))
        b.backup.restore(selected)
        assertEquals(listOf(newer, zh), b.enrichment.savedSteamTitles("620"))
        assertEquals("Mine", b.games.games.first().single().details.displayTitle)
        assertTrue(b.enrichment.savedSteamTitles("400").isEmpty())

        val full = a.backup.exportJson(true)
        assertFalse(unused.name in full)
        val restored = openMediaLibrary(root.resolve("restored.db"))
        try {
            restored.backup.restore(full)
            assertEquals(mapOf(linked.id to listOf(en, zh), held.id to listOf(first)), restored.enrichment.steamTitles().first())
            assertEquals(full, restored.backup.exportJson(true))
        } finally {
            restored.close()
        }
        assertFailsWith<AlreadyLinked> { a.enrichment.link(held, steam) }
        a.games.saveGame(held.id, a.games.games.first().single { it.id == held.id }.details.copy(edition = "Other"))
        a.enrichment.link(held, steam)
        assertFalse("steamTitles" in a.backup.exportSelection(setOf(held), false))
    }

    @Test
    fun aStoreTranslationRefreshDoesNotCreateAPersonalEditOrConflict() = devices { pc, phone, settings, _ ->
        pc.add(GameDraft("Original"))
        val en = SteamTitle("620", "en", "Portal 2")
        val alternative = en.copy(name = "Portal II")
        pc.enrichment.saveSteamTitles(listOf(en))
        pc.sync(settings)
        phone.sync(settings)
        phone.enrichment.saveSteamTitles(listOf(alternative))
        for (device in listOf(phone, pc)) {
            val review = device.review(settings)
            assertTrue(review.changes.isEmpty() && review.conflicts.isEmpty())
            review.confirm(emptySet())
        }
        assertEquals(listOf(en), pc.enrichment.savedSteamTitles("620"))
        assertEquals(listOf(alternative), phone.enrichment.savedSteamTitles("620"))
    }

    @Test
    fun personalTitlesMergeIndependentlyFromTheOriginalNameAndCanBeCleared() = devices { pc, phone, settings, _ ->
        val draft = GameDraft("Test Chambers")
        val a = pc.add(draft.copy(customTitle = "Co-op run"))
        val b = phone.add(draft.copy(notes = "Puzzle"))
        pc.sync(settings)
        phone.sync(settings)
        pc.sync(settings)
        suspend fun MediaLibrary.entry() = games.games.first().single().details
        val merged = draft.copy(customTitle = "Co-op run", notes = "Puzzle")
        assertEquals(merged, phone.entry())
        assertEquals(merged, pc.entry())

        pc.games.saveGame(a.id, merged.copy(customTitle = "Desktop"))
        phone.games.saveGame(b.id, merged.copy(customTitle = "Pocket"))
        pc.sync(settings)
        val preview = phone.review(settings)
        val conflict = preview.conflicts.single()
        assertEquals("customTitle", conflict.field)
        assertEquals("Pocket", conflict.local)
        assertEquals("Desktop", conflict.remote)
        assertEquals("Pocket", phone.entry().displayTitle)
        preview.confirm(setOf(conflict.key))
        assertEquals("Desktop", phone.entry().displayTitle)

        phone.games.saveGame(b.id, merged.copy(customTitle = ""))
        phone.sync(settings)
        pc.sync(settings)
        assertEquals(draft.title, pc.entry().displayTitle)
        assertEquals(merged.copy(customTitle = ""), pc.entry())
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
        phone.add(draft.copy(platform = "Deck"))
        // An explicitly linked copy of this edition is already present. Keep manual copies separate.
        val manual = phone.games.saveGame(null, draft.copy(platform = "Deck"))
        assertFailsWith<AlreadyLinked> { phone.enrichment.link(MediaRef(MediaKind.GAME, manual), steam) }
        phone.games.saveGame(null, draft.copy(platform = "Deck"))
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
