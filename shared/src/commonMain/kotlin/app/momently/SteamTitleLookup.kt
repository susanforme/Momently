package app.momently

import androidx.compose.runtime.*
import app.momently.data.*
import app.momently.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

private fun String.hasHan() = any { it in '\u3400'..'\u9fff' }

private suspend fun <T> optionalTitle(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) { throw e }
catch (_: Exception) { null }

/** Titles are display hints, never edits. Serialize per AppID and avoid retry storms on missing translations. */
internal class SteamTitleLookup(private val store: EnrichmentStore, private val api: MetadataService) {
    private val requests = Semaphore(3)
    private val locks = Array(16) { Mutex() }
    private val recent = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()
    private val cooldown = Mutex()

    private suspend fun storeName(id: String, language: String) = optionalTitle {
        requests.withPermit {
            withTimeoutOrNull(8_000) {
                api.steamDetails(id, language).candidate.takeIf {
                    it.provider == ProviderId.STEAM && it.externalId == id
                }?.title
            }
        }
    }

    suspend fun load(
        id: String, language: String, allowWiki: Boolean, supplied: String? = null,
    ): List<SteamTitle> = locks[id.hashCode().mod(locks.size)].withLock {
        val page = GamePage.Steam.resolve(id)?.takeIf { it.externalId == id } ?: return@withLock emptyList()
        val chinese = language.startsWith("zh", true)
        val locale = if (chinese) "zh-Hans" else "en"
        val cached = store.cachedSteamTitles(id).filter { allowWiki || it.wikiId == null }
        val localized = cached.firstOrNull { it.language == locale }
        val english = cached.firstOrNull { it.language == "en" }
        if (supplied == null && localized != null && english != null) return@withLock cached
        val key = "$id:$locale:$allowWiki"
        if (supplied == null && cooldown.withLock {
            val last = recent[key]
            if (last != null && last.elapsedNow().inWholeSeconds < 120) true else {
                if (recent.size >= 512) recent.remove(recent.keys.first())
                recent[key] = TimeSource.Monotonic.markNow()
                false
            }
        }) return@withLock cached
        try {
            val names = mutableListOf<SteamTitle>()
            val name = supplied ?: localized?.name ?: storeName(id, language)
            if (name != null && (supplied != null || localized == null)) {
                names += SteamTitle(id, if (chinese && name.hasHan()) "zh-Hans" else "en", name)
            }
            // Keep the English store label for existing imports, search and switching languages.
            if (chinese && name?.hasHan() == true && english == null) {
                storeName(id, "en")?.let { names += SteamTitle(id, "en", it) }
            }
            // Some Steam apps return the English store label even for schinese.
            // Only a unique Wikidata statement for this exact AppID can fill that gap.
            if (chinese && allowWiki && name?.hasHan() != true && localized == null) {
                val wiki = optionalTitle {
                    requests.withPermit { withTimeoutOrNull(8_000) { api.wikiGames(page, "zh").singleOrNull() } }
                }
                if (wiki != null && wiki.provider == ProviderId.WIKIDATA &&
                    metadataLanguageRank(wiki.language, "zh") <= 2 && wiki.title.hasHan()) {
                    names += SteamTitle(id, "zh-Hans", wiki.title, wiki.externalId)
                }
            }
            if (names.isNotEmpty()) optionalTitle { store.cacheSteamTitles(names) }
            (names + cached).distinctBy { it.language }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { cooldown.withLock { recent.remove(key) } }
            throw e
        }
    }
}

@Composable
internal fun rememberSteamTitles(): Map<String, List<SteamTitle>> {
    val sources = LocalSources.current
    val titles by remember(sources) { sources.store.steamTitles().catch { emit(emptyMap()) } }.collectAsState(emptyMap())
    return titles
}

@Composable
internal fun RequestSteamTitles(ref: MediaRef) {
    if (ref.kind != MediaKind.GAME || LocalSearchPreview.current) return
    val sources = LocalSources.current
    val prefs = LocalAppearance.current?.data ?: return
    val enabled = prefs[MediaKind.GAME]
    if (enabled.isEmpty()) return
    val language = preferredMetadataLanguage()
    LaunchedEffect(sources, ref, enabled, language) {
        delay(300)
        sources.store.steamAppId(ref).catch { emit(null) }.collectLatest { id ->
            if (id != null) optionalTitle { sources.steamNames.load(id, language, ProviderId.WIKIDATA in enabled) }
        }
    }
}

internal suspend fun SteamTitleLookup.localizeSteamDraft(
    result: SourceResults, language: String, allowWiki: Boolean,
): SourceResults {
    val item = result.matches.singleOrNull() ?: return result
    val game = item.candidate
    if (game.provider != ProviderId.STEAM) return result
    val names = optionalTitle { load(game.externalId, language, allowWiki, game.title) } ?: return result
    val best = names.minByOrNull { metadataLanguageRank(it.language, language) } ?: return result
    val originals = (item.facts.originalTitles + game.title + names.map { it.name })
        .filterNot { it == best.name }.distinct()
    val facts = item.facts.copy(originalTitles = originals)
    return result.copy(matches = listOf(item.copy(candidate = game.copy(title = best.name), facts = facts)))
}
