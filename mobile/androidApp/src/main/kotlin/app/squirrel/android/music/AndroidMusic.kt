package app.squirrel.android.music

import android.content.ComponentName
import android.content.Context
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.squirrel.shared.api.SquirrelApi
import app.squirrel.shared.music.MusicRepository
import app.squirrel.shared.music.MusicStore
import app.squirrel.shared.music.MusicTrack
import app.squirrel.ui.music.MusicPlatform
import app.squirrel.ui.music.Playback
import app.squirrel.ui.music.RepeatMode
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/**
 * Android's [MusicPlatform]: a media3 [MediaController] on [SquirrelMusicService], so the app,
 * the notification and the car drive one player. Also owns the caches, the authenticated HTTP
 * client and the downloader, one per process.
 */
@OptIn(UnstableApi::class)
class AndroidMusic(
    private val context: Context,
    private val api: () -> SquirrelApi?,
    private val store: () -> MusicStore,
) : MusicPlatform {
    val caches by lazy { MusicCaches(context) }
    val client by lazy { MusicHttp.client(api) }
    val downloader by lazy { MusicDownloader(context, caches, store, api) }
    override val downloads get() = downloader

    private val _playback = MutableStateFlow(Playback())
    override val playback: StateFlow<Playback> = _playback.asStateFlow()

    private val main = CoroutineScope(Dispatchers.Main.immediate)
    private var future: ListenableFuture<MediaController>? = null
    private var ticker: Job? = null

    /** The browse tree for the session (Android Auto). */
    fun library() = MusicLibrary(repo = { api()?.let(::MusicRepository) }, store = store(), streamUrl = { id -> api()?.contentUrl(id) })

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish(player)
    }

    /** The app is visible: connect to the player (starting its service when needed). */
    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, SquirrelMusicService::class.java))
        future = MediaController.Builder(context, token).buildAsync().also { f ->
            f.addListener({
                val controller = runCatching { f.get() }.getOrNull() ?: return@addListener
                controller.addListener(listener)
                publish(controller)
            }, ContextCompat.getMainExecutor(context))
        }
    }

    /** The app went away: the player plays on in its service; the screens stop following it. */
    fun disconnect() {
        ticker?.cancel()
        future?.let(MediaController::releaseFuture)
        future = null
    }

    private fun command(block: (MediaController) -> Unit) {
        connect()
        val f = future ?: return
        f.addListener({ runCatching { f.get() }.getOrNull()?.let(block) }, ContextCompat.getMainExecutor(context))
    }

    private fun publish(player: Player) {
        val queue = (0 until player.mediaItemCount).mapNotNull { MusicItems.track(player.getMediaItemAt(it)) }
        _playback.value = Playback(
            queue = queue,
            index = if (queue.isEmpty()) -1 else player.currentMediaItemIndex.coerceIn(0, queue.lastIndex),
            playing = player.isPlaying,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            positionMs = player.currentPosition.coerceAtLeast(0),
            durationMs = player.duration.takeIf { it > 0 } ?: 0,
            shuffle = player.shuffleModeEnabled,
            repeat = when (player.repeatMode) {
                Player.REPEAT_MODE_ONE -> RepeatMode.One
                Player.REPEAT_MODE_ALL -> RepeatMode.All
                else -> RepeatMode.Off
            },
            error = player.playerError?.let { "This track can't be played now." },
        )
        if (player.isPlaying) follow(player)
    }

    /** The position moves without events: read it twice a second while playing. */
    private fun follow(player: Player) {
        if (ticker?.isActive == true) return
        ticker = main.launch {
            while (isActive && player.isPlaying) {
                _playback.value = _playback.value.copy(positionMs = player.currentPosition.coerceAtLeast(0))
                delay(POSITION_MS)
            }
        }
    }

    private fun items(tracks: List<MusicTrack>): List<MediaItem> = tracks.map { MusicItems.playable(it) }

    override fun play(queue: List<MusicTrack>, start: Int, shuffle: Boolean, playlistId: String?) = command { c ->
        if (playlistId != null) {
            val now = Clock.System.now().toEpochMilliseconds()
            main.launch(Dispatchers.IO) { store().notePlaylistPlayed(playlistId, now) }
        }
        c.shuffleModeEnabled = shuffle
        c.setMediaItems(items(queue), start, 0)
        c.prepare()
        c.play()
    }

    override fun playNext(tracks: List<MusicTrack>) = command { c ->
        if (c.mediaItemCount == 0) {
            c.setMediaItems(items(tracks))
            c.prepare()
        } else {
            c.addMediaItems(c.currentMediaItemIndex + 1, items(tracks))
        }
    }

    override fun addToQueue(tracks: List<MusicTrack>) = command { c ->
        c.addMediaItems(items(tracks))
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
    }

    override fun toggle() = command { c -> if (c.isPlaying) c.pause() else c.play() }
    override fun next() = command { it.seekToNext() }
    override fun previous() = command { it.seekToPrevious() }
    override fun seekTo(positionMs: Long) = command { it.seekTo(positionMs) }
    override fun skipTo(index: Int) = command { if (index in 0 until it.mediaItemCount) it.seekTo(index, 0) }
    override fun setShuffle(on: Boolean) = command { it.shuffleModeEnabled = on }
    override fun setRepeat(mode: RepeatMode) = command {
        it.repeatMode = when (mode) {
            RepeatMode.Off -> Player.REPEAT_MODE_OFF
            RepeatMode.All -> Player.REPEAT_MODE_ALL
            RepeatMode.One -> Player.REPEAT_MODE_ONE
        }
    }

    override fun clearQueue() = command { c ->
        c.stop()
        c.clearMediaItems()
    }

    /** "Play X on Squirrel" reaching the app (MEDIA_PLAY_FROM_SEARCH): the session resolves [query]. */
    fun playFromSearch(query: String) = command { c ->
        val request = MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).build()).build()
        c.setMediaItems(listOf(request))
        c.prepare()
        c.play()
    }

    override fun flushPlaysSoon() = MusicPlaysWorker.enqueue(context)

    override suspend fun forget() {
        withContext(Dispatchers.Main) {
            future?.takeIf { it.isDone }?.let { f -> runCatching { f.get() }.getOrNull()?.run { stop(); clearMediaItems() } }
            disconnect()
            _playback.value = Playback()
            downloader.forget()
            ControllerAccess.forgetAll()
        }
        withContext(Dispatchers.IO) {
            caches.clear()
            ArtworkProvider.dir(context).deleteRecursively()
        }
    }

    private companion object {
        const val POSITION_MS = 500L
    }
}
