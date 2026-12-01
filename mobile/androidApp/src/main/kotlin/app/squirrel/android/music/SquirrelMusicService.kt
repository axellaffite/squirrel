package app.squirrel.android.music

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.squirrel.android.MainActivity
import app.squirrel.android.SquirrelApp
import app.squirrel.shared.music.PlayCounter
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/**
 * The music player: ExoPlayer in a [MediaLibraryService] (foreground `mediaPlayback`, audio
 * focus, pause when headphones are unplugged, the media notification and lock screen controls).
 * The app's [AndroidMusic], the notification and Android Auto are all controllers of this one
 * session, so they share one queue. Plays are counted here, where the music actually plays.
 */
@OptIn(UnstableApi::class)
class SquirrelMusicService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null
    private val counter = PlayCounter()

    private val app get() = application as SquirrelApp

    override fun onCreate() {
        super.onCreate()
        val music = app.music
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(MusicHttp.playback(music.caches, music.client)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                counter.start(mediaItem?.mediaId, mediaItem?.mediaMetadata?.durationMs ?: 0)
            }

            // The Shuffle and Repeat buttons show the mode the player is in.
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = showButtons()
            override fun onRepeatModeChanged(repeatMode: Int) = showButtons()
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaLibrarySession.Builder(this, player, LibraryCallback(music.library(), scope, packageName))
            .setSessionActivity(open)
            .setMediaButtonPreferences(PlayerButtons.of(player))
            .build()
        countPlays()
    }

    /** Every second of listening counts towards the play (30 s, or half a short track). */
    private fun countPlays() = scope.launch {
        while (isActive) {
            delay(TICK_MS)
            if (!player.isPlaying) continue
            if (player.duration > 0) counter.durationKnown(player.duration)
            val played = counter.played((TICK_MS * player.playbackParameters.speed).toLong()) ?: continue
            val at = Clock.System.now().toEpochMilliseconds()
            launch(Dispatchers.IO) {
                app.graph.musicStore.addPlay(played, at)
                MusicPlaysWorker.enqueue(this@SquirrelMusicService)
            }
        }
    }

    private fun showButtons() {
        session?.setMediaButtonPreferences(PlayerButtons.of(player))
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiped away while paused: nothing to keep playing for.
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private companion object {
        const val TICK_MS = 1000L
    }
}

private const val TAG = "SquirrelMusic"

/** The session's answers: who may connect, the browse tree, search, and what to play. */
@OptIn(UnstableApi::class)
internal class LibraryCallback(
    private val library: MusicLibrary,
    private val scope: CoroutineScope,
    private val ownPackage: String,
) : MediaLibraryService.MediaLibrarySession.Callback {
    private val searches = mutableMapOf<String, List<MediaItem>>()

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        if (!ControllerAccess.mayConnect(controller, ownPackage)) {
            Log.w(TAG, "Refused ${controller.packageName} (trusted ${controller.isTrusted}, verified ${controller.isPackageNameVerified})")
            return MediaSession.ConnectionResult.reject()
        }
        ControllerAccess.connected(controller.packageName)
        // Every player and library command, plus the Shuffle and Repeat buttons. The player
        // commands are left to the builder's default (all of them): copying them from another
        // result left the controllers unable to play.
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                    .add(PlayerButtons.SHUFFLE)
                    .add(PlayerButtons.REPEAT)
                    .build(),
            )
            .build()
    }

    /** The player's Shuffle and Repeat buttons (see [PlayerButtons]). */
    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val done = PlayerButtons.apply(customCommand, session.player)
        return Futures.immediateFuture(SessionResult(if (done) SessionResult.RESULT_SUCCESS else SessionError.ERROR_NOT_SUPPORTED))
    }

    override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
        ControllerAccess.disconnected(controller.packageName)
    }

    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> = scope.future { LibraryResult.ofItem(library.root(), params) }

    override fun onGetItem(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
        val item = if (mediaId == BrowseIds.ROOT) library.root() else library.expand(mediaId)?.let { (items, i) -> items[i] }
        if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
    }

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
        LibraryResult.ofItemList(paged(library.children(parentId), page, pageSize), params)
    }

    override fun onSearch(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = scope.future {
        val found = library.search(query)
        searches[query] = found
        session.notifySearchResultChanged(browser, query, found.size, params)
        LibraryResult.ofVoid()
    }

    override fun onGetSearchResult(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
        LibraryResult.ofItemList(paged(searches[query] ?: library.search(query), page, pageSize), params)
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = scope.future { library.resolve(mediaItems).toMutableList() }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
        val now = Clock.System.now().toEpochMilliseconds()
        withContext(Dispatchers.IO) { library.notePlayed(mediaItems, now) }
        // Play or Shuffle on a playlist: all of it, in order or shuffled.
        val started = mediaItems.singleOrNull()?.let { library.start(it.mediaId) }
        if (started != null) {
            mediaSession.player.shuffleModeEnabled = started.shuffle
            return@future MediaSession.MediaItemsWithStartPosition(started.items, started.index, 0)
        }
        // One track tapped in the car: its album or playlist plays, from it.
        val expanded = mediaItems.singleOrNull()?.let { library.expand(it.mediaId) }
        if (expanded != null) {
            MediaSession.MediaItemsWithStartPosition(expanded.first, expanded.second, startPositionMs)
        } else {
            val resolved = library.resolve(mediaItems)
            val start = if (resolved.size == mediaItems.size) startIndex else 0
            MediaSession.MediaItemsWithStartPosition(resolved, if (resolved.isEmpty()) C.INDEX_UNSET else start, startPositionMs)
        }
    }

    private fun paged(items: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem> {
        if (pageSize <= 0 || pageSize == Int.MAX_VALUE) return items
        return items.drop(page * pageSize).take(pageSize)
    }
}
