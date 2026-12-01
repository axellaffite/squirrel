package app.squirrel.shared.music

import app.squirrel.shared.api.ApiError
import app.squirrel.shared.db.createDatabase
import app.squirrel.shared.testing.musicTrack
import app.squirrel.shared.testing.testDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MusicDownloadsTest {
    private val store = MusicStore(createDatabase(testDriver()), io = Dispatchers.Unconfined)
    private val executor = RecordingExecutor()
    private val downloads = MusicDownloads(store, executor, io = Dispatchers.Unconfined, now = { 1 })
    private val album = PinKey(PinKind.Album, "al1")
    private val playlist = PinKey(PinKind.Playlist, "pl1")
    private val server = mutableMapOf<PinKey, PinContent>()
    private var offline = false
    private val read: suspend (PinKey) -> PinContent = { key ->
        if (offline) throw RuntimeException("offline")
        server[key] ?: throw ApiError(404, "not_found", "gone")
    }

    private fun content(vararg tracks: String, title: String = "Album") = PinContent(title, "Artist", listOf("a"), tracks.map { musicTrack(it) })

    @Test
    fun pinningDownloadsItsTracksAndATrackKeptTwiceIsStoredOnce() = runTest {
        server[album] = content("a", "b")
        downloads.pin(album, wifiOnly = true, content = PinContent("Album", "Artist", emptyList(), emptyList()), read = read)
        server[playlist] = content("b", "c", title = "Road")
        downloads.pin(playlist, wifiOnly = false, content = server.getValue(playlist), read = read)

        assertEquals(listOf("a" to true, "b" to true, "c" to false, "b" to false), executor.started)
        assertEquals(setOf("a", "b", "c"), store.held().map { it.nodeId }.toSet())
        assertEquals(listOf("b", "c"), store.trackIds(playlist))

        downloads.unpin(album)
        assertEquals(listOf("a"), executor.removed)
        assertEquals(setOf("b", "c"), store.held().map { it.nodeId }.toSet())
    }

    @Test
    fun aTrackLeavingThePlaylistIsDroppedAtTheNextSync() = runTest {
        server[playlist] = content("a", "b")
        downloads.pin(playlist, true, server.getValue(playlist), read)
        server[playlist] = content("b")
        downloads.sync(read)
        assertEquals(listOf("a"), executor.removed)
        assertEquals(listOf("b"), store.held().map { it.nodeId })
    }

    @Test
    fun offlineAPinKeepsItsTracks() = runTest {
        server[album] = content("a")
        downloads.pin(album, true, server.getValue(album), read)
        offline = true
        val plan = downloads.sync(read)
        assertTrue(plan.isEmpty)
        assertEquals(listOf("a"), store.held().map { it.nodeId })
    }

    @Test
    fun aPinWhoseAlbumIsGoneIsDropped() = runTest {
        server[album] = content("a")
        downloads.pin(album, true, server.getValue(album), read)
        server.remove(album)
        downloads.sync(read)
        assertTrue(store.pins().isEmpty())
        assertEquals(listOf("a"), executor.removed)
    }

    @Test
    fun progressShowsOnThePinAndDoneTracksPlayOffline() = runTest {
        server[album] = content("a", "b")
        downloads.pin(album, true, server.getValue(album), read)
        store.setDownloadState("a", DownloadState.Done, 1000)
        store.setDownloadState("b", DownloadState.Downloading, 400)
        val pin = store.pins().single()
        assertEquals(2, pin.tracks)
        assertEquals(1, pin.done)
        assertEquals(1400, pin.bytes)
        assertEquals(listOf("a"), store.tracksOf(album).map { it.id })
        assertEquals(listOf("a"), store.downloadedTracks().map { it.id })
    }

    @Test
    fun wifiOnlyCanBeChangedLater() = runTest {
        server[album] = content("a")
        downloads.pin(album, true, server.getValue(album), read)
        downloads.setWifiOnly(album, false)
        assertEquals(listOf("a" to true, "a" to false), executor.started)
        assertEquals(false, store.pins().single().wifiOnly)
    }

    private class RecordingExecutor : DownloadExecutor {
        val started = mutableListOf<Pair<String, Boolean>>()
        val removed = mutableListOf<String>()
        override fun start(track: MusicTrack, wifiOnly: Boolean) {
            started += track.id to wifiOnly
        }
        override fun remove(id: String) {
            removed += id
        }
    }
}
