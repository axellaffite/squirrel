package app.squirrel.ui.music

import app.squirrel.shared.music.DownloadExecutor
import app.squirrel.shared.music.MusicDownloads
import app.squirrel.shared.music.MusicRepository
import app.squirrel.shared.music.MusicStore
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.db.SquirrelDatabase
import app.squirrel.ui.testing.apiError
import app.squirrel.ui.testing.json
import app.squirrel.ui.testing.testApi
import app.squirrel.ui.testing.text
import app.cash.sqldelight.db.SqlDriver
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

fun trackJson(id: String, title: String = "Song $id", albumId: String = "al1", album: String = "Discovery", favourite: Boolean = false) =
    """{"id":"$id","title":"$title","artist_id":"ar1","artist":"Daft Punk","album_id":"$albumId","album":"$album",""" +
        """"album_artist":"Daft Punk","duration_ms":200000,"codec":"mp3","size":1000,"content_version":"v-$id",""" +
        """"has_cover":true,"added_at":"2026-11-30T10:00:00Z","favourite":$favourite,"mine":true,"track_no":1}"""

fun albumJson(id: String, title: String = "Discovery", mine: Boolean = true) =
    """{"id":"$id","title":"$title","artist_id":"ar1","artist":"Daft Punk","track_count":2,"duration_ms":400000,""" +
        """"added_at":"2026-11-30T10:00:00Z","mine":$mine,"cover_id":"t1","year":2001}"""

fun playlistJson(id: String, name: String, mine: Boolean = true) =
    """{"id":"$id","name":"$name","track_count":2,"duration_ms":400000,"cover_ids":["t1"],""" +
        """"created_at":"2026-11-30T10:00:00Z","updated_at":"2026-11-30T10:00:00Z","mine":$mine""" +
        (if (mine) "" else ""","shared_by":{"username":"bob","display_name":"Bob"}""") + "}"

/**
 * The music routes as the server answers them: album al1 (t1, t2), playlist pl1 "Road" (items i1 t1,
 * i2 t2), shared playlist pl2, liked track t3. [offline] makes every call fail as a dead network.
 */
class MusicServer {
    var offline = false
    val calls = mutableListOf<String>()
    val bodies = mutableListOf<String>()
    private var playlistName = "Road"
    private var items = listOf("i1" to "t1", "i2" to "t2")

    fun answer(scope: MockRequestHandleScope, request: HttpRequestData): HttpResponseData? = with(scope) {
        if (offline) throw kotlinx.io.IOException("offline")
        val path = request.url.encodedPath
        calls += "${request.method.value} $path"
        bodies += request.text()
        when {
            path == "/api/music" -> json(
                """{"upload_folder_id":"up","counts":{"tracks":3,"albums":1,"artists":1,"pending":0},""" +
                    """"recently_added":[${albumJson("al1")}],"recently_played":[],"favourite_albums":[],""" +
                    """"favourite_tracks":[${trackJson("t3", "Digital Love", favourite = true)}],""" +
                    """"playlists":[${playlistJson("pl1", playlistName)}],""" +
                    """"shared":[{"shared_by":{"username":"bob","display_name":"Bob"},"playlist":${playlistJson("pl2", "Bob's mix", mine = false)}}]}""",
            )
            path == "/api/music/albums/al1" -> json("""{"album":${albumJson("al1")},"favourite":false,"tracks":[${trackJson("t1")},${trackJson("t2")}]}""")
            path == "/api/music/albums" -> json("""{"items":[${albumJson("al1")}],"next_cursor":null}""")
            path == "/api/music/tracks" -> json("""{"items":[${trackJson("t1")},${trackJson("t2")}],"next_cursor":null}""")
            path == "/api/music/playlists/pl1" && request.method == HttpMethod.Patch -> {
                playlistName = Regex("\"name\":\"([^\"]*)\"").find(request.text())?.groupValues?.get(1).orEmpty()
                json(playlistJson("pl1", playlistName))
            }
            path == "/api/music/playlists/pl1" && request.method == HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
            path == "/api/music/playlists/pl1" -> json(playlistJson("pl1", playlistName))
            path == "/api/music/playlists/pl2" -> json(playlistJson("pl2", "Bob's mix", mine = false))
            path == "/api/music/playlists/pl1/items/remove" -> {
                items = items.filterNot { (item, _) -> item in request.text() }
                json("""{"changed":1}""")
            }
            path == "/api/music/playlists/pl1/items" && request.method == HttpMethod.Post -> json("""{"changed":1}""")
            path.matches(Regex("/api/music/playlists/pl[12]/items")) -> json(
                """{"items":[${items.joinToString(",") { (item, track) -> """{"item_id":"$item","track":${trackJson(track)}}""" }}],"next_cursor":null}""",
            )
            path == "/api/music/playlists" && request.method == HttpMethod.Post -> json(playlistJson("pl9", "New"), HttpStatusCode.Created)
            path == "/api/music/playlists" -> json("[${playlistJson("pl1", playlistName)}]")
            path.startsWith("/api/music/favourites/") -> respond("", HttpStatusCode.NoContent)
            path == "/api/music/search" -> json("""{"artists":[],"albums":[${albumJson("al1")}],"tracks":[${trackJson("t1")}]}""")
            path == "/api/music/albums/gone" -> apiError(HttpStatusCode.NotFound, "not_found", "This album does not exist.")
            else -> null
        }
    }

