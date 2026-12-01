package app.squirrel.shared.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayCounterTest {
    @Test
    fun theThresholdIsThirtySecondsOrHalfTheTrack() {
        assertEquals(30_000, playThreshold(240_000))
        assertEquals(20_000, playThreshold(40_000))
        assertEquals(30_000, playThreshold(0))
    }

    @Test
    fun aPlayCountsOncePerPlaythrough() {
        val counter = PlayCounter()
        counter.start("t1", 240_000)
        repeat(29) { assertNull(counter.played(1000)) }
        assertEquals("t1", counter.played(1000))
        assertNull(counter.played(60_000))

        counter.start("t1", 240_000) // repeat one: a new playthrough
        assertEquals("t1", counter.played(30_000))
    }

    @Test
    fun aShortTrackCountsAtHalf() {
        val counter = PlayCounter()
        counter.start("t2", 0)
        counter.durationKnown(10_000)
        assertNull(counter.played(4_000))
        assertEquals("t2", counter.played(1_000))
    }

    @Test
    fun nothingCountsWithoutATrack() {
        assertNull(PlayCounter().played(60_000))
    }
}
