package app.squirrel.android.music

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.squirrel.shared.api.SquirrelApi
import app.squirrel.shared.auth.InMemoryTokenStore
import app.squirrel.shared.auth.Session
import app.squirrel.shared.auth.Tokens
import app.squirrel.shared.db.createAndroidDriver
import app.squirrel.shared.db.createDatabase
import app.squirrel.shared.music.DownloadState
import app.squirrel.shared.music.MusicRepository
import app.squirrel.shared.music.MusicStore
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.PinKey
import app.squirrel.shared.music.PinKind
import app.squirrel.shared.music.Wanted
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val BASE = "https://home.example"

private fun track(id: String, title: String = "Song $id", album: String = "Discovery") =
    """{"id":"$id","title":"$title","artist_id":"ar1","artist":"Daft Punk","album_id":"al1","album":"$album",""" +
        """"album_artist":"Daft Punk","duration_ms":200000,"codec":"mp3","size":1000,"content_version":"v-$id",""" +
        """"has_cover":true,"added_at":"2026-11-30T10:00:00Z","favourite":false,"mine":true,"track_no":1}"""

private fun album(id: String, title: String) =
    """{"id":"$id","title":"$title","artist_id":"ar1","artist":"Daft Punk","track_count":2,"duration_ms":1,""" +
        """"added_at":"2026-11-30T10:00:00Z","mine":true,"cover_id":"t1"}"""

/** The Android Auto browse tree, search and voice requests, over a fake server and the real database. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MusicLibraryTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val store = MusicStore(createDatabase(createAndroidDriver(context)))
    private var offline = false
    private val searched = mutableListOf<String>()

    private val api = runBlocking {
        val session = Session(InMemoryTokenStore()).apply { signedIn(Tokens("sqa", "sqr")) }
        SquirrelApi(BASE, MockEngine { request ->
            if (offline) throw java.io.IOException("offline")
            val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            val body = when (request.url.encodedPath) {
                "/api/music" -> """{"upload_folder_id":"up","counts":{"tracks":2,"albums":1,"artists":1,"pending":0},""" +
                    """"recently_added":[${album("al1", "Discovery")}],"recently_played":[],"favourite_albums":[],"favourite_tracks":[],""" +
                    """"playlists":[],"shared":[]}"""
                "/api/music/albums/al1" -> """{"album":${album("al1", "Discovery")},"favourite":false,"tracks":[${track("t1")},${track("t2", "One More Time")}]}"""
                "/api/music/search" -> {
                    searched += request.url.parameters["q"].orEmpty()
                    """{"artists":[],"albums":[${album("al1", "Discovery")}],"tracks":[${track("t2", "One More Time")}]}"""
                }
                else -> return@MockEngine respond("""{"error":{"code":"not_found","message":"x"}}""", HttpStatusCode.NotFound, json)
            }
            respond(body, HttpStatusCode.OK, json)
        }, session)
    }

    private val library = MusicLibrary(repo = { MusicRepository(api) }, store = store, streamUrl = { api.contentUrl(it) })

    private fun ids(items: List<MediaItem>) = items.map { it.mediaId }

    @Test
    fun theRootHasHomePlaylistsLibraryAndDownloads() = runBlocking {
        val root = library.children(BrowseIds.ROOT)
        assertEquals(listOf("home", "playlists", "library", "downloaded"), ids(root))
        assertTrue(root.all { it.mediaMetadata.isBrowsable == true })
        assertEquals(
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            root.single { it.mediaId == "downloaded" }.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE),
        )
        assertEquals(listOf("home/played", "home/added", "home/favourites"), ids(library.children(BrowseIds.HOME)))
        assertEquals(listOf("library/artists", "library/albums"), ids(library.children(BrowseIds.LIBRARY)))
    }

    @Test
    fun albumsOpenOnTheirTracksWithCoversTheCarCanRead() = runBlocking {
        val added = library.children(BrowseIds.ADDED)
        assertEquals(listOf("album/al1"), ids(added))
        assertEquals(MediaMetadata.MEDIA_TYPE_ALBUM, added.single().mediaMetadata.mediaType)
        assertEquals("content://app.squirrel.android.artwork/t1", added.single().mediaMetadata.artworkUri.toString())

        val tracks = library.children("album/al1")
        assertEquals(listOf("track/album:al1/0/t1", "track/album:al1/1/t2"), ids(tracks))
        assertTrue(tracks.all { it.mediaMetadata.isPlayable == true })
    }

    @Test
    fun aTrackTappedPlaysItsAlbumFromIt() = runBlocking {
        val (items, start) = assertNotNull(library.expand("track/album:al1/1/t2"))
        assertEquals(listOf("t1", "t2"), ids(items))
        assertEquals(1, start)
        assertEquals("$BASE/api/files/t2/content", items[1].localConfiguration?.uri.toString())
        assertEquals("v-t2", items[1].localConfiguration?.customCacheKey)
        assertNull(library.expand("not-a-track"))
    }

    @Test
    fun theAppsOwnItemsArePlayedFromTheirExtras() = runBlocking {
        val sent = MusicItems.playable(MusicTrack("t9", "v9", "Title", "Artist", "ar", "Album", "al", "Artist", 1000))
        val resolved = library.resolve(listOf(sent)).single()
        assertEquals("t9", resolved.mediaId)
        assertEquals("v9", resolved.localConfiguration?.customCacheKey)
        assertEquals("Title", resolved.mediaMetadata.title)
    }

    @Test
    fun searchFindsAlbumsAndTracks() = runBlocking {
        val found = library.search("one more")
        assertEquals(listOf("album/al1", "track/search/0/t2"), ids(found))
    }

    @Test
    fun voicePlaysWhatTheSearchFoundAndTheDownloadsOffline() = runBlocking {
        val voice = MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("Discovery").build()).build()
        assertEquals(listOf("t1", "t2"), ids(library.resolve(listOf(voice))))
        assertEquals(listOf("Discovery"), searched)

        keep("t5", "Around the world")
        offline = true
        val offlineVoice = MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("around").build()).build()
        assertEquals(listOf("t5"), ids(library.resolve(listOf(offlineVoice))))
    }

    @Test
    fun offlineTheServerPagesShowTheDownloads() = runBlocking {
        keep("t5", "Around the world")
        offline = true
        assertEquals(listOf("pin/album/al5"), ids(library.children(BrowseIds.ADDED)))
        assertEquals(listOf("track/pin:album:al5/0/t5"), ids(library.children("pin/album/al5")))
        assertEquals(listOf("track/downloads/0/t5"), ids(library.search("world")))
    }

    /** A downloaded album al5 holding [id]. */
    private fun keep(id: String, title: String) {
        val key = PinKey(PinKind.Album, "al5")
        store.putPin(key, true, "Homework", "Daft Punk", listOf(id), 1)
        store.setPinTracks(key, "Homework", "Daft Punk", listOf(id), listOf(id))
        store.addDownload(Wanted(MusicTrack(id, "v-$id", title, "Daft Punk", "ar1", "Homework", "al5", "Daft Punk", 1000), true))
        store.setDownloadState(id, DownloadState.Done, 1000)
    }
}
