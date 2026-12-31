package app.momently.data

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.Instant
import java.time.format.DateTimeParseException

private const val PLAYNITE_PLUGIN = "e6aad2c9-6e06-4d8d-ac55-ac3b252b5f7b"
private const val PLAYNITE_DB = "achievement_cache.db"

// PlayniteAchievements stores its SQLite cache under the plugin GUID. Only inspect that
// exact file, including for a portable installation chosen by the user.
internal fun scanLocalPlaynite(platform: PlatformSource, root: File? = null): List<PlatformSnapshot> {
    if (platform !in setOf(PlatformSource.PSN, PlatformSource.EPIC, PlatformSource.GOG)) return emptyList()
    val base = root ?: System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
        ?.let { File(it, "Playnite") } ?: return emptyList()
    val candidates = buildList {
        if (root != null) add(base)
        for (plugin in listOf(PLAYNITE_PLUGIN, "PlayniteAchievements")) {
            add(base.resolve("ExtensionsData/$plugin"))
            if (root != null) add(base.resolve(plugin))
        }
    }
    val path = candidates.firstNotNullOfOrNull { folder ->
        val file = folder.resolve(PLAYNITE_DB).toPath().toAbsolutePath().normalize()
        file.takeIf {
            Files.isRegularFile(it, NOFOLLOW_LINKS) &&
                generateSequence(it.parent) { parent -> parent.parent }.none(Files::isSymbolicLink) &&
                listOf("-wal", "-shm", "-journal").none { suffix ->
                    Files.isSymbolicLink(it.resolveSibling(PLAYNITE_DB + suffix))
                }
        }
    } ?: return emptyList()
    return DriverManager.getConnection("jdbc:sqlite:${path.toUri().toASCIIString()}?mode=ro").use { db ->
        db.createStatement().use { sql ->
            sql.execute("PRAGMA query_only=ON")
            sql.execute("PRAGMA trusted_schema=OFF")
            sql.execute("PRAGMA busy_timeout=1000")
        }
        // v22 renamed the physical table. Its compatibility view includes custom overrides,
        // so read the provider's actual definitions on both sides of the rename.
        val definitions = db.createStatement().use { sql ->
            sql.executeQuery("""
                SELECT name FROM sqlite_master WHERE type='table'
                AND name IN ('PlatformDefinitions', 'AchievementDefinitions')
                ORDER BY name DESC LIMIT 1
            """.trimIndent()).use {
                check(it.next())
                if (it.getString(1) == "PlatformDefinitions") "PlatformDefinitions" else "AchievementDefinitions"
            }
        }
        db.prepareStatement("""
            SELECT u.Id AS Owner, u.CreatedUtc, u.ExternalUserId, g.Id AS Game,
                g.ProviderGameKey, g.ProviderGameId, g.PlayniteGameId, g.GameName,
                p.TotalAchievements, p.AchievementsUnlocked,
                d.ApiName, d.DisplayName, substr(d.Description,1,8192) AS Details,
                d.Hidden, d.TrophyType, a.Unlocked, a.UnlockTimeUtc, a.ProgressNum, a.ProgressDenom
            FROM Users u JOIN UserGameProgress p ON p.UserId=u.Id
            JOIN Games g ON g.Id=p.GameId AND g.ProviderKey=u.ProviderKey COLLATE NOCASE
            JOIN UserAchievements a ON a.UserGameProgressId=p.Id
            JOIN $definitions d ON d.Id=a.AchievementDefinitionId AND d.GameId=g.Id
            WHERE u.IsCurrentUser=1 AND u.FriendSource IS NULL AND u.ProviderKey=? COLLATE NOCASE
              AND a.Unlocked IN (0,1) AND d.Hidden IN (0,1)
              AND length(d.ApiName) BETWEEN 1 AND 512 AND length(g.GameName) BETWEEN 1 AND 1024
            LIMIT 250001
        """.trimIndent()).use { query ->
            query.setString(1, platform.name)
            query.executeQuery().use { it.playniteSnapshots(platform) }
        }
    }
}

private class PlayniteGame(
    val account: String, val id: String, val title: String, val total: Int, val unlocked: Int,
) {
    val awards = linkedMapOf<String, PlatformAward>()
    var ambiguous = false
}

private fun ResultSet.label(column: String, limit: Int = 512): String? =
    getString(column)?.trim()?.takeIf { it.length in 1..limit && it.none(Char::isISOControl) }

private fun ResultSet.playniteGame(): PlayniteGame? {
    val user = label("ExternalUserId", 256) ?: return null
    // PSN, Epic and GOG in v4.3.4 often have an "unmapped" account. Scope that
    // identity to the local profile row; never use a shared literal across libraries.
    val account = if (user.equals("unmapped", true)) {
        val created = label("CreatedUtc", 64) ?: return null
        "Playnite-local:${getLong("Owner")}:$created"
    } else user
    val id = label("ProviderGameKey") ?: label("ProviderGameId")
        ?: label("PlayniteGameId", 64)?.let { "local:$it" } ?: return null
    return PlayniteGame(account, id, label("GameName", 1024) ?: return null,
        getInt("TotalAchievements"), getInt("AchievementsUnlocked"))
}

private fun ResultSet.playniteSnapshots(platform: PlatformSource): List<PlatformSnapshot> {
    val games = linkedMapOf<Pair<Long, Long>, PlayniteGame>()
    var count = 0
    var chars = 0
    while (next()) {
        check(++count <= 250_000)
        val key = getLong("Owner") to getLong("Game")
        val game = games[key] ?: (playniteGame() ?: continue).also { games[key] = it }
        val code = label("ApiName") ?: continue
        val unlocked = getInt("Unlocked") == 1
        val time = if (unlocked) label("UnlockTimeUtc", 64)?.let {
            try { Instant.parse(it).epochSecond.takeIf { timestamp -> timestamp in 1..253402300799L } }
            catch (_: DateTimeParseException) { null }
        } else null
        val target = getLong("ProgressDenom").takeIf { it > 0 }
        val progress = getLong("ProgressNum").takeIf { !wasNull() && target != null && it in 0..target }
        val award = PlatformAward(
            code, label("DisplayName", 1024) ?: code, unlocked, time,
            getString("Details").orEmpty().take(8192), getInt("Hidden") == 1,
            progress, target?.takeIf { progress != null }, label("TrophyType", 32).orEmpty(),
        )
        chars += award.description.length + award.name.length + code.length
        check(chars <= 48 * 1024 * 1024)
        if (game.awards.put(code, award) != null || game.awards.size > 10_000) game.ambiguous = true
    }
    // The same set can be attached to multiple local games. Do not guess which copy is current.
    return games.values.groupBy { it.account to it.id }.values.mapNotNull { matches ->
        val game = matches.singleOrNull()?.takeUnless { it.ambiguous || it.awards.isEmpty() } ?: return@mapNotNull null
        val awards = game.awards.values.sortedBy { it.code }
        PlatformSnapshot(platform, "Playnite", game.account, game.id, game.title, awards,
            complete = awards.size == game.total && awards.count { it.unlocked } == game.unlocked)
    }
}
