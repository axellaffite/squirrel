package app.squirrel.shared.music

import app.squirrel.api.models.MusicSearchResults
import app.squirrel.shared.api.ApiJson
import app.squirrel.shared.testing.albumJson
import app.squirrel.shared.testing.musicTrack
import app.squirrel.shared.testing.trackJson
import kotlin.test.Test
import kotlin.test.assertEquals

class VoiceQueryTest {
    private fun results(albums: List<String> = emptyList(), artists: List<String> = emptyList(), tracks: List<String> = emptyList()) =
        ApiJson.decodeFromString<MusicSearchResults>(
            """{"albums":[${albums.joinToString(",")}],"artists":[${artists.joinToString(",")}],"tracks":[${tracks.joinToString(",")}]}""",
        )

    private fun artist(id: String, name: String) = """{"id":"$id","name":"$name","album_count":1,"track_count":2}"""

    @Test
    fun anAlbumNamedExactlyWins() {
        val choice = chooseForQuery("discovery", results(albums = listOf(albumJson("al1", "Discovery")), tracks = listOf(trackJson("t1"))))
        assertEquals(VoiceChoice.Album("al1"), choice)
    }

    @Test
    fun anArtistNamedExactlyPlaysTheArtist() {
        assertEquals(VoiceChoice.Artist("ar9"), chooseForQuery("Daft Punk", results(artists = listOf(artist("ar9", "Daft Punk")), tracks = listOf(trackJson("t1")))))
    }

    @Test
    fun tracksComeWithAnExactTitleFirst() {
        val choice = chooseForQuery("one more time", results(tracks = listOf(trackJson("t1", "One more time (live)"), trackJson("t2", "One More Time"))))
        assertEquals(listOf("t2", "t1"), (choice as VoiceChoice.Tracks).tracks.map { it.id })
    }

    @Test
    fun otherwiseTheFirstAlbumThenNothing() {
        assertEquals(VoiceChoice.Album("al2"), chooseForQuery("disc", results(albums = listOf(albumJson("al2", "Discovery")))))
        assertEquals(VoiceChoice.Nothing, chooseForQuery("zzz", results()))
    }

    @Test
    fun offlineMatchesDownloadedTracks() {
        val tracks = listOf(musicTrack("a").copy(artist = "Daft Punk", albumArtist = "Daft Punk"), musicTrack("b").copy(title = "Around the world"))
        assertEquals(listOf("a"), matchDownloaded("daft punk", tracks).map { it.id })
        assertEquals(listOf("b"), matchDownloaded("world", tracks).map { it.id })
        assertEquals(tracks, matchDownloaded(" ", tracks))
    }
}
