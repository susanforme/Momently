package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.Artwork as Cover
import app.momently.data.providers.isSteamCover
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.IOException

private const val THUMBNAIL_BYTES = 64L * 1024 * 1024
private const val RETAIN_UNTIL_CLEARED = Long.MAX_VALUE
internal val artworkWrites = Mutex()
private val Cover.local get() = art_source == ArtworkSource.FILE.name
private fun String.provider() = when (this) {
    "FILE", "URL", "SERVER", "EPIC" -> null
    "COVER_ART_ARCHIVE" -> ProviderId.MUSICBRAINZ
    else -> ProviderId.valueOf(this)
}

internal class SqlEnrichment(
    private val database: MomentlyDatabase,
    private val files: ArtworkFiles,
) : EnrichmentStore, ScreenshotOwner {
    override val screenshots = ScreenshotStore(database, files)
    val libraryMatches = LibraryMatchStore(database)
    val steamTitleStore = SteamTitleStore(database)
    val achievements = AchievementStore(database)
    val clientProgress = ClientProgressStore(database)
    val coverBatch: CoverBatch = CoverBatch(database, files) { offer, image ->
        storeArtwork(offer.ref, image, ArtworkRole.COVER, offer)
    }
    private val queries = database.enrichmentQueries

    init {
        purgeExpired()
        // The original download directory was OS-reclaimable. Move each indexed file once.
        for (entry in queries.legacyDownloads(RETAIN_UNTIL_CLEARED).executeAsList()) {
            if (files.retainDownload(entry.file_key, entry.byte_count)) {
                queries.retainDownload(RETAIN_UNTIL_CLEARED, entry.file_key)
            }
        }

        // Each legacy import commits independently. A failed file write leaves the source intact.
        for ((kind, id) in queries.pendingOriginals().executeAsList()) {
            var key: String? = null
            try {
                database.transaction {
                    val chunks = queries.originalChunks(kind, id).executeAsList()
                    if (chunks.isEmpty()) return@transaction
                    val buffer = okio.Buffer()
                    for (chunk in chunks) buffer.write(chunk)
                    val bytes = buffer.readByteArray()
                    val saved = files.save(true, bytes)
                    key = saved
                    queries.finishOriginal(saved, kind, id)
                    database.recordOriginal(saved, bytes)
                    queries.removeChunks(kind, id)
                }
            } catch (failure: Throwable) {
                key?.let { files.remove(true, it) }
                throw failure
            }
        }
    }

    private fun requireOwner(ref: MediaRef) {
        require(queries.mediaOwner(ref.kind.name, ref.id).executeAsOne() == 1L)
    }

    override fun customFields(ref: MediaRef) =
        database.customFieldsQueries.fieldsForMedia(ref.kind.name, ref.id, ::CustomField)
            .asFlow().mapToList(Dispatchers.IO)

    private suspend fun writeField(ref: MediaRef, change: () -> Long) = withContext(Dispatchers.IO) {
        database.transaction {
            check(database.managementQueries.ownerState(ref.kind.name, ref.id).executeAsOneOrNull() == false)
            // A stale edit, deletion or undo must never replace another edit.
            check(change() == 1L)
        }
    }

    override suspend fun saveCustomField(ref: MediaRef, field: CustomField, previous: CustomField?) = writeField(ref) {
        val fields = database.customFieldsQueries
        if (previous == null) {
            fields.insertCustomField(ref.kind.name, ref.id, field.name, field.value).value
        } else {
            fields.editCustomField(field.name, field.value, ref.kind.name, ref.id, previous.name, previous.value).value
        }
    }

    override suspend fun deleteCustomField(ref: MediaRef, expected: CustomField) = writeField(ref) {
        database.customFieldsQueries.deleteCustomField(ref.kind.name, ref.id, expected.name, expected.value).value
    }

    private fun snapshots(ref: MediaRef) = queries.metadataLinks(ref.kind.name, ref.id) {
        provider, id, title, description, language, source, image, screen ->
        MetadataCandidate(ProviderId.valueOf(provider), id, title, description, language, source, image, screen?.let { ScreenInfo.decode(it) })
    }

    private fun linked(ref: MediaRef, provider: ProviderId) =
        snapshots(ref).executeAsList().find { it.provider == provider }

    override suspend fun workMetadata() = withContext(Dispatchers.IO) {
        database.workMetadataQueries.workMetadata(artworkNow()) { kind, mediaId, provider, id, title, language, url, info ->
            val screen = info?.let { runCatching { ScreenInfo.decode(it) }.getOrNull() }
            MediaRef(MediaKind.valueOf(kind), mediaId) to
                MetadataCandidate(ProviderId.valueOf(provider), id, title, "", language, url, screen = screen)
        }.executeAsList().groupBy({ it.first }, { it.second })
    }

    override fun identities(ref: MediaRef) =
        database.workIdentityQueries.identities(ref.kind.name, ref.id) { provider, id -> ProviderId.valueOf(provider) to id }
            .asFlow().mapToList(Dispatchers.IO).map { it.toMap() }

    override suspend fun gameRoles() = withContext(Dispatchers.IO) {
        database.gameRelationsQueries.backupGameRelations().executeAsList()
            .filter { it.relation != "OTHER_PLATFORM" }
            .groupBy({ it.source_id }, { it.relation }).mapValues { it.value.toSet() }
    }

    private fun List<WorkIdentityRow>.byOwner() = groupBy { MediaRef(MediaKind.valueOf(it.kind), it.mediaId) }
        .mapValues { (_, rows) -> rows.associate { ProviderId.valueOf(it.provider) to it.externalId } }

    override suspend fun matchIdentities() = withContext(Dispatchers.IO) {
        database.workIdentityQueries.matchIdentities(::WorkIdentityRow).executeAsList().byOwner()
    }

    override suspend fun workIdentities() = withContext(Dispatchers.IO) {
        database.workIdentityQueries.workIdentities(::WorkIdentityRow).executeAsList().byOwner()
    }

    override fun owners(kind: MediaKind, provider: ProviderId, ids: List<String>) =
        queries.candidateOwners(kind.name, provider.name, ids) { id, external, trashed ->
            CandidateOwner(id, external, trashed != null)
        }.asFlow().mapToList(Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val screenRuntimes = database.activityRuntimesQueries.screenRuntimes().asFlow()
        .mapToList(Dispatchers.IO).transformLatest { rows ->
            val candidates = rows.mapNotNull { row ->
                val expires = row.screen_expires
                if (expires <= artworkNow()) return@mapNotNull null
                val json = row.screen_info
                val minutes = runCatching { ScreenInfo.decode(json).minutes }.getOrNull()
                    ?.takeIf { it > 0 } ?: return@mapNotNull null
                Triple(MediaRef(MediaKind.valueOf(row.media_kind), row.media_id), minutes, expires)
            }
            // Stop counting expired facts even if the app remains open without further writes.
            while (true) {
                val now = artworkNow()
                val runtimes = mutableMapOf<MediaRef, Int>()
                var next = Long.MAX_VALUE
                for ((ref, minutes, expires) in candidates) {
                    if (expires <= now || ref in runtimes) continue
                    runtimes[ref] = minutes
                    next = minOf(next, expires)
                }
                emit(runtimes.toMap())
                if (next == Long.MAX_VALUE) break
                delay(next - now)
            }
        }.flowOn(Dispatchers.Default)

    override fun links(ref: MediaRef) = snapshots(ref).asFlow().mapToList(Dispatchers.IO)

    private fun selected(ref: MediaRef, role: ArtworkRole = ArtworkRole.COVER) =
        queries.selectedArtwork(ref.kind.name, ref.id, role.name)

    private suspend fun change(ref: MediaRef, role: ArtworkRole = ArtworkRole.COVER, edit: (Cover?) -> Unit) = withContext(Dispatchers.IO) {
        artworkWrites.withLock {
            val retired = database.transactionWithResult {
                val before = selected(ref, role).executeAsOneOrNull()
                edit(before)
                before?.takeIf { selected(ref, role).executeAsOneOrNull()?.file_key != it.file_key }
            }
            retired?.file_key?.let { files.remove(retired.local, it) }
            Unit
        }
    }

    override suspend fun linkWikiGame(
        ref: MediaRef, expectedPage: MetadataCandidate, wiki: MetadataCandidate,
    ): Unit = withContext(Dispatchers.IO) {
        require(ref.kind == MediaKind.GAME && wiki.provider == ProviderId.WIKIDATA)
        require(expectedPage.provider == ProviderId.STEAM || expectedPage.provider == ProviderId.IGDB)
        require(GamePage.forProvider(expectedPage.provider)?.resolve(expectedPage.externalId) == expectedPage)
        database.transaction {
            check(database.managementQueries.ownerState(ref.kind.name, ref.id).executeAsOneOrNull() == false)
            check(linked(ref, expectedPage.provider) == expectedPage)
            check(linked(ref, ProviderId.WIKIDATA) == null)
            database.attachInitialSource(ref.kind, ref.id, wiki)
        }
    }

    override suspend fun linkGamePage(
        ref: MediaRef, expectedItem: String, previous: MetadataCandidate?, page: MetadataCandidate,
    ): Unit = change(ref) { cover ->
        require(ref.kind == MediaKind.GAME && GamePage.forProvider(page.provider) != null)
        check(database.managementQueries.ownerState(ref.kind.name, ref.id).executeAsOneOrNull() == false)
        check(linked(ref, ProviderId.WIKIDATA)?.externalId == expectedItem)
        check(linked(ref, page.provider) == previous)
        if (cover?.art_source?.provider() == page.provider && previous?.externalId != page.externalId) {
            queries.deleteArtwork(ref.kind.name, ref.id, ArtworkRole.COVER.name)
        }
        database.attachInitialSource(ref.kind, ref.id, page)
    }

    override suspend fun link(ref: MediaRef, candidate: MetadataCandidate) = change(ref) { cover ->
        require(candidate.externalId.isNotBlank() && candidate.title.isNotBlank())
        GamePage.forProvider(candidate.provider)?.let {
            require(ref.kind == MediaKind.GAME && it.resolve(candidate.externalId) == candidate)
            check(database.managementQueries.ownerState(ref.kind.name, ref.id).executeAsOneOrNull() == false)
        }
        requireOwner(ref)
        WorkIdentityRow(ref.kind.name, ref.id, candidate.provider.name, candidate.externalId).validate()
        database.checkIdentity(ref.kind, ref.id, candidate.provider, candidate.externalId)
        if (cover?.art_source?.provider() == candidate.provider) {
            val old = linked(ref, candidate.provider)
            if (old == null || old.externalId != candidate.externalId || old.imageUrl != candidate.imageUrl) {
                queries.deleteArtwork(ref.kind.name, ref.id, ArtworkRole.COVER.name)
            }
        }
        // Only Wikidata offers user-selectable translations for a single stable identity.
        if (candidate.provider != ProviderId.WIKIDATA || linked(ref, candidate.provider)?.externalId != candidate.externalId) {
            queries.deleteLink(ref.kind.name, ref.id, candidate.provider.name)
        }
        if (candidate.provider == ProviderId.TMDB) {
            check(database.managementQueries.ownerState(ref.kind.name, ref.id).executeAsOneOrNull() == false)
            database.saveScreen(ref.kind, ref.id, candidate)
            return@change
        }
        val language = snapshots(ref).executeAsList().firstOrNull {
            it.provider == candidate.provider && it.language.equals(candidate.language, ignoreCase = true)
        }?.language ?: candidate.language
        queries.saveLink(
            ref.kind.name, ref.id, candidate.provider.name, candidate.externalId, candidate.title,
            candidate.description, language, candidate.sourceUrl, candidate.imageUrl,
        )
    }

    override suspend fun unlink(ref: MediaRef, provider: ProviderId) = change(ref) { cover ->
        if (cover?.art_source?.provider() == provider) queries.deleteArtwork(ref.kind.name, ref.id, ArtworkRole.COVER.name)
        queries.deleteLink(ref.kind.name, ref.id, provider.name)
        database.workIdentityQueries.forgetIdentity(ref.kind.name, ref.id, provider.name)
    }

    override suspend fun clearTmdb() = withContext(Dispatchers.IO) {
        artworkWrites.withLock { purgeExpired(clearScreens = true) }
    }

    private fun purgeExpired(clearScreens: Boolean = false) {
        val keys = database.transactionWithResult {
            val screens = queries.expiredScreens(if (clearScreens) Long.MAX_VALUE else artworkNow()).executeAsList()
            // An expired metadata snapshot does not revoke a saved poster. Explicit
            // disconnection must also remove posters whose snapshots already expired.
            val removed = if (clearScreens) {
                database.workIdentityQueries.clearTmdbIdentities()
                queries.tmdbCoverKeys().executeAsList().filterNotNull().also { queries.deleteScreenCovers() }
            } else emptyList()
            for (row in screens) {
                queries.deleteLink(row.media_kind, row.media_id, ProviderId.TMDB.name)
            }
            val missing = queries.missingDownloads().executeAsList().filterNotNull()
            for (key in missing) {
                queries.evictThumbnail(key)
                queries.evictRemote(key)
            }
            missing + removed
        }
        for (key in keys) files.remove(false, key)
    }

    private fun observe(ref: MediaRef, role: ArtworkRole = ArtworkRole.COVER) = selected(ref, role).asFlow()
        .map { it.executeAsOneOrNull() }
        .distinctUntilChanged()

    private fun Cover.load(): Artwork {
        val linkedId = if (art_source == "COVER_ART_ARCHIVE")
            linked(MediaRef(MediaKind.valueOf(media_kind), media_id), ProviderId.MUSICBRAINZ)?.externalId else null
        return Artwork(ArtworkSource.valueOf(art_source), url, width.toInt(), height.toInt(),
            file_key?.let { if (local) database.readOriginal(files, it) else files.read(false, it) }, linkedId)
    }

    override fun artwork(ref: MediaRef, role: ArtworkRole) = observe(ref, role).map { it?.load() }.flowOn(Dispatchers.IO)

    override fun thumbnail(ref: MediaRef, refresh: Boolean, render: suspend (Artwork) -> ByteArray) =
        observe(ref).map { row ->
            val key = row?.file_key ?: return@map null
            artworkWrites.withLock {
                if (selected(ref).executeAsOneOrNull()?.file_key != key) return@map null
                val cached = if (refresh) null else files.read(row.local, key, preview = true)?.let {
                    try { inspectArtwork(it) } catch (_: IllegalArgumentException) { null }
                }
                if (cached != null && maxOf(cached.width, cached.height) <= 480) {
                    if (queries.touchThumbnail(key).value == 0L) {
                        indexThumbnail(key, checkNotNull(cached.bytes).size, row.local)
                    }
                    return@map cached
                }
            }
            val source = row.load()
            if (source.bytes == null) return@map null
            val bytes = render(source)
            val thumbnail = inspectArtwork(bytes)
            require(maxOf(thumbnail.width, thumbnail.height) <= 480)
            artworkWrites.withLock {
                if (selected(ref).executeAsOneOrNull()?.file_key != key) return@map null
                try {
                    files.saveThumbnail(key, bytes)
                    indexThumbnail(key, bytes.size, row.local)
                } catch (_: IOException) {
                    // Rendering may succeed even when there is no space to cache the result.
                }
            }
            thumbnail
        }.flowOn(Dispatchers.IO)

    private fun indexThumbnail(key: String, size: Int, local: Boolean) {
        try {
            queries.saveThumbnail(key, size.toLong())
        } catch (failure: Throwable) {
            files.discardThumbnail(key)
            throw failure
        }
        if (!local) return
        var total = 0L
        for (item in queries.evictableThumbnails().executeAsList()) {
            total += item.byte_count
            if (total > THUMBNAIL_BYTES) {
                queries.evictThumbnail(item.file_key)
                files.discardThumbnail(item.file_key)
            }
        }
    }

    override suspend fun setArtwork(ref: MediaRef, artwork: Artwork, role: ArtworkRole) =
        storeArtwork(ref, artwork, role, null)

    private suspend fun storeArtwork(
        ref: MediaRef, artwork: Artwork, role: ArtworkRole, expected: CoverOffer?,
    ) = withContext(Dispatchers.IO) {
        val bytes = requireNotNull(artwork.bytes)
        require(bytes.size in 1..MAX_ARTWORK_BYTES && artwork.width > 0 && artwork.height > 0)
        val local = artwork.source == ArtworkSource.FILE
        // Wikimedia previews carry their entity ID and may never become manual URL imports.
        if (artwork.source == ArtworkSource.URL) require(artwork.linkedId == null)
        val server = artwork.source == ArtworkSource.SERVER
        require(role == ArtworkRole.COVER || local || artwork.source == ArtworkSource.URL)
        val profile = if (server) requireNotNull(artwork.linkedId).substringBefore(':') else null
        val remote = if (server) requireNotNull(artwork.linkedId).substringAfter(':', missingDelimiterValue = "") else null
        if (local || server) require(artwork.url == null)
        else require(artwork.url?.startsWith("https://", ignoreCase = true) == true)
        artworkWrites.withLock {
            if (!local) require((artwork.expiresAtMillis ?: Long.MAX_VALUE) > artworkNow())
            val key = files.save(local, bytes)
            val retired = mutableListOf<Pair<Boolean, String>>()
            try {
                database.transaction {
                    if (expected != null) coverBatch.checkCurrent(expected)
                    requireOwner(ref)
                    artwork.source.name.provider()?.let { provider ->
                        val candidate = requireNotNull(linked(ref, provider))
                        when (provider) {
                            ProviderId.MUSICBRAINZ -> require(candidate.externalId == artwork.linkedId)
                            ProviderId.STEAM -> require(isSteamCover(candidate.externalId, requireNotNull(artwork.url)))
                            else -> require(candidate.imageUrl == artwork.url)
                        }
                    }
                    if (artwork.source == ArtworkSource.EPIC) {
                        require(ref.kind == MediaKind.GAME && isEpicArtwork(requireNotNull(artwork.url)))
                        require(database.gameHoldingsQueries.hasEpicArtwork(ref.id, artwork.url).executeAsOne())
                    }
                    val kind = ref.kind.name
                    if (server) {
                        require(queries.verifyServerCover(checkNotNull(profile), checkNotNull(remote), kind, ref.id)
                            .executeAsOne() == 1L)
                    }
                    val old = selected(ref, role).executeAsOneOrNull()
                    if (artwork.source == ArtworkSource.TMDB) {
                        // An automatic fetch must not replace a cover selected during the request.
                        check(old == null || old.art_source == ArtworkSource.TMDB.name)
                        check(database.managementQueries.ownerState(kind, ref.id).executeAsOneOrNull() == false)
                    }
                    old?.file_key?.let { retired += old.local to it }
                    queries.deleteArtwork(kind, ref.id, role.name)
                    if (role == ArtworkRole.COVER) database.batchCoversQueries.allowAutoCover(kind, ref.id)
                    queries.saveArtwork(kind, ref.id, role.name, artwork.source.name, artwork.url,
                        artwork.width.toLong(), artwork.height.toLong(), key, profile, remote)
                    if (local) {
                        database.recordOriginal(key, bytes)
                    } else {
                        queries.saveCacheEntry(key, bytes.size.toLong(), RETAIN_UNTIL_CLEARED)
                    }
                }
            } catch (failure: Throwable) {
                files.remove(local, key)
                throw failure
            }
            for ((original, removed) in retired) files.remove(original, removed)
        }
    }

    override suspend fun removeArtwork(ref: MediaRef, role: ArtworkRole) = change(ref, role) { old ->
        if (role == ArtworkRole.COVER && old != null && ref.kind != MediaKind.MUSIC) {
            database.batchCoversQueries.hideAutoCover(ref.kind.name, ref.id)
        }
        queries.deleteArtwork(ref.kind.name, ref.id, role.name)
    }

    override suspend fun artworkUsage(verifyOriginals: Boolean) = withContext(Dispatchers.IO) {
        val (usage, sizes, originals) = artworkWrites.withLock {
            purgeExpired()
            val sizes = files.originalSizes()
            val usage = files.usage(
                sizes.values.sum() + screenshots.originalBytes(),
                queries.cachedCoverKeys().executeAsList().toSet() + database.steamPostersQueries.allKeys().executeAsList(),
                queries.cachedThumbnailKeys().executeAsList().toSet() +
                    database.screenshotsQueries.cachedPreviews().executeAsList().map { it.file_key },
            )
            Triple(usage, sizes, queries.importedOriginals().executeAsList())
        }
        // Digest checks can cover many large files. Never block edits for the duration of a scan.
        val unavailable = originals.mapNotNull { row ->
            currentCoroutineContext().ensureActive()
            val key = row.file_key
            val size = key?.let(sizes::get)
            if (key != null && size != null && size in 1L..MAX_ARTWORK_BYTES &&
                (row.byte_count == null || row.byte_count == size) &&
                (!verifyOriginals || database.readOriginal(files, key) != null)) return@mapNotNull null
            val ref = MediaRef(MediaKind.valueOf(row.media_kind), row.media_id)
            val role = ArtworkRole.valueOf(row.role)
            val current = selected(ref, role).executeAsOneOrNull() ?: return@mapNotNull null
            if (!current.local || current.file_key != key) return@mapNotNull null
            UnavailableOriginal(ref, row.title, role, row.trashed_at != null)
        }
        val iconBytes = database.steamAchievementsQueries.iconBytes().executeAsOne()
        usage.copy(downloads = usage.downloads + iconBytes, unavailable = unavailable)
    }

    override suspend fun clearCache() = withContext(Dispatchers.IO) {
        artworkWrites.withLock {
            database.transaction {
                achievements.art.generation.value++
                database.steamArtQueries.pauseDownloads()
                database.steamAchievementsQueries.clearIcons()
                database.steamPostersQueries.clearVariants()
                queries.clearThumbnails()
                database.screenshotsQueries.clearPreviews()
                queries.clearCacheIndex()
                queries.clearRemoteKeys()
            }
            files.clearCache()
        }
    }
}
