package app.momently.data.vault

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

class JournalIdentitiesTest {
    private fun document(prefix: String): JsonObject = Json.parseToJsonElement(
        """
        {
          "artists":[{"id":"$prefix-artist","name":"Singer"},{"id":"$prefix-guest","name":"Guest"}],
          "albums":[{"id":"$prefix-primary","artistId":"$prefix-artist","title":"Live"},
                    {"id":"$prefix-second","artistId":"$prefix-guest","title":"Live"}],
          "songs":[{"id":"song","artistId":"$prefix-artist","title":"Title"}],
          "credits":[{"songId":"song","artistId":"$prefix-guest","order":1}],
          "tracks":[{"songId":"song","albumId":"$prefix-primary"}],
          "releases":[{"songId":"song","albumId":"$prefix-second"}],
          "series":[{"id":"series","title":"Show"}],
          "seasons":[{"id":"$prefix-season","seriesId":"series","number":0}],
          "episodes":[{"id":"$prefix-episode","seasonId":"$prefix-season","number":1}],
          "seasonDetails":[{"seasonId":"$prefix-season","expectedEpisodes":4}],
          "episodeDetails":[{"episodeId":"$prefix-episode","title":"Pilot"}],
          "episodeSources":[{"episodeId":"$prefix-episode","showId":"7","externalId":"42"}],
          "episodeWatches":[{"id":"watch","episodeId":"$prefix-episode","note":"local-episode"}]
        }
        """.trimIndent(),
    ).jsonObject

    private fun JsonObject.replaceText(from: String, to: String) =
        Json.parseToJsonElement(toString().replace(from, to)).jsonObject

    @Test
    fun remapsOnlyKeysAndTheirForeignKeysIncludingReleasesAndSpecials() {
        val local = document("local")
        val remote = document("remote")
        val keys = JournalIdentities(local, remote, document("base"))
        assertEquals(local, keys.local)
        assertEquals(remote, keys.normalizedLocal)
        assertEquals(remote, keys.normalizedBase)
        assertEquals(local, keys.forLocal(remote))
        // Names are exact, and a season/album has a parent. No fuzzy match across scopes.
        val different = document("other").replaceText("Singer", "singer").replaceText(":\"series\"", ":\"other-show\"")
            .replaceText("watch", "other-watch")
        val separate = JournalIdentities(different, remote, null)
        assertEquals(different, separate.forLocal(separate.normalizedLocal))
        assertEquals("other-primary", separate.normalizedLocal.getValue("albums").jsonArray.first()
            .jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals(different["episodes"], separate.normalizedLocal["episodes"])
    }

    @Test
    fun rejectsDuplicateKeysIdCollisionsDanglingReferencesAndContradictoryEpisodeSources() {
        val local = document("local")
        val remote = document("remote")
        for (conflict in listOf(
            remote.replaceText("Guest", "Singer"),
            remote.replaceText("remote-guest", "local-artist"),
            remote.replaceText("remote-second", "local-primary"),
            remote.replaceText("remote-episode", "local-episode").replaceText("\"number\":1", "\"number\":2"),
            remote.replaceText("\"albumId\":\"remote-second\"", "\"albumId\":\"local-second\""),
            remote.replaceText("\"externalId\":\"42\"", "\"externalId\":\"43\""),
            remote.replaceText("\"number\":1", "\"number\":2"),
        )) {
            assertFailsWith<IllegalArgumentException> { JournalIdentities(local, conflict, null) }
        }
        assertFailsWith<IllegalArgumentException> {
            JournalIdentities(local, remote, document("base").replaceText("base-artist", "remote-guest"))
        }
    }

    @Test
    fun rejectsMovedHistoryDuringPreviewEvenIfOnlyTheAncestorRetainsTheOldOwner() {
        for ((table, field) in listOf(
            "movieWatches" to "movieId", "sessions" to "gameId", "listens" to "songId",
        )) {
            fun snapshot(owner: String) = Json.parseToJsonElement(
                """{"$table":[{"id":"event","$field":"$owner"}]}""",
            ).jsonObject
            assertFailsWith<IllegalArgumentException> {
                JournalIdentities(snapshot("first"), snapshot("second"), null)
            }
            assertFailsWith<IllegalArgumentException> {
                JournalIdentities(snapshot("second"), snapshot("second"), snapshot("first"))
            }
        }
        val local = document("local")
        val moved = document("remote").replaceText("\"number\":1", "\"number\":2")
        // Remove source evidence to isolate the episode watch owner check.
        assertFailsWith<IllegalArgumentException> {
            JournalIdentities(local, JsonObject(moved - "episodeSources"), null)
        }
    }

    @Test
    fun independentlyCreatedEpisodesKeepBothWatchesAndTheLocalServerBinding() = runBlocking {
        val dir = Files.createTempDirectory("momently-identity")
        val local = openMediaLibrary(dir.resolve("local.db"))
        val other = openMediaLibrary(dir.resolve("other.db"))
        try {
            val profile = ServerProfile("e", ServerKind.EMBY, "Home", "https://example.org/emby", "s", "u", "Ada")
            local.servers.save(profile)
            val show = RemoteItem("show", MediaKind.SERIES, "Series")
            local.servers.apply(profile.id, "shows", listOf(ImportChoice(show, null)))
            val binding = local.servers.bindings(profile.id).single()
            val base = local.backup.exportJson()
            other.backup.restore(base)
            val episode = RemoteEpisode("remote-episode", 1, 1, "Pilot", false, 0)
            local.servers.addEpisodes(binding, listOf(episode))
            local.series.recordEpisode(binding.ref.id, 1, 1, WatchDraft(null, "Local"))
            other.series.recordEpisode(binding.ref.id, 1, 1, WatchDraft(null, "Remote"))
            val before = local.backup.exportJson()
            val localJson = Json.parseToJsonElement(before).jsonObject
            val remote = Json.parseToJsonElement(other.backup.exportJson()).jsonObject
            val aliases = JournalIdentities(localJson, remote, Json.parseToJsonElement(base).jsonObject)
            val normalized = aliases.normalizedLocal
            assertNotEquals(localJson["episodes"], remote["episodes"])
            assertEquals(remote["episodes"], normalized["episodes"])
            val allWatches = normalized.getValue("episodeWatches").jsonArray + remote.getValue("episodeWatches").jsonArray
            val merged = JsonObject(normalized + ("episodeWatches" to JsonArray(allWatches)))
            local.backup.applyMerged(before, aliases.forLocal(merged).toString())
            val saved = local.series.entries.first().single().seasons.single().episodes.single()
            assertEquals(listOf("Remote", "Local"), saved.watches.map { it.note })
            assertEquals(episode.id, local.servers.watchedLinks(binding).single().remoteId)
            assertEquals(localJson["episodes"], Json.parseToJsonElement(local.backup.exportJson()).jsonObject["episodes"])
        } finally {
            local.close()
            other.close()
            dir.toFile().deleteRecursively()
        }
    }
}
