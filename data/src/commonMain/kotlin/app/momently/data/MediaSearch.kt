package app.momently.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

internal fun MomentlyDatabase.availableTags() =
    searchQueries.availableTags().asFlow().mapToList(Dispatchers.IO)

/** One derived index per open library. Post-commit SQLDelight signals also cover a second local handle. */
internal class MediaSearch(private val db: MomentlyDatabase) : AutoCloseable {
    private val documents = db.searchQueries.searchDocuments()
    private val links = db.searchQueries.searchLinks()
    private val gameTitles = db.steamTitlesQueries.gameTitles()
    private val playTime = db.searchQueries.searchPlayTime()
    private val albumCovers = db.searchQueries.searchAlbumCovers()
    private val coverGeneration = MutableStateFlow(0L)
    private val coverListener = Query.Listener { coverGeneration.update { it + 1L } }
    private var coverCache: Pair<Long, Map<String, MediaRef>>? = null
    private val relations = db.gameRelationsQueries.visibleGameRelations { from, to, type ->
        GameRelation(from, to, GameRelationType.valueOf(type))
    }
    private val generation = MutableStateFlow(0L)
    private val listener = Query.Listener { invalidate() }
    private val lock = Mutex()
    private data class Cache(val generation: Long, val index: PostingIndex, val deadline: Long)
    private val cached = MutableStateFlow<Cache?>(null)

    init {
        documents.addListener(listener)
        links.addListener(listener)
        gameTitles.addListener(listener)
        playTime.addListener(listener)
        albumCovers.addListener(coverListener)
        relations.addListener(listener)
    }

    override fun close() {
        documents.removeListener(listener)
        links.removeListener(listener)
        gameTitles.removeListener(listener)
        playTime.removeListener(listener)
        albumCovers.removeListener(coverListener)
        relations.removeListener(listener)
        cached.value = null
    }

    fun invalidate() {
        coverGeneration.update { it + 1L }
        generation.update { it + 1L }
        cached.value = null
    }

    // Reuse one ordered, ID-only projection across keystrokes. A changed cover must
    // refresh visible album hits without rebuilding the full-text posting index.
    private fun withAlbumCovers(page: SearchPage): Flow<SearchPage> {
        if (page.hits.none { it.kind == MediaKind.MUSIC && it.id.startsWith("album:") }) return flowOf(page)
        return coverGeneration.map { version ->
            val owners = lock.withLock {
                coverCache?.takeIf { it.first == version }?.second ?: buildMap<String, MediaRef> {
                    for (row in albumCovers.executeAsList()) {
                        val key = "album:" + row.album_id
                        if (key !in this) put(key, MediaRef(MediaKind.MUSIC, row.song_id))
                    }
                }.also { coverCache = version to it }
            }
            page.copy(hits = page.hits.map { hit ->
                val owner = if (hit.kind == MediaKind.MUSIC) owners[hit.id] else null
                if (owner != null) hit.copy(artworkRef = owner) else hit
            })
        }.distinctUntilChanged()
    }

    private fun gameSummaries(): Map<String, GameSearchSummary> {
        val games = playTime.executeAsList()
        if (games.isEmpty()) return emptyMap()
        val work = gameWorkIds(games.mapTo(mutableSetOf()) { it.id }, relations.executeAsList())
        val summaries = mutableMapOf<String, GameSearchSummary>()
        for (group in games.groupBy { work.getValue(it.id) }.values) {
            val labels = group.flatMap { game ->
                val stores = game.stores.split(',').mapNotNull {
                    when (it) { "STEAM" -> "Steam"; "EPIC" -> "Epic Games"; else -> null }
                }
                stores + game.platform.trim()
            }.filter(String::isNotBlank).distinctBy { it.lowercase() }.sorted()
            val known = group.mapNotNull { game ->
                game.lifetime ?: (game.prior_minutes + (game.played ?: 0L)).takeIf { it > 0L }
            }
            if (group.size == 1 && known.isEmpty() && group.single().stores.isEmpty()) continue
            val summary = GameSearchSummary(labels, known.takeIf { it.isNotEmpty() }?.sum())
            for (game in group) summaries[game.id] = summary
        }
        return summaries
    }

