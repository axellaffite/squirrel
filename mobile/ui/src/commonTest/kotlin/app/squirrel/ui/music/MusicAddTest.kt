package app.squirrel.ui.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicAddTest {
    @Test
    fun audio_files_are_known_by_their_extension_whatever_its_case() {
        listOf("a.mp3", "b.FLAC", "c.m4a", "d.aac", "e.ogg", "f.oga", "g.opus", "h.wav", "i.aif", "j.AIFF", "x.y.mp3")
            .forEach { assertTrue(isAudioName(it), it) }
        listOf("notes.txt", "cover.jpg", "mp3", "song.mp3.zip", "noext", ".mp3x")
            .forEach { assertFalse(isAudioName(it), it) }
    }

    @Test
    fun files_left_out_are_named_or_counted() {
        assertNull(refusedNotice(emptyList()))
        assertEquals("notes.txt isn't audio, so it was not added.", refusedNotice(listOf("notes.txt")))
        assertEquals("2 files aren't audio, so they were not added.", refusedNotice(listOf("a.txt", "b.jpg")))
    }
}
