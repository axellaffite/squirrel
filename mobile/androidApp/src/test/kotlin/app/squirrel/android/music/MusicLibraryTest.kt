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
import org.junit.After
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

private fun playlist(id: String, name: String) =
    """{"id":"$id","name":"$name","track_count":2,"duration_ms":1,"cover_ids":["t-$id"],""" +
        """"created_at":"2026-11-30T10:00:00Z","updated_at":"2026-11-30T10:00:00Z","mine":true}"""

private fun album(id: String, title: String) =
    """{"id":"$id","title":"$title","artist_id":"ar1","artist":"Daft Punk","track_count":2,"duration_ms":1,""" +
        """"added_at":"2026-11-30T10:00:00Z","mine":true,"cover_id":"t1"}"""

/** The Android Auto browse tree, search and voice requests, over a fake server and the real database. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MusicLibraryTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val driver = createAndroidDriver(context)
    private val store = MusicStore(createDatabase(driver))

    @After
    fun closeDatabase() = driver.close()
    private var offline = false
    private var favourites = true
    private val searched = mutableListOf<String>()

    private val api = runBlocking {
        val session = Session(InMemoryTokenStore()).apply { signedIn(Tokens("sqa", "sqr")) }
        SquirrelApi(BASE, MockEngine { request ->
            if (offline) throw java.io.IOException("offline")
            val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            val body = when (request.url.encodedPath) {
                "/api/music" -> """{"upload_folder_id":"up","counts":{"tracks":2,"albums":1,"artists":1,"pending":0},""" +
                    """"recently_added":[${album("al1", "Discovery")}],"recently_played":[],"favourite_albums":[],""" +
                    """"favourite_tracks":[${if (favourites) track("t2") else ""}],""" +
                    """"playlists":[],"shared":[]}"""
                "/api/music/playlists" -> "[${playlist("p1", "Rock")},${playlist("p2", "Rap")},${playlist("p3", "Piano chill")}]"
                "/api/music/playlists/p1/items" ->
                    """{"items":[{"item_id":"i1","track":${track("t1")}},{"item_id":"i2","track":${track("t2", "One More Time")}}]}"""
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
        // Nothing played yet: Home starts with what was added last.
        assertEquals(listOf("album/al1", "home/favourites"), ids(library.children(BrowseIds.HOME)))
        assertEquals(listOf("library/artists", "library/albums"), ids(library.children(BrowseIds.LIBRARY)))
    }

    @Test
    fun homeShowsTheLastPlaylistsPlayedOnThePhoneThenTheMusicAddedLast() = runBlocking {
        // Played in the car (a track of p2), then from the app (p1), then p2 again from its folder.
        library.notePlayed(listOf(MediaItem.Builder().setMediaId("track/playlist:p2/0/t1").build()), at = 1)
        store.notePlaylistPlayed("p1", 2)
        library.notePlayed(listOf(MediaItem.Builder().setMediaId("playlist/p3").build()), at = 3)
        library.notePlayed(listOf(MediaItem.Builder().setMediaId("track/pin:playlist:p2/0/t1").build()), at = 4)
        library.notePlayed(listOf(MediaItem.Builder().setMediaId("track/album:al1/0/t1").build()), at = 5)

        val home = library.children(BrowseIds.HOME)
        assertEquals(listOf("playlist/p2", "playlist/p3", "playlist/p1", "album/al1", "home/favourites"), ids(home))
        assertEquals(listOf("Rap", "Piano chill", "Rock"), home.take(3).map { it.mediaMetadata.title.toString() })
        assertEquals("content://app.squirrel.android.artwork/t-p2?look=square", home[0].mediaMetadata.artworkUri.toString())
        val groups = home.map { it.mediaMetadata.extras?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE) }
        assertEquals(listOf("Recently played", "Recently played", "Recently played", "Recently added", "Favourites"), groups)
        // Favourites show the cover of the first one; with none, no empty tile.
        assertEquals("content://app.squirrel.android.artwork/t2?look=square", home.last().mediaMetadata.artworkUri.toString())
        favourites = false
        assertEquals(listOf("playlist/p2", "playlist/p3", "playlist/p1", "album/al1"), ids(library.children(BrowseIds.HOME)))
        assertEquals(
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            library.children(BrowseIds.ROOT).single { it.mediaId == "home" }.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE),
        )
    }

    @Test
    fun homeKeepsFiveOfEachAndForgetsPlaylistsThatAreGone() = runBlocking {
        (1..7).forEach { store.notePlaylistPlayed("gone$it", it.toLong()) }
        (1..3).forEach { store.notePlaylistPlayed("p$it", 10L + it) }
        val played = library.children(BrowseIds.HOME).filter { it.mediaId.startsWith("playlist/") }
        assertEquals(listOf("playlist/p3", "playlist/p2", "playlist/p1"), ids(played))
        assertTrue(store.recentPlaylistIds(100).size <= MusicStore.RECENT_PLAYLISTS_KEPT)
    }

    @Test
    fun aPlaylistOpensOnPlayAndShuffleThenItsTracks() = runBlocking {
        val page = library.children("playlist/p1")
        assertEquals(listOf("playall/playlist:p1", "shuffle/playlist:p1", "track/playlist:p1/0/t1", "track/playlist:p1/1/t2"), ids(page))
        assertEquals(listOf("Play", "Shuffle"), page.take(2).map { it.mediaMetadata.title.toString() })
        assertEquals(listOf("2 tracks · 7 min", "From a random track"), page.take(2).map { it.mediaMetadata.subtitle.toString() })
        assertTrue(page.take(2).all { it.mediaMetadata.isPlayable == true && it.mediaMetadata.isBrowsable == false })
        assertEquals("content://app.squirrel.android.artwork/icon/play", page[0].mediaMetadata.artworkUri.toString())
        assertEquals("content://app.squirrel.android.artwork/icon/shuffle", page[1].mediaMetadata.artworkUri.toString())
        // An album page has no such rows.
        assertTrue(library.children("album/al1").none { it.mediaMetadata.title.toString() in setOf("Play", "Shuffle") })
    }

    @Test
    fun playStartsAtTheTopInOrderAndShuffleShufflesFromAnyTrack() = runBlocking {
        val play = assertNotNull(library.start("playall/playlist:p1"))
        assertEquals(listOf("t1", "t2"), ids(play.items))
        assertEquals(0, play.index)
        assertEquals(false, play.shuffle)

        val shuffle = assertNotNull(library.start("shuffle/playlist:p1"))
        assertEquals(listOf("t1", "t2"), ids(shuffle.items))
        assertTrue(shuffle.index in 0..1)
        assertEquals(true, shuffle.shuffle)

        // Either one counts as playing the playlist, for Home.
        library.notePlayed(listOf(MediaItem.Builder().setMediaId("shuffle/playlist:p1").build()), at = 1)
        assertEquals(listOf("p1"), store.recentPlaylistIds(5))
        assertNull(library.start("track/playlist:p1/0/t1"))
    }

    @Test
    fun albumsOpenOnTheirTracksWithCoversTheCarCanRead() = runBlocking {
        val added = library.children(BrowseIds.ADDED)
        assertEquals(listOf("album/al1"), ids(added))
        assertEquals(MediaMetadata.MEDIA_TYPE_ALBUM, added.single().mediaMetadata.mediaType)
        assertEquals("content://app.squirrel.android.artwork/t1?look=square", added.single().mediaMetadata.artworkUri.toString())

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
