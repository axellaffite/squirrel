package app.squirrel.ui.music

import app.squirrel.shared.music.formatDuration
import io.github.axellaffite.lsdo.Doc
import io.github.axellaffite.lsdo.LsDoScreen
import io.github.axellaffite.lsdo.lsdoSpec
import io.github.axellaffite.lsdo.mapState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MusicSearchView(
    val query: String = "",
    @Doc("The query the results are for; null before 3 characters") val searched: String? = null,
    val artists: List<ArtistRow> = emptyList(),
    val albums: List<AlbumRow> = emptyList(),
    val tracks: List<TrackRow> = emptyList(),
    @Doc("Offline: only downloaded tracks are searched") val offline: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

@Serializable
sealed interface MusicSearchIntent {
    @Serializable @SerialName("search") @Doc("Type a query and search (artists, albums, tracks; 3 characters at least)")
    data class Search(val query: String) : MusicSearchIntent

    @Serializable @SerialName("play_track") @Doc("Play a track found, the other tracks found after it")
    data class PlayTrack(val id: String) : MusicSearchIntent
}

/** Music search as an LS-DO screen ("music_search"); results open through music_nav. */
class MusicSearchLsDo(private val vm: MusicSearchViewModel, private val playingId: () -> String? = { null }) : LsDoScreen<MusicSearchView, MusicSearchIntent> {
    override val lsdo = lsdoSpec<MusicSearchView, MusicSearchIntent>()
    override val state: StateFlow<MusicSearchView> = vm.state.mapState { s ->
        MusicSearchView(
            s.query, s.searched, s.artists.map { it.row() }, s.albums.map { it.row() }, s.tracks.map { it.row(playingId()) },
            s.offline, s.loading, s.error,
        )
    }

    override suspend fun perform(intent: MusicSearchIntent): String? = when (intent) {
        is MusicSearchIntent.Search -> null.also { vm.search(intent.query) }
        is MusicSearchIntent.PlayTrack -> if (vm.playTrack(intent.id)) null else "\"${intent.id}\" is not among the tracks found."
    }

    override fun availableIntents(state: MusicSearchView): Set<String> =
        if (state.tracks.isEmpty()) setOf("search") else setOf("search", "play_track")

    override fun isBusy(state: MusicSearchView): Boolean = state.loading
}

@Serializable
enum class RepeatChoice {
    @SerialName("off") Off,
    @SerialName("all") All,
    @SerialName("one") One,
}

@Serializable
data class QueueRow(val index: Int, val id: String, val title: String, val artist: String, val current: Boolean)

@Serializable
data class PlayerView(
    @Doc("The track playing or paused; null with an empty queue (no mini player)") val track: TrackRow? = null,
    val playing: Boolean = false,
    @Doc("Position in the track, m:ss") val position: String = "0:00",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: RepeatChoice = RepeatChoice.Off,
    val queue: List<QueueRow> = emptyList(),
    @Doc("The Now playing sheet is open") val sheetOpen: Boolean = false,
    val error: String? = null,
)

@Serializable
sealed interface PlayerIntent {
    @Serializable @SerialName("toggle") @Doc("Play or pause, as the mini player's button does")
    data object Toggle : PlayerIntent

    @Serializable @SerialName("next") @Doc("The next track")
    data object Next : PlayerIntent

    @Serializable @SerialName("previous") @Doc("Back to the start, or the previous track within the first 3 s")
    data object Previous : PlayerIntent

    @Serializable @SerialName("seek") @Doc("Go to a position, in ms")
    data class Seek(val positionMs: Long) : PlayerIntent

    @Serializable @SerialName("shuffle") @Doc("Shuffle on or off")
    data class Shuffle(val on: Boolean) : PlayerIntent

    @Serializable @SerialName("repeat") @Doc("Repeat off, all (the queue) or one (the track)")
    data class Repeat(val mode: RepeatChoice) : PlayerIntent

    @Serializable @SerialName("skip_to") @Doc("Play the queue's track at index")
    data class SkipTo(val index: Int) : PlayerIntent

    @Serializable @SerialName("clear") @Doc("Clear the queue (the player stops and hides)")
    data object Clear : PlayerIntent

    @Serializable @SerialName("open") @Doc("Open Now playing, as tapping the mini player does")
    data object Open : PlayerIntent

    @Serializable @SerialName("close") @Doc("Close Now playing")
    data object Close : PlayerIntent
}

internal fun playerView(p: Playback, sheetOpen: Boolean) = PlayerView(
    track = p.current?.row(p.current?.id),
    playing = p.playing,
    position = formatDuration(p.positionMs),
    positionMs = p.positionMs,
    durationMs = p.durationMs,
    shuffle = p.shuffle,
    repeat = RepeatChoice.entries[p.repeat.ordinal],
    queue = p.queue.mapIndexed { i, t -> QueueRow(i, t.id, t.title, t.artist, i == p.index) },
    sheetOpen = sheetOpen,
    error = p.error,
)

/** The player (mini player and Now playing) as an LS-DO screen ("player"). */
class PlayerLsDo(private val player: MusicPlatform, scope: CoroutineScope) : LsDoScreen<PlayerView, PlayerIntent> {
    override val lsdo = lsdoSpec<PlayerView, PlayerIntent>()
    private val _sheet = MutableStateFlow(false)

    /** Whether Now playing is open: the composable shows the sheet from it. */
    val sheet: StateFlow<Boolean> = _sheet.asStateFlow()

    override val state: StateFlow<PlayerView> = combine(player.playback, _sheet, ::playerView)
        .stateIn(scope, SharingStarted.Eagerly, playerView(player.playback.value, false))

    fun setSheet(open: Boolean) {
        _sheet.value = open
    }

    override suspend fun perform(intent: PlayerIntent): String? {
        val p = player.playback.value
        if (p.current == null && intent !is PlayerIntent.Close) return "Nothing is playing."
        when (intent) {
            PlayerIntent.Toggle -> player.toggle()
            PlayerIntent.Next -> player.next()
            PlayerIntent.Previous -> player.previous()
            is PlayerIntent.Seek -> player.seekTo(intent.positionMs.coerceAtLeast(0))
            is PlayerIntent.Shuffle -> player.setShuffle(intent.on)
            is PlayerIntent.Repeat -> player.setRepeat(RepeatMode.entries[intent.mode.ordinal])
            is PlayerIntent.SkipTo -> if (intent.index in p.queue.indices) player.skipTo(intent.index) else return "No track at ${intent.index}."
            PlayerIntent.Clear -> {
                player.clearQueue()
                _sheet.value = false
            }
            PlayerIntent.Open -> _sheet.value = true
            PlayerIntent.Close -> _sheet.value = false
        }
        return null
    }

    override fun availableIntents(state: PlayerView): Set<String> = when {
        state.track == null -> if (state.sheetOpen) setOf("close") else emptySet()
        state.sheetOpen -> setOf("toggle", "next", "previous", "seek", "shuffle", "repeat", "skip_to", "clear", "close")
        else -> setOf("toggle", "next", "previous", "seek", "shuffle", "repeat", "skip_to", "clear", "open")
    }
}
