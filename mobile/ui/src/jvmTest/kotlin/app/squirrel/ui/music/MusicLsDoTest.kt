package app.squirrel.ui.music

import app.squirrel.shared.db.createJvmDriver
import app.squirrel.ui.testing.runReal
import io.github.axellaffite.lsdo.runtime.LsDoRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** The music screens driven the way an agent does: ls, then do, through the LS-DO registry. */
@OptIn(ExperimentalCoroutinesApi::class)
class MusicLsDoTest {
    @BeforeTest
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val server = MusicServer()
    private val player = FakeMusicPlatform()
    private val driver = createJvmDriver()

    private fun intent(text: String) = Json.parseToJsonElement(text)

    private suspend fun registry(name: String, screen: io.github.axellaffite.lsdo.LsDoScreen<*, *>) =
        LsDoRegistry(settle = 50.milliseconds).apply { register(name, screen) }

    @Test
    fun theHomeShowsItsRowsAndPlaysALikedTrack() = runReal {
        val vm = MusicHomeViewModel(musicDeps(server, driver, player))
        val registry = registry("music_home", MusicHomeLsDo(vm))
        val listed = registry.perform("music_home", intent("""{"type":"refresh"}"""))
        assertTrue(listed.ok, listed.message)
        val state = listed.screens.screen("music_home").state()
        assertEquals(listOf("Discovery"), state.rows("recentlyAdded").map { it.string("title") })
        assertEquals(listOf("Road"), state.rows("playlists").map { it.string("name") })
        assertEquals(listOf("Bob"), state.rows("shared").map { it.string("sharedBy") })
        assertEquals("false", state.string("offline"))

        val played = registry.perform("music_home", intent("""{"type":"play_track","id":"t3"}"""))
        assertTrue(played.ok, played.message)
        assertEquals(listOf("play t3 from 0"), player.calls)
        assertFalse(registry.perform("music_home", intent("""{"type":"play_track","id":"nope"}""")).ok)
    }

    @Test
    fun offlineTheHomeShowsOnlyDownloads() = runReal {
        val deps = musicDeps(server, driver, player)
        val album = CollectionViewModel(deps, app.squirrel.shared.music.PinKey(app.squirrel.shared.music.PinKind.Album, "al1"), "Discovery")
        album.load()
        album.pin(wifiOnly = true)
        deps.store.setDownloadState("t1", app.squirrel.shared.music.DownloadState.Done, 1000)
        server.offline = true
        val vm = MusicHomeViewModel(deps)
        val registry = registry("music_home", MusicHomeLsDo(vm))
        val state = registry.perform("music_home", intent("""{"type":"refresh"}""")).screens.screen("music_home").state()
        assertEquals("true", state.string("offline"))
        assertEquals(listOf("t1"), state.rows("offlineTracks").map { it.string("id") })
        assertEquals(listOf("Discovery"), state.rows("downloaded").map { it.string("title") })
        assertTrue(state.rows("playlists").isEmpty())
    }

    @Test
    fun anAlbumPlaysLikesAndDownloads() = runReal {
        val vm = CollectionViewModel(musicDeps(server, driver, player), app.squirrel.shared.music.PinKey(app.squirrel.shared.music.PinKind.Album, "al1"), "")
        val registry = registry("music_album", CollectionLsDo(vm))
        val loaded = registry.perform("music_album", intent("""{"type":"refresh"}"""))
        assertEquals(listOf("t1", "t2"), loaded.screens.screen("music_album").state().rows("tracks").map { it.string("id") })
        assertFalse("rename" in loaded.screens.screen("music_album").actionNames())

        assertTrue(registry.perform("music_album", intent("""{"type":"play","index":1,"shuffle":true}""")).ok)
        assertEquals("play t1,t2 from 1 shuffled", player.calls.last())
        assertTrue(player.playedPlaylists.isEmpty(), "an album is no playlist for the car's Home")

        val liked = registry.perform("music_album", intent("""{"type":"like","on":true}"""))
        assertTrue(liked.ok, liked.message)
        assertEquals("true", liked.screens.screen("music_album").state().string("favourite"))
        assertTrue("PUT /api/music/favourites/albums/al1" in server.calls)

        val pinned = registry.perform("music_album", intent("""{"type":"download","wifiOnly":true}"""))
        assertTrue(pinned.ok, pinned.message)
        assertEquals(listOf("t1", "t2"), player.started)
        delay(200) // the pins flow
        val download = registry.ls("music_album")!!.getValue("state").jsonObject.getValue("download").jsonObject
        assertEquals("2", download.string("tracks"))

        assertTrue(registry.perform("music_album", intent("""{"type":"remove_download"}""")).ok)
        assertEquals(listOf("t1", "t2"), player.removed)
    }

