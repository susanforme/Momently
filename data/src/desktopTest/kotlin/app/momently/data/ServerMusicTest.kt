package app.momently.data

import app.momently.data.servers.*
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class ServerMusicTest {
    private val recording = "9a823022-0942-4f17-9475-ae5f812a77ae"
    private val track = RemoteItem("a", MediaKind.MUSIC, "Song", 2000, track = RemoteTrack(
        "Singer", listOf("Guest"), "Album", "Singer", 2, 5, "Rock", "artist", "album", recording,
    ))
    private val emby = ServerProfile("e", ServerKind.EMBY, "Emby", "https://example.org/emby", "s", "u", "Ada")
    private val jelly = emby.copy(id = "j", kind = ServerKind.JELLYFIN, baseUrl = "https://example.net")

    private fun withLibrary(block: suspend MediaLibrary.() -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("server-music")
        val library = openMediaLibrary(folder.resolve("music.db"))
        try {
            library.servers.save(emby)
            library.servers.save(jelly)
            library.block()
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test fun authenticatedMusicLibrariesUseAudioPagesForBothApisAndRereadBeforeSaving() = withLibrary {
        for (family in ServerKind.entries) {
            var title = "Song"
            val http = HttpClient(MockEngine) {
                engine { addHandler { request ->
                    val params = request.url.parameters.entries().associate { it.key.lowercase() to it.value.single() }
                    val emby = family == ServerKind.EMBY
                    val response = when {
                        request.url.encodedPath.endsWith("/AuthenticateByName") ->
                            """{"User":{"Id":"fresh","Name":"Ada","ServerId":"home"},"ServerId":"home","AccessToken":"sample"}"""
                        request.url.encodedPath.endsWith(if (emby) "/Users/fresh/Views" else "/UserViews") ->
                            """{"Items":[{"Id":"music","CollectionType":"music","Name":"Music"}]}"""
                        else -> {
                            assertEquals(if (emby) "/emby/Users/fresh/Items" else "/Items", request.url.encodedPath)
                            assertEquals("Audio", params["includeitemtypes"])
                            assertEquals("false", params["enableuserdata"])
                            assertEquals("music", params["parentid"])
                            if (!emby) assertEquals("fresh", params["userid"])
                            """{"Items":[{"Type":"Audio","Id":"a","Name":"$title","Artists":["Singer","Guest"],
                               "ArtistItems":[{"Name":"Singer","Id":"artist"}],"AlbumId":"album","Album":"Album",
                               "Genres":["Rock"],"AlbumArtist":"Singer","ProductionYear":2000,
                               "ProviderIds":{"MusicBrainzTrack":"$recording"},"ParentIndexNumber":2,"IndexNumber":5,
                               "UserData":{"IsFavorite":true,"PlayCount":44,"LastPlayedDate":"2024-01-01"}}]}"""
                        }
                    }
                    respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                } }
            }
            http.use {
                val manager = ManagedServers(servers, { if (family == ServerKind.EMBY) EmbyApi(http) else JellyfinApi(http) })
                val profile = manager.login(family, "Home", "https://music.example", "Ada", "test")
                val view = manager.views(profile).single()
                assertTrue(view.music)
                val row = manager.preview(profile, view, 0).rows.single()
                assertEquals(track, row.item)
                title = "Reused"
                val approval = ImportChoice(track, null, row)
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                    manager.importItems(profile, view, listOf(approval))
                }.reason)
                title = "Song"
                val fresh = manager.preview(profile, view, 0).rows.single()
                val target = fresh.candidates.singleOrNull()?.id
                manager.importItems(profile, view, listOf(ImportChoice(track, target, fresh)))
                assertTrue(manager.bindings(profile).isEmpty())
            }
        }
        val song = music.songs.first().single()
        assertEquals(SongDraft("Song", "Singer", "Album", 5, genre = "Rock", disc = 2,
            collaborators = listOf("Guest")), song.details)
        assertTrue(song.listens.isEmpty())
    }

    @Test fun repeatImportsAreAccountScopedAndNeverOverwritePersonalRecords() = withLibrary {
        servers.apply(emby.id, "music", listOf(ImportChoice(track, null)))
        val song = music.songs.first().single()
        music.editSong(song.id, song.details.copy(title = "Personal name", favorite = true, rating = 18, note = "Note"))
        val saved = music.songs.first().single()
        val linked = servers.preview(emby.id, listOf(track)).single()
        assertEquals(MatchKind.LINKED, linked.match)
        assertEquals(1, servers.apply(emby.id, "second", listOf(ImportChoice(track, song.id, linked))).refreshed)
        assertEquals(MatchKind.SUGGESTED, servers.preview(jelly.id, listOf(track)).single().match)
        val changed = track.copy(track = track.track!!.copy(albumId = "replacement"))
        assertEquals(MatchKind.CONFLICT, servers.preview(emby.id, listOf(changed)).single().match)
        assertEquals(MatchKind.CONFLICT, servers.preview(emby.id, listOf(track.copy(track = RemoteTrack("")))).single().match)
        assertEquals(song.id, servers.findLocal(MediaKind.MUSIC, "Singer").single().id)
        servers.remove(emby.id)
        assertEquals(saved, music.songs.first().single())
    }

    @Test fun compilationKeepsTheTrackPerformerAndUsesTheReleaseArtistForTheAlbum() = withLibrary {
        val album = track.copy(track = track.track!!.copy(albumArtist = "Various"))
        servers.apply(emby.id, "music", listOf(ImportChoice(album, null)))
        val song = music.songs.first().single()
        assertEquals("Singer", song.details.artist)
        assertEquals("Various", song.allReleases.single().artist)
        assertEquals(2, song.allReleases.single().disc)
        assertEquals(5, song.allReleases.single().track)
    }

    @Test fun historyAppliesOnlyCompletedEventsOnLinkedItemsForTheExactAccount() = withLibrary {
        val movie = RemoteItem("m", MediaKind.MOVIE, "Film")
        val seriesItem = RemoteItem("s", MediaKind.SERIES, "Show")
        servers.apply(emby.id, "mixed", listOf(movie, seriesItem, track).map { ImportChoice(it, null) })
        val show = servers.bindings(emby.id).single { it.ref.kind == MediaKind.SERIES }
        servers.addEpisodes(show, listOf(RemoteEpisode("ep", 1, 1, "Pilot", false, 0)))
        val file = """{"service":"EMBY","serverId":"s","userId":"u","events":[
            {"eventId":"one","itemId":"m","type":"Movie","completedAt":"2024-09-01T12:30:00Z"},
            {"eventId":"one","itemId":"m","type":"Movie","completedAt":"2024-09-01T12:30:00Z"},
            {"eventId":"two","itemId":"ep","type":"Episode","completedAt":"2024-09-02T14:00:00Z"},
            {"eventId":"three","itemId":"a","type":"Audio","completedAt":"2024-09-01T14:00:00Z"},
            {"eventId":"unknown","itemId":"missing","type":"Movie","completedAt":"2024-09-02T14:00:00Z"},
            {"eventId":"summary","itemId":"m","type":"Movie","PlayCount":50},
            {"eventId":"different","itemId":"a","type":"Audio","completedAt":"2024-09-01T14:00:00Z"},
            {"eventId":"different","itemId":"m","type":"Movie","completedAt":"2024-09-01T14:00:00Z"}
        ]}"""
        assertFailsWith<ServerFailure> { servers.previewEvents(jelly, file) }
        assertFailsWith<ServerFailure> { servers.previewEvents(emby, file.replace("userId", "wrongField")) }
        val review = servers.previewEvents(emby, file)
        assertEquals(5, review.skipped)
        assertEquals(listOf("one", "two", "three"), review.events.map { it.id })
        assertFailsWith<ServerFailure> { servers.importEvents(jelly, review, setOf("one")) }
        assertTrue(movies.entries.first().single().watches.isEmpty())
        assertEquals(2, servers.importEvents(emby, review, setOf("one", "two")))
        assertEquals(1, movies.entries.first().single().watches.size)
        assertEquals(1, series.entries.first().single().seasons.single().episodes.single().watches.size)
        assertTrue(music.songs.first().single().listens.isEmpty())
        assertFailsWith<ServerFailure> { servers.importEvents(emby, review, setOf("one")) }
        val pending = servers.previewEvents(emby, file)
        assertEquals("three", pending.events.single().id)
        assertEquals(1, servers.importEvents(emby, pending, setOf("three")))
        assertEquals(1, music.songs.first().single().listens.size)
        assertTrue(servers.previewEvents(emby, file).events.isEmpty())
    }

    @Test fun ambiguousSourcesRequireReviewAndConflictingNamesDoNotReuseExistingArtistOrEdition() = withLibrary {
        val duplicate = track.copy(id = "duplicate")
        assertTrue(servers.preview(emby.id, listOf(track, duplicate)).all { it.match == MatchKind.AMBIGUOUS })
        servers.apply(emby.id, "songs", listOf(ImportChoice(track, null)))
        val original = checkNotNull(track.track)
        val sameArtistName = track.copy(id = "new", title = "Song B", track = original.copy(artistId = "another"))
        val sameAlbumName = sameArtistName.copy(track = original.copy(albumId = "another-release"))
        for (candidate in listOf(sameArtistName, sameAlbumName)) {
            assertEquals(MatchKind.CONFLICT, servers.preview(emby.id, listOf(candidate)).single().match)
            assertFailsWith<ServerFailure> { servers.apply(emby.id, "songs", listOf(ImportChoice(candidate, null))) }
        }
        assertEquals(1, music.songs.first().size)
    }
}
