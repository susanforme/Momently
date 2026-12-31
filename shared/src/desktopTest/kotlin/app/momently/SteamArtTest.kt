package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.*
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SteamArtTest {
    @Test fun offlineGameDetailDisplaysLocalSteamImagesAndConcealsHiddenOnes() {
        val folder = Files.createTempDirectory("art-panel")
        val db = openMediaLibrary(folder.resolve("library.db"))
        val appearance = AppearanceState(object : AppearanceStore {
            override fun read(key: String) = if (key == "data.GAME") "off" else null
            override fun write(key: String, value: String) {}
        })
        val files = object : BackupFiles by NoDocuments, ClientReader {
            override val steamIcons = object : SteamIconFiles {
                override fun definitions(appId: String) = mapOf(
                    "first" to SteamIcons("https://shared.steamstatic.com/community_assets/images/apps/620/first.png", null),
                    "secret" to SteamIcons(null, "https://shared.steamstatic.com/community_assets/images/apps/620/secret.png"),
                )
                override fun readIcon(appId: String, url: String): ByteArray {
                    assertTrue(url.endsWith("first.png"))
                    return Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=")
                }
            }
            override suspend fun readClient(platform: PlatformSource, choose: Boolean, language: String) =
                error("No rescan required")
        }
        try {
            val store = checkNotNull(db.enrichment.clientProgress)
            val saved = PlatformSnapshot(PlatformSource.STEAM, "Steam", "76561198000000001", "620", "Example",
                listOf(PlatformAward("first", "First", true), PlatformAward("secret", "Spoiler", false, hidden = true)),
                holdingId = "620")
            val id = runBlocking { store.confirm(store.review(listOf(saved)), mapOf(saved.identity to null)).single() }
            runDesktopComposeUiTest(1120, 900) {
                setContent {
                    CompositionLocalProvider(LocalAppearance provides appearance) {
                        WithMetadata(db.enrichment, files) { GameShelf(db.games, db.management, null) }
                    }
                }
                fun ready(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 15000) {
                        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag, useUnmergedTree = true)
                }
                ready("entry-$id").performClick()
                ready("gameTabAchievements").performScrollTo().performClick()
                ready("steamAchievementImage").performScrollTo().assertIsDisplayed()
                onAllNodesWithTag("steamAchievementImage", useUnmergedTree = true).assertCountEquals(1)
                onNodeWithText("Spoiler", useUnmergedTree = true).assertDoesNotExist()
            }
        } finally {
            db.close()
            folder.toFile().deleteRecursively()
        }
    }
}