    private suspend fun load(version: Long): Cache = lock.withLock {
        val now = artworkNow()
        cached.value?.takeIf { it.generation == version && now < it.deadline }?.let { return it }
        var deadline = Long.MAX_VALUE
        val context = currentCoroutineContext()
        val rows = db.transactionWithResult {
            val extras = mutableMapOf<Pair<String, String>, StringBuilder>()
            for (link in links.executeAsList()) {
                context.ensureActive()
                val expiry = link.screen_expires
                if (expiry != null) {
                    if (expiry <= now) continue
                    deadline = minOf(deadline, expiry)
                }
                val fields = extras.getOrPut(link.media_kind to link.media_id) { StringBuilder() }
                fields.appendLine(link.external_id).appendLine(link.title).appendLine(link.description)
                link.screen_info?.let { json ->
                    val info = runCatching { ScreenInfo.decode(json) }.getOrNull() ?: return@let
                    fields.appendLine(info.original).appendLine(info.date).appendLine(info.genres)
                        .appendLine(info.creators).appendLine(info.cast).appendLine(info.countries).appendLine(info.language)
                }
            }
            for (alias in gameTitles.executeAsList()) {
                context.ensureActive()
                if (alias.expires_at <= now) continue
                deadline = minOf(deadline, alias.expires_at)
                extras.getOrPut(MediaKind.GAME.name to alias.game_id) { StringBuilder() }.appendLine(alias.name)
            }
            val summaries = gameSummaries()
            db.searchQueries.searchDocuments { kind, id, title, detail, extra, rating, favorite, date, episodes,
                                               year, notes, status, resume, total, days, tags ->
                context.ensureActive()
                val subtitle = listOfNotNull(detail, extra).filter { it.isNotBlank() }.joinToString(" · ")
                val hit = MediaHit(MediaKind.valueOf(kind), id, title, subtitle, rating?.toInt(), favorite == 1L,
                    date?.let { LocalDate.parse(it) }, episodes?.takeIf { it > 0 },
                    year?.toInt()?.takeIf { kind == MediaKind.GAME.name },
                    if (kind == MediaKind.GAME.name) summaries[id] else null)
                val text = buildString {
                    appendLine(title).appendLine(detail).appendLine(extra.orEmpty()).appendLine(notes)
                    hit.play?.platforms?.forEach { appendLine(it) }
                    if (tags.isNotEmpty()) appendLine(tags)
                    if (extras.isNotEmpty()) extras[kind to id]?.let { append(it) }
                }.searchFold()
                SearchDocument(hit, text, tags.takeIf(String::isNotEmpty)?.split('\n')?.toSet().orEmpty(), days, year?.toInt(),
                    status, resume == 1L, total?.toLong())
            }.executeAsList()
        }
        val result = Cache(version, PostingIndex.build(rows), deadline)
        if (version == generation.value) cached.value = result
        result
    }

    internal suspend fun metrics(): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val index = load(generation.value).index
        index.arrayBytes to index.textUnits
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun pages(term: String, filter: SearchFilter, limit: Int, after: MediaHit? = null): Flow<SearchPage> {
        require(limit > 0)
        val word = term.trim().searchFold()
        if (word.isEmpty() && !filter.active || '\n' in word) return flowOf(SearchPage(emptyList(), false))
        return generation.transformLatest { version ->
            val snapshot = load(version)
            val page = snapshot.index.page(word, filter, limit, after)
            if (generation.value != version) return@transformLatest
            if (snapshot.deadline <= artworkNow()) {
                generation.compareAndSet(version, version + 1L)
                return@transformLatest
            }
            emit(page)
            if (snapshot.deadline != Long.MAX_VALUE) {
                delay((snapshot.deadline - artworkNow()).coerceAtLeast(0))
                generation.compareAndSet(version, version + 1L)
            }
        }.flatMapLatest(::withAlbumCovers).buffer(0).flowOn(Dispatchers.IO)
    }
}
