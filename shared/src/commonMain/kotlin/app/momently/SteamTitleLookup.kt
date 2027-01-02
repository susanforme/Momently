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
        id: String, language: String, supplied: String? = null, online: Boolean = true,
        onPreferred: (List<SteamTitle>) -> Unit = {},
    ): List<SteamTitle> = locks[id.hashCode().mod(locks.size)].withLock {
        if (GamePage.Steam.resolve(id)?.externalId != id) return@withLock emptyList()
        val chinese = language.startsWith("zh", true)
        val locale = if (chinese) "zh-Hans" else "en"
        val saved = store.savedSteamTitles(id)
        if (!online) return@withLock saved
        val localized = saved.firstOrNull { it.language == locale }
        val english = saved.firstOrNull { it.language == "en" }
        if (supplied == null && localized != null && english != null) return@withLock saved
        val key = "$id:$locale"
        if (supplied == null && cooldown.withLock {
            val last = recent[key]
            if (last != null && last.elapsedNow().inWholeSeconds < 120) true else {
                if (recent.size >= 512) recent.remove(recent.keys.first())
                recent[key] = TimeSource.Monotonic.markNow()
                false
            }
        }) return@withLock saved
        try {
            var names = saved
            suspend fun persist(tag: String, value: String) {
                val title = SteamTitle(id, tag, value)
                store.saveSteamTitles(listOf(title))
                names = listOf(title) + names.filterNot { it.language == tag }
            }
            // The Steam storefront determines the label for each locale, even for a Latin-only title.
            val name = supplied ?: localized?.name ?: storeName(id, language)
            if (name != null && name != localized?.name) persist(locale, name)
            if (chinese && english == null) {
                // A secondary alias must never delay the preferred title or its persistence.
                onPreferred(names)
                storeName(id, "en")?.let { persist("en", it) }
            }
            names
        } catch (e: CancellationException) {
            withContext(NonCancellable) { cooldown.withLock { recent.remove(key) } }
            throw e
        }
    }
}

@Composable
internal fun rememberSteamTitles(): Map<String, List<SteamTitle>>? {
    val sources = LocalSources.current
    val titles by remember(sources) { sources.store.steamTitles().catch { emit(emptyMap()) } }.collectAsState(initial = null)
    return titles
}

@Composable
internal fun rememberSteamLookup(ref: MediaRef, language: String): List<SteamTitle>? {
    if (LocalSearchPreview.current) return emptyList()
    val sources = LocalSources.current
    val enabled = LocalAppearance.current?.data?.get(MediaKind.GAME).orEmpty()
    if (ProviderId.STEAM !in enabled) return emptyList()
    var result by remember(sources, ref, language) { mutableStateOf<List<SteamTitle>?>(null) }
    LaunchedEffect(sources, ref, language) {
        sources.store.steamAppId(ref).catch { emit(null) }.collectLatest { id ->
            result = null
            result = if (id == null) emptyList() else optionalTitle {
                sources.steamNames.load(id, language) { result = it }
            }.orEmpty()
        }
    }
    return result
}

internal suspend fun SteamTitleLookup.localizeSteamDraft(
    result: SourceResults, language: String,
): SourceResults {
    val item = result.matches.singleOrNull() ?: return result
    val game = item.candidate
    if (game.provider != ProviderId.STEAM) return result
    val names = optionalTitle { load(game.externalId, language, supplied = game.title) } ?: return result
    val best = names.minByOrNull { metadataLanguageRank(it.language, language) } ?: return result
    val originals = (item.facts.originalTitles + game.title + names.map { it.name })
        .filterNot { it == best.name }.distinct()
    val facts = item.facts.copy(originalTitles = originals)
    return result.copy(matches = listOf(item.copy(candidate = game.copy(title = best.name), facts = facts)))
}