    @Test
    fun yourPlaylistIsEditedASharedOneIsNot() = runReal {
        val deps = musicDeps(server, driver, player)
        val own = CollectionViewModel(deps, app.squirrel.shared.music.PinKey(app.squirrel.shared.music.PinKind.Playlist, "pl1"), "")
        val registry = registry("music_playlist", CollectionLsDo(own))
        registry.perform("music_playlist", intent("""{"type":"refresh"}"""))
        val renamed = registry.perform("music_playlist", intent("""{"type":"rename","name":"Road trip"}"""))
        assertTrue(renamed.ok, renamed.message)
        assertEquals("Road trip", renamed.screens.screen("music_playlist").state().string("title"))
        val removed = registry.perform("music_playlist", intent("""{"type":"remove","itemId":"i1"}"""))
        assertTrue(removed.ok, removed.message)
        assertEquals(listOf("t2"), removed.screens.screen("music_playlist").state().rows("tracks").map { it.string("id") })
        // Played from its page: remembered for the car's Home.
        assertTrue(registry.perform("music_playlist", intent("""{"type":"play","index":0}""")).ok)
        assertEquals(listOf("pl1"), player.playedPlaylists)

        val shared = CollectionViewModel(deps, app.squirrel.shared.music.PinKey(app.squirrel.shared.music.PinKind.Playlist, "pl2"), "")
        val other = registry("music_playlist", CollectionLsDo(shared))
        val listed = other.perform("music_playlist", intent("""{"type":"refresh"}"""))
        assertFalse("rename" in listed.screens.screen("music_playlist").actionNames())
        assertFalse(other.perform("music_playlist", intent("""{"type":"delete"}""")).ok)
    }

    @Test
    fun aTrackIsAddedToAPlaylist() = runReal {
        val vm = CollectionViewModel(musicDeps(server, driver, player), app.squirrel.shared.music.PinKey(app.squirrel.shared.music.PinKind.Album, "al1"), "")
        val registry = registry("music_album", CollectionLsDo(vm))
        registry.perform("music_album", intent("""{"type":"refresh"}"""))
        val added = registry.perform("music_album", intent("""{"type":"add_to_playlist","id":"t1","playlist":"pl1"}"""))
        assertTrue(added.ok, added.message)
        assertEquals("Added to Road.", added.screens.screen("music_album").state().string("notice"))
        assertTrue(server.bodies.any { "\"track_ids\":[\"t1\"]" in it })
    }

    @Test
    fun theLibraryPagesAndSearchFallsBackToDownloads() = runReal {
        val deps = musicDeps(server, driver, player)
        val tracks = LibraryViewModel(deps, LibrarySection.Tracks)
        val registry = registry("music_library", LibraryLsDo(tracks))
        val listed = registry.perform("music_library", intent("""{"type":"refresh"}"""))
        assertEquals(listOf("t1", "t2"), listed.screens.screen("music_library").state().rows("tracks").map { it.string("id") })
        assertTrue(registry.perform("music_library", intent("""{"type":"play_track","id":"t2"}""")).ok)
        assertEquals("play t1,t2 from 1", player.calls.last())

        val search = MusicSearchViewModel(deps)
        val found = registry("music_search", MusicSearchLsDo(search)).perform("music_search", intent("""{"type":"search","query":"disc"}"""))
        assertEquals(listOf("al1"), found.screens.screen("music_search").state().rows("albums").map { it.string("id") })
        server.offline = true
        search.search("daft")
        assertTrue(search.state.value.offline)
        assertTrue(search.state.value.tracks.isEmpty())
    }

    private fun JsonObject.screen(id: String) = getValue("screens").jsonArray.map { it.jsonObject }.single { it.string("id") == id }
    private fun JsonObject.state() = getValue("state").jsonObject
    private fun JsonObject.rows(key: String) = getValue(key).jsonArray.map { it.jsonObject }
    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.actionNames() = getValue("actions").jsonArray.map { it.jsonObject.string("name") }
}