    fun handler(): suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { request ->
        answer(this, request) ?: apiError(HttpStatusCode.NotFound, "not_found", "No route")
    }
}

/** The player as the screens see it: records what was asked. */
class FakeMusicPlatform : MusicPlatform {
    override val playback = MutableStateFlow(Playback())
    val started = mutableListOf<String>()
    val removed = mutableListOf<String>()
    val calls = mutableListOf<String>()
    var forgotten = false

    override val downloads = object : DownloadExecutor {
        override fun start(track: MusicTrack, wifiOnly: Boolean) {
            started += track.id
        }
        override fun remove(id: String) {
            removed += id
        }
    }

    /** The playlists [play] was told the queue came from. */
    val playedPlaylists = mutableListOf<String>()

    override fun play(queue: List<MusicTrack>, start: Int, shuffle: Boolean, playlistId: String?) {
        playlistId?.let { playedPlaylists += it }
        calls += "play ${queue.joinToString(",") { it.id }} from $start${if (shuffle) " shuffled" else ""}"
        playback.value = Playback(queue, start, playing = true, shuffle = shuffle)
    }
    override fun playNext(tracks: List<MusicTrack>) { calls += "next ${tracks.map { it.id }}" }
    override fun addToQueue(tracks: List<MusicTrack>) { calls += "queue ${tracks.map { it.id }}" }
    override fun toggle() = playback.update { it.copy(playing = !it.playing) }
    override fun next() = playback.update { it.copy(index = (it.index + 1).coerceAtMost(it.queue.lastIndex)) }
    override fun previous() = playback.update { it.copy(index = (it.index - 1).coerceAtLeast(0)) }
    override fun seekTo(positionMs: Long) = playback.update { it.copy(positionMs = positionMs) }
    override fun skipTo(index: Int) = playback.update { it.copy(index = index) }
    override fun setShuffle(on: Boolean) = playback.update { it.copy(shuffle = on) }
    override fun setRepeat(mode: RepeatMode) = playback.update { it.copy(repeat = mode) }
    override fun clearQueue() { playback.value = Playback() }
    override fun flushPlaysSoon() { calls += "flush" }
    override suspend fun forget() { forgotten = true }
}

/** Music dependencies over [server] and an in-memory database. */
suspend fun musicDeps(server: MusicServer, driver: SqlDriver, player: FakeMusicPlatform = FakeMusicPlatform()): MusicDeps {
    val store = MusicStore(SquirrelDatabase(driver), io = Dispatchers.Default)
    return MusicDeps(
        repo = MusicRepository(testApi(server.handler())),
        store = store,
        downloads = MusicDownloads(store, player.downloads, io = Dispatchers.Default),
        player = player,
        io = Dispatchers.Default,
    )
}
