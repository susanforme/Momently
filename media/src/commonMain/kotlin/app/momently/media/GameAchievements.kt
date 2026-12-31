package app.momently.media

import kotlinx.serialization.Serializable

/** Player unlocks are read-only observations. A missing timestamp is not the Unix epoch. */
@Serializable
data class GameAchievement(
    val code: String,
    val name: String,
    val description: String,
    val hidden: Boolean,
    val icon: String?,
    val lockedIcon: String?,
    val unlocked: Boolean,
    val unlockedAt: Long?,
) {
    init {
        require(code.isNotBlank() && code.length <= 256 && code.none(Char::isISOControl))
        require(name.isNotBlank() && name.length <= 1024 && description.length <= 8192)
        require(unlockedAt == null || (unlocked && unlockedAt in 1..253402300799L))
    }
    val visibleIcon: String? get() = when {
        unlocked -> icon
        hidden -> null
        else -> lockedIcon
    }
}

@Serializable
data class GameAchievementSet(
    val accountId: String,
    val appId: String,
    val language: String,
    val checkedAt: Long,
    val items: List<GameAchievement>,
) {
    init {
        require(accountId.length == 17 && accountId.all { it in '0'..'9' })
        require(appId.toUIntOrNull()?.takeIf { it > 0u }?.toString() == appId)
        require(language in setOf("en", "zh-Hans") && checkedAt in 1..253402300799L)
        require(items.size <= 5000 && items.map { it.code }.toSet().size == items.size)
    }
}

interface AchievementSource {
    suspend fun achievementAccount(): String?
    suspend fun steamAchievements(
        accountId: String, appId: String, language: String, key: String,
        known: List<GameAchievement>, refreshSchema: Boolean,
    ): List<GameAchievement>
    suspend fun achievementIcon(appId: String, url: String): ByteArray
}
