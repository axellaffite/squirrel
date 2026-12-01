package app.squirrel.shared.testing

import app.squirrel.shared.music.MusicTrack

/** A `TrackDto` as the server sends it. */
fun trackJson(
    id: String,
    title: String = "Song $id",
    album: String = "Album",
    albumId: String = "al1",
    artist: String = "Artist",
    version: String = "v-$id",
    durationMs: Long = 200_000,
) = """{"id":"$id","title":"$title","artist_id":"ar1","artist":"$artist","album_id":"$albumId","album":"$album",""" +
    """"album_artist":"$artist","duration_ms":$durationMs,"codec":"mp3","size":1000,"content_version":"$version",""" +
    """"has_cover":true,"added_at":"2026-11-30T10:00:00Z","favourite":false,"mine":true,"track_no":1}"""

fun albumJson(id: String, title: String = "Album $id", artist: String = "Artist") =
    """{"id":"$id","title":"$title","artist_id":"ar1","artist":"$artist","track_count":2,"duration_ms":400000,""" +
        """"added_at":"2026-11-30T10:00:00Z","mine":true,"cover_id":"t1"}"""

fun albumDetailJson(id: String, tracks: List<String>, title: String = "Album $id") =
    """{"album":${albumJson(id, title)},"favourite":false,"tracks":[${tracks.joinToString(",")}]}"""

fun playlistJson(id: String, name: String = "Playlist $id") =
    """{"id":"$id","name":"$name","track_count":1,"duration_ms":1,"cover_ids":["t1"],""" +
        """"created_at":"2026-11-30T10:00:00Z","updated_at":"2026-11-30T10:00:00Z","mine":true}"""

fun musicTrack(id: String, version: String = "v-$id") = MusicTrack(
    id = id,
    contentVersion = version,
    title = "Song $id",
    artist = "Artist",
    artistId = "ar1",
    album = "Album",
    albumId = "al1",
    albumArtist = "Artist",
    durationMs = 200_000,
    size = 1000,
)
