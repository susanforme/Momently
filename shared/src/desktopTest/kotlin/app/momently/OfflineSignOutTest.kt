package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.data.servers.TokenVault
import app.momently.data.servers.openServers
import app.momently.media.*
import app.momently.resources.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalTestApi::class)
class OfflineSignOutTest {
    @Test
    fun disconnectedAccountCanCancelThenRetryCleanupWithoutLosingLinks() {
        val profile = ServerProfile("home", ServerKind.EMBY, "Home", "https://media.invalid", "host", "user", "Ada")
        val saved = SyncOptions(remember = true, intervalMinutes = 60)
        val vault = object : TokenVault {
            var locked = true
            var attempts = 0
            val deleted = mutableListOf<ServerProfile>()
            override suspend fun read(profile: ServerProfile): String? = error("No reconnect expected")
            override suspend fun write(profile: ServerProfile, token: String): Unit = error("No login expected")
            override suspend fun delete(profile: ServerProfile) {
                attempts++
                check(!locked)
                deleted += profile
            }
        }
        val folder = Files.createTempDirectory("momently-offline-signout")
        val library = openMediaLibrary(folder.resolve("library.db"))
        val manager = openServers(library.servers, vault)
        try {
            val binding = runBlocking {
                val item = RemoteItem("film", MediaKind.MOVIE, "Local film")
                library.servers.save(profile)
                library.servers.configure(profile.id, saved)
                library.servers.apply(profile.id, "films", listOf(ImportChoice(item, null)))
                val row = library.servers.bindings(profile.id).single()
                val png = ByteArrayOutputStream()
                ImageIO.write(BufferedImage(8, 12, BufferedImage.TYPE_INT_RGB), "png", png)
                val poster = inspectArtwork(png.toByteArray(), ArtworkSource.SERVER).copy(linkedId = "home:film")
                library.enrichment.setArtwork(row.ref, poster)
                row
            }
            val failure = runBlocking { getString(Res.string.server_cleanup_vault) }
            val success = runBlocking { getString(Res.string.server_signout_notice) }
            runComposeUiTest {
                setContent {
                    MomentlyTheme { Box(Modifier.width(320.dp)) { ServerScreen(manager) {} } }
                }
                fun await(matcher: SemanticsMatcher) {
                    waitUntil(timeoutMillis = 10_000) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
                }
                fun openConfirmation() {
                    await(hasTestTag("serverSignOut-home") and isEnabled())
                    onNodeWithTag("serverSignOut-home").performScrollTo().performClick()
                    onNodeWithText("Ada · https://media.invalid", substring = true).assertExists()
                }
                openConfirmation()
                onNodeWithTag("serverCancel").performClick()
                onNodeWithTag("serverNotice").assertDoesNotExist()
                assertEquals(0, vault.attempts)
                openConfirmation()
                onNodeWithTag("serverConfirm").performClick()
                await(hasTestTag("serverNotice") and hasText(failure))
                runBlocking {
                    assertEquals(saved, manager.status(profile).options)
                    assertNotNull(library.enrichment.artwork(binding.ref).first())
                }
                runOnIdle { vault.locked = false }
                openConfirmation()
                onNodeWithTag("serverConfirm").performClick()
                await(hasTestTag("serverNotice") and hasText(success))
                // The notice can arrive before the account flow has emitted the refreshed profile.
                await(hasTestTag("serverLogin-home") and isEnabled())
                onNodeWithTag("serverLogin-home").performScrollTo().assertIsDisplayed().assertIsEnabled()
            }
            runBlocking {
                assertEquals(listOf(profile), vault.deleted)
                assertEquals(SyncOptions(), manager.status(profile).options)
                assertNull(library.enrichment.artwork(binding.ref).first())
                assertEquals(listOf(binding), library.servers.bindings(profile.id))
                assertEquals(binding.ref.id, library.movies.entries.first().single().id)
            }
        } finally {
            manager.close()
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
