package app.squirrel.shared.music

import app.squirrel.shared.api.ApiError
import app.squirrel.shared.db.createDatabase
import app.squirrel.shared.db.forgetDevice
import app.squirrel.shared.testing.FakeServer
import app.squirrel.shared.testing.albumDetailJson
import app.squirrel.shared.testing.error
import app.squirrel.shared.testing.json
import app.squirrel.shared.testing.musicTrack
import app.squirrel.shared.testing.playlistJson
import app.squirrel.shared.testing.runApiTest
import app.squirrel.shared.testing.testDriver
import app.squirrel.shared.testing.trackJson
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MusicRepositoryTest {
    private val server = FakeServer()
    private val db = createDatabase(testDriver())
    private val store = MusicStore(db)

    private fun paths() = server.requests.map { "${it.method.value} ${it.url.encodedPath}" }

    @Test
    fun anAlbumComesWithItsTracksInOrder() = runApiTest {
        server.onRequest = { request, _ ->
            if (request.url.encodedPath == "/api/music/albums/al1") json(albumDetailJson("al1", listOf(trackJson("t1"), trackJson("t2")))) else null
        }
        val album = MusicRepository(server.api()).album("al1")
        assertEquals(listOf("t1", "t2"), album.tracks.map { it.id })
        assertEquals("v-t1", album.tracks.first().toMusicTrack().contentVersion)
    }

    @Test
    fun aPlaylistIsReadPageByPage() = runApiTest {
        server.onRequest = { request, _ ->
            if (request.url.encodedPath == "/api/music/playlists/pl1/items") {
                val cursor = request.url.parameters["cursor"]
                if (cursor == null) json("""{"items":[{"item_id":"i1","track":${trackJson("t1")}}],"next_cursor":"c2"}""")
                else json("""{"items":[{"item_id":"i2","track":${trackJson("t2")}}],"next_cursor":null}""")
            } else null
        }
        val items = MusicRepository(server.api()).playlistItems("pl1")
        assertEquals(listOf("t1", "t2"), items.map { it.track.id })
        assertEquals("c2", server.requests.last().url.parameters["cursor"])
    }

    @Test
    fun likesAndPlaylistEditsUseTheirRoutes() = runApiTest {
        server.onRequest = { request, _ ->
            when {
                request.url.encodedPath.startsWith("/api/music/favourites/") -> respond("", HttpStatusCode.NoContent)
                request.url.encodedPath == "/api/music/playlists" && request.method == HttpMethod.Post -> json(playlistJson("pl9", "Road"), HttpStatusCode.Created)
                request.url.encodedPath == "/api/music/playlists/pl9/items" -> json("""{"changed":2}""")
                else -> null
            }
        }
        val repo = MusicRepository(server.api())
        repo.likeTrack("t1", true)
        repo.likeAlbum("al1", false)
        assertEquals("Road", repo.createPlaylist("Road").name)
        assertEquals(2, repo.addToPlaylist("pl9", listOf("t1", "t2")))
        assertEquals(
            listOf("PUT /api/music/favourites/tracks/t1", "DELETE /api/music/favourites/albums/al1", "POST /api/music/playlists", "POST /api/music/playlists/pl9/items"),
            paths(),
        )
        assertTrue(server.bodies.last().contains("\"track_ids\":[\"t1\",\"t2\"]"))
    }

    @Test
    fun pendingPlaysAreSentInBatchesOfFiveHundredThenForgotten() = runApiTest {
        repeat(PLAYS_BATCH + 3) { store.addPlay("t$it", 1_700_000_000_000 + it) }
        server.onRequest = { request, _ -> if (request.url.encodedPath == "/api/music/plays") json("""{"changed":1}""") else null }
        val sent = MusicRepository(server.api()).flushPlays(store)
        assertEquals(PLAYS_BATCH + 3, sent)
        assertEquals(0, store.pendingPlays())
        assertEquals(2, server.requests.size)
        assertTrue(server.bodies.first().contains("\"track_id\":\"t0\""))
        assertTrue(server.bodies.first().contains("\"played_at\":\"2023-11-14T22:13:20Z\""))
    }

    @Test
    fun offlinePlaysStayForLater() = runApiTest {
        store.addPlay("t1", 1)
        server.onRequest = { _, _ -> throw kotlinx.io.IOException("no network") }
        assertFailsWith<Exception> { MusicRepository(server.api()).flushPlays(store) }
        assertEquals(1, store.pendingPlays())
    }

    @Test
    fun aBatchTheServerRefusesIsDropped() = runApiTest {
        store.addPlay("t1", 1)
        server.onRequest = { _, _ -> error(HttpStatusCode.UnprocessableEntity, "validation") }
        assertEquals(0, MusicRepository(server.api()).flushPlays(store))
        assertEquals(0, store.pendingPlays())
    }

    @Test
    fun aServerErrorIsNotOffline() = runApiTest {
        server.onRequest = { _, _ -> error(HttpStatusCode.NotFound, "not_found") }
        val e = assertFailsWith<ApiError> { MusicRepository(server.api()).album("gone") }
        assertTrue(!e.isOffline())
        assertTrue(RuntimeException().isOffline())
    }

    @Test
    fun signingOutForgetsPinsDownloadsAndPlays() {
        val key = PinKey(PinKind.Album, "al1")
        store.putPin(key, true, "Album", null, emptyList(), 1)
        store.setPinTracks(key, "Album", null, emptyList(), listOf("a"))
        store.addDownload(Wanted(musicTrack("a"), true))
        store.addPlay("a", 1)
        db.forgetDevice()
        assertTrue(store.pins().isEmpty())
        assertTrue(store.held().isEmpty())
        assertEquals(0, store.pendingPlays())
        assertTrue(store.trackIds(key).isEmpty())
    }
}
