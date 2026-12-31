package app.momently.data.providers

import app.momently.data.EpicCatalog
import app.momently.data.PlatformSnapshot
import app.momently.data.epicSnapshot
import app.momently.data.servers.StoreSession
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.*
import io.ktor.http.*
import kotlin.time.Clock
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private const val STORE_GRAPHQL = "https://launcher.store.epicgames.com/graphql"
private val awardRequests = RequestGate(300)

// Request definitions and the signed-in player's observations for the same sandbox in one round trip.
private const val QUERY = """
query MomentlyAwards(${'$'}sandbox: String!, ${'$'}account: String!, ${'$'}locale: String!) {
  Achievement {
    productAchievementsRecordBySandbox(sandboxId: ${'$'}sandbox, locale: ${'$'}locale) {
      sandboxId totalAchievements
      achievements {
        achievement {
          name hidden unlockedDisplayName lockedDisplayName unlockedDescription lockedDescription tier { name }
        }
      }
    }
  }
  PlayerAchievement {
    playerAchievementGameRecordsBySandbox(epicAccountId: ${'$'}account, sandboxId: ${'$'}sandbox) {
      records {
        totalUnlocked
        playerAchievements {
          playerAchievement { epicAccountId sandboxId achievementName unlocked unlockDate progress }
        }
      }
    }
  }
}
"""

/** Only an existing user grant with access to Epic's achievement service can authorize this read. */
internal suspend fun readEpicAwards(
    client: HttpClient, session: StoreSession, items: List<StoreGame>, language: String,
): List<PlatformSnapshot> = try {
    check(client.pluginOrNull(HttpRedirect) == null)
    require(session.account.matches(Regex("[a-f0-9]{32}")))
    require(session.access.length in 1..16_384 && session.access.all { it.code in 33..126 })
    require(items.size <= 100_000)
    val games = items.asSequence().filter { it.store == GameStore.EPIC && it.accountId == session.account }
        .distinctBy { it.externalId }.groupBy { it.externalId.substringBefore(':') }
    val locale = if (language.startsWith("zh", ignoreCase = true)) "zh-CN" else "en-US"
    val results = mutableListOf<PlatformSnapshot>()
    var total = 0
    require(games.size <= 5000)
    for ((sandbox, editions) in games) {
        currentCoroutineContext().ensureActive()
        if (sandbox in setOf(".", "..", "ue")) continue
        if (session.expiresAt <= Clock.System.now().epochSeconds) throw StoreSessionExpiredException()
        val payload = buildJsonObject {
            put("query", QUERY)
            putJsonObject("variables") {
                put("account", session.account)
                put("sandbox", sandbox)
                put("locale", locale)
            }
        }
        val response = awardRequests.read {
            client.preparePost(STORE_GRAPHQL) {
                bearerAuth(session.access)
                contentType(ContentType.Application.Json)
                header(HttpHeaders.UserAgent, "Momently/0.1")
                header(HttpHeaders.CacheControl, "no-store")
                setBody(payload.toString())
            }.execute {
                if (it.status == HttpStatusCode.NotFound) "null"
                else it.epicJson(8 * 1024 * 1024).toString().also { text ->
                    check(!text.contains(session.access))
                }
            }
        } as? JsonObject ?: continue
        val row = response.snapshot(session.account, sandbox, editions.singleOrNull()) ?: continue
        total += row.awards.size
        require(total <= 200_000)
        results += row
    }
    results
} catch (e: CancellationException) {
    throw e
} catch (e: StoreSessionExpiredException) {
    throw e
} catch (e: ProviderBusyException) {
    throw e
} catch (e: ProviderAccessException) {
    throw e
} catch (_: Exception) {
    // Keep the original exception, URL, response and bearer credentials out of diagnostics.
    throw StoreSignInUnavailableException()
}

private fun JsonObject.snapshot(account: String, sandbox: String, item: StoreGame?): PlatformSnapshot? {
    fun JsonObject.obj(key: String) = this[key] as? JsonObject
    val errors = get("errors") as? JsonArray
    if (!errors.isNullOrEmpty()) {
        for (error in errors) {
            val extra = (error as? JsonObject)?.obj("extensions") ?: continue
            when (extra.field("code").uppercase()) {
                "401", "403", "FORBIDDEN", "UNAUTHENTICATED", "UNAUTHORIZED" -> throw ProviderAccessException()
                "429", "RATE_LIMITED", "TOO_MANY_REQUESTS" -> throw ProviderBusyException()
            }
        }
        return null
    }
    val data = obj("data") ?: return null
    val schema = data.obj("Achievement")?.obj("productAchievementsRecordBySandbox") ?: return null
    val progress = data.obj("PlayerAchievement")?.obj("playerAchievementGameRecordsBySandbox") ?: return null
    val record = (progress["records"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
    if (schema.field("sandboxId") != sandbox) return null
    val definitions = schema["achievements"] as? JsonArray ?: return null
    if (definitions.size !in 1..5000) return null
    for (node in listOf(progress, record)) {
        if ("sandboxId" in node && node.field("sandboxId") != sandbox) return null
        if ("epicAccountId" in node && node.field("epicAccountId") != account) return null
        if ("productId" in node && node.field("productId") != schema.field("productId")) return null
    }
    // An edition cannot be inferred when two catalog items share this sandbox.
    val catalog = EpicCatalog(
        item?.title ?: "Epic · $sandbox", item?.externalId?.substringAfter(':'),
        JsonObject(schema + ("total_achievements" to (schema["totalAchievements"] ?: JsonNull))),
    )
    // The shared mapper consumes only explicit player rows. Missing entries stay unknown.
    val result = epicSnapshot(sandbox, record, catalog) ?: return null
    if (result.accountId != account) return null
    return result.copy(origin = "Epic Games")
}
