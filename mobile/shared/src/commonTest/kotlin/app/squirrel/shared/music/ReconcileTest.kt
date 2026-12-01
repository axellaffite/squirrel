package app.squirrel.shared.music

import app.squirrel.shared.testing.musicTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReconcileTest {
    private val album = PinKey(PinKind.Album, "al1")
    private val playlist = PinKey(PinKind.Playlist, "pl1")

    @Test
    fun newPinsDownloadEachOfTheirTracks() {
        val plan = planDownloads(listOf(PinnedTracks(album, true, listOf(musicTrack("a"), musicTrack("b")))), emptyList())
        assertEquals(listOf("a", "b"), plan.add.map { it.track.id })
        assertTrue(plan.remove.isEmpty())
        assertTrue(plan.add.all { it.wifiOnly })
    }

    @Test
    fun aTrackTwoPinsKeepIsStoredOnceAndWifiOnlyOnlyIfBothSaySo() {
        val plan = planDownloads(
            listOf(
                PinnedTracks(album, wifiOnly = true, tracks = listOf(musicTrack("a"), musicTrack("b"))),
                PinnedTracks(playlist, wifiOnly = false, tracks = listOf(musicTrack("b"))),
            ),
            emptyList(),
        )
        assertEquals(listOf("a", "b"), plan.add.map { it.track.id })
        assertEquals(listOf(true, false), plan.add.map { it.wifiOnly })
    }

    @Test
    fun tracksNoPinKeepsAreRemovedAndKeptOnesStay() {
        val held = listOf(Held("a", "v-a", true), Held("b", "v-b", true), Held("c", "v-c", true))
        val plan = planDownloads(listOf(PinnedTracks(album, true, listOf(musicTrack("a"), musicTrack("b")))), held)
        assertEquals(listOf("c"), plan.remove)
        assertTrue(plan.add.isEmpty())
        assertTrue(plan.restart.isEmpty())
    }

    @Test
    fun unpinningTheLastPinRemovesEverything() {
        val plan = planDownloads(emptyList(), listOf(Held("a", "v-a", true)))
        assertEquals(listOf("a"), plan.remove)
    }

    @Test
    fun aNewContentVersionIsRemovedThenDownloadedAgain() {
        val plan = planDownloads(listOf(PinnedTracks(album, true, listOf(musicTrack("a", version = "v2")))), listOf(Held("a", "v1", true)))
        assertEquals(listOf("a"), plan.remove)
        assertEquals(listOf("v2"), plan.add.map { it.track.contentVersion })
    }

    @Test
    fun aChangedNetworkConditionOrAFailureRestarts() {
        val plan = planDownloads(
            listOf(PinnedTracks(album, false, listOf(musicTrack("a"), musicTrack("b")))),
            listOf(Held("a", "v-a", wifiOnly = true), Held("b", "v-b", wifiOnly = false, failed = true)),
        )
        assertEquals(listOf("a", "b"), plan.restart.map { it.track.id })
        assertEquals(listOf(false, false), plan.restart.map { it.wifiOnly })
        assertTrue(plan.add.isEmpty() && plan.remove.isEmpty())
    }

    @Test
    fun nothingToDoWhenInLine() {
        assertTrue(planDownloads(listOf(PinnedTracks(album, true, listOf(musicTrack("a")))), listOf(Held("a", "v-a", true))).isEmpty)
    }
}
