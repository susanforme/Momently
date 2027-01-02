package app.momently

import androidx.compose.runtime.Composable
import app.momently.data.SteamTitle
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.resources.Res
import app.momently.resources.add_loading
import org.jetbrains.compose.resources.stringResource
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
    fun primary(game: Game): String = primary(game, stored[game.id].orEmpty())

    @Composable
    fun display(game: Game): String {
        val resolved = rememberSteamLookup(MediaRef(MediaKind.GAME, game.id), preferred)
        val names = stored[game.id].orEmpty()
        if (!preferred.startsWith("zh", true) || game.details.customTitle.isNotBlank() ||
            names.any { it.language == "zh-Hans" }) return primary(game)

        val key = game.details.title.titleKey()
        val fromSteam = game.holdings.any { it.item.store == GameStore.STEAM && it.item.title.titleKey() == key } ||
            names.any { it.name.titleKey() == key }
        if (!fromSteam) return primary(game)
        if (resolved == null) return stringResource(Res.string.add_loading)
        return primary(game, resolved.ifEmpty { names })
    }

    private fun primary(game: Game, names: List<SteamTitle>): String {
        if (game.details.customTitle.isNotBlank()) return game.details.customTitle
        val local = game.details.title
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
