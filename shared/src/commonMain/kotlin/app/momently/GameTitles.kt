package app.momently

import app.momently.data.SteamTitle
import app.momently.media.Game
import app.momently.media.GameStore
import app.momently.media.metadataLanguageRank

private val titleSpacing = Regex("\\s+")
private fun String.titleKey() = replace("™", "").replace("®", "").trim().lowercase().replace(titleSpacing, " ")

/** Display-only names. Keep the original game for editing, duplicate checks and persistence. */
internal class GameTitles(
    private val stored: Map<String, List<SteamTitle>>,
    private val preferred: String,
) {
    fun primary(game: Game): String {
        if (game.details.customTitle.isNotBlank()) return game.details.customTitle
        val local = game.details.title
        val names = stored[game.id] ?: return local
        val best = names.minByOrNull { metadataLanguageRank(it.language, preferred) } ?: return local
        if (best.name == local) return local
        val key = local.titleKey()
        val imported = game.holdings.any {
            it.item.store == GameStore.STEAM && it.item.externalId == best.appId && it.item.title.titleKey() == key
        }
        return if (imported || names.any { it.name.titleKey() == key }) best.name else local
    }

    fun alternatives(game: Game, original: String?): List<String> {
        val main = primary(game).titleKey()
        return (listOfNotNull(original, game.details.title) + stored[game.id].orEmpty()
            .sortedBy { metadataLanguageRank(it.language, preferred) }.map { it.name })
            .distinctBy { it.titleKey() }.filterNot { it.titleKey() == main }
    }

    fun matches(game: Game, query: String): Boolean =
        game.matches(query) || stored[game.id].orEmpty().any { it.name.contains(query.trim(), ignoreCase = true) }
}
