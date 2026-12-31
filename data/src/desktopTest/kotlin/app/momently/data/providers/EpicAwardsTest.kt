package app.momently.data.providers

import app.momently.data.PlatformSource
import app.momently.data.servers.StoreSession
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class EpicAwardsTest {
    private val account = "abcdef0123456789".repeat(2)
    private val session = StoreSession(account, "sample-epic-grant", 4_000_000_000L)
    private val item = StoreGame(GameStore.EPIC, account, "space:sku", "Example")
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val response = """
        {"data":{
          "Achievement":{"productAchievementsRecordBySandbox":{
            "sandboxId":"space","totalAchievements":2,"achievements":[
              {"achievement":{"name":"ONE","unlockedDisplayName":"第一步","hidden":false,"tier":{"name":"Gold"}}},
              {"achievement":{"name":"TWO","lockedDisplayName":"Secret","hidden":true}}
            ]}},
          "PlayerAchievement":{"playerAchievementGameRecordsBySandbox":{"records":[
            {"totalUnlocked":1,"playerAchievements":[
              {"playerAchievement":{"epicAccountId":"$account","sandboxId":"space","achievementName":"ONE",
                "unlocked":true,"unlockDate":"2025-01-01T00:00:00Z","progress":1}}
            ]}
          ]}}
        }}
    """

    @Test fun bindsTheSessionAndOnlySavesExplicitPlayerRows() = runTest {
        var count = 0
        HttpClient(MockEngine { request ->
            count++
            assertEquals("https://launcher.store.epicgames.com/graphql", request.url.toString())
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("Bearer sample-epic-grant", request.headers[HttpHeaders.Authorization])
            val payload = request.body.toByteArray().decodeToString()
            assertFalse(session.access in payload)
            val values = Json.parseToJsonElement(payload).jsonObject.getValue("variables").jsonObject
            assertEquals(account, values.field("account"))
            assertEquals("space", values.field("sandbox"))
            assertEquals("zh-CN", values.field("locale"))
            respond(response, headers = json)
        }) { followRedirects = false }.use { client ->
            val library = listOf(item, item, item.copy(accountId = "b".repeat(32), externalId = "other:item"),
                StoreGame(GameStore.STEAM, "local", "620", "Portal 2"))
            val row = readEpicAwards(client, session, library, "zh-Hans").single()
            assertEquals(1, count)
            assertEquals(PlatformSource.EPIC, row.platform)
            assertEquals("space:sku", row.holdingId)
            assertEquals(account, row.accountId)
            assertEquals("space", row.externalId)
            assertFalse(row.complete)
            val award = row.awards.single()
            assertEquals("第一步", award.name)
            assertTrue(award.unlocked)
            assertEquals(1735689600L, award.unlockedAt)
            assertEquals("Gold", award.tier)
            assertFalse(session.access in row.toString())
        }
    }

    @Test fun rejectsCrossAccountAndCrossGameRowsAndUnknownFlags() = runTest {
        val replies = listOf(
            response.replace(account, "b".repeat(32)),
            response.replace("space", "another"),
            response.replace("\"unlocked\":true", "\"unlocked\":null"),
            """{"data":{"Achievement":null,"PlayerAchievement":null}}""",
            response.replace("\"data\":", "\"errors\":[{}],\"data\":"),
        )
        var i = 0
        HttpClient(MockEngine { respond(replies[i++], headers = json) }) { followRedirects = false }.use { client ->
            repeat(replies.size) { assertTrue(readEpicAwards(client, session, listOf(item), "en").isEmpty()) }
        }
    }

    @Test fun duplicateCatalogItemsDoNotChooseAnEdition() = runTest {
        HttpClient(MockEngine { respond(response, headers = json) }) { followRedirects = false }.use { client ->
            val games = listOf(item, item.copy(externalId = "space:second"))
            val row = readEpicAwards(client, session, games, "en").single()
            assertNull(row.holdingId)
            assertEquals("space", row.externalId)
        }
    }

    @Test fun doesNotFollowRedirectsLeakDiagnosticsOrContinueAfterRateLimits() = runTest {
        HttpClient(MockEngine { fail("Invalid session or redirects allowed") }).use { client ->
            assertFailsWith<StoreSignInUnavailableException> { readEpicAwards(client, session, listOf(item), "en") }
        }
        var count = 0
        HttpClient(MockEngine {
            when (count++) {
                0 -> respond("", HttpStatusCode.Forbidden)
                1 -> respond("", HttpStatusCode.TooManyRequests)
                2 -> respond("""{"errors":[{"extensions":{"code":"FORBIDDEN"}}]}""", headers = json)
                else -> error(session.access)
            }
        }) { followRedirects = false }.use { client ->
            val games = listOf(item, item.copy(externalId = "other:item"))
            assertFailsWith<StoreSessionExpiredException> {
                readEpicAwards(client, StoreSession(account, session.access, 0), games, "en")
            }
            assertFailsWith<ProviderAccessException> { readEpicAwards(client, session, games, "en") }
            assertFailsWith<ProviderBusyException> { readEpicAwards(client, session, games, "en") }
            assertFailsWith<ProviderAccessException> { readEpicAwards(client, session, games, "en") }
            val error = assertFailsWith<StoreSignInUnavailableException> { readEpicAwards(client, session, games, "en") }
            assertEquals(4, count)
            assertFalse(session.access in error.toString())
            assertNull(error.cause)
        }
    }
}
