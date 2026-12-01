package app.squirrel.android.music

import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.squirrel.shared.db.createAndroidDriver
import app.squirrel.shared.db.createDatabase
import app.squirrel.shared.music.MusicStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A library service for the test: the session is built by hand below. */
class TestLibraryService : MediaLibraryService() {
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = null
}

/**
 * What a controller may do once connected: the app, the notification and the car must be able to
 * play, skip and browse, and press Shuffle and Repeat. (A connection once lost every player
 * command, so nothing played.)
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SessionConnectTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val player = ExoPlayer.Builder(context).setLooper(Looper.getMainLooper()).build()
    private val service = Robolectric.buildService(TestLibraryService::class.java).create().get()
    private val driver = createAndroidDriver(context)
    private val library = MusicLibrary(repo = { null }, store = MusicStore(createDatabase(driver)), streamUrl = { null })
    private val callback = LibraryCallback(library, CoroutineScope(Dispatchers.Unconfined), "app.squirrel.android")
    private val session = MediaLibraryService.MediaLibrarySession.Builder(service, player, callback)
        .setMediaButtonPreferences(PlayerButtons.of(player))
        .build()

    @After
    fun tearDown() {
        session.release()
        player.release()
        driver.close()
        ControllerAccess.forgetAll()
    }

    private fun controller(packageName: String, trusted: Boolean = false, verified: Boolean = true) =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(packageName, 0, 0, 0, 0, trusted, Bundle.EMPTY, verified)

    @Test
    fun theAppAndTheCarMayPlayBrowseAndPressShuffleAndRepeat() {
        for (who in listOf("app.squirrel.android", "com.google.android.projection.gearhead")) {
            val result = callback.onConnect(session, controller(who))
            assertTrue(result.isAccepted, who)
            for (command in listOf(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_SET_SHUFFLE_MODE)) {
                assertTrue(result.availablePlayerCommands.contains(command), "$who: player command $command")
            }
            assertTrue(result.availableSessionCommands.contains(PlayerButtons.SHUFFLE), who)
            assertTrue(result.availableSessionCommands.contains(PlayerButtons.REPEAT), who)
            assertTrue(result.availableSessionCommands.contains(SessionCommand.COMMAND_CODE_LIBRARY_GET_LIBRARY_ROOT), who)
            assertTrue(result.availableSessionCommands.contains(SessionCommand.COMMAND_CODE_LIBRARY_GET_CHILDREN), who)
        }
    }

    @Test
    fun pressingShuffleAndRepeatChangesThePlayer() {
        val future = androidx.media3.session.MediaController.Builder(context, session.token).buildAsync()
        org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
        val app = future.get()
        try {
            app.sendCustomCommand(PlayerButtons.REPEAT, Bundle.EMPTY)
            org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
            kotlin.test.assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
            app.sendCustomCommand(PlayerButtons.SHUFFLE, Bundle.EMPTY)
            org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(player.shuffleModeEnabled)
        } finally {
            app.release()
        }
    }

    @Test
    fun anUnknownAppIsRefused() {
        assertFalse(callback.onConnect(session, controller("com.example.snoop")).isAccepted)
        // The car's name alone is not enough: the system must have verified it.
        assertFalse(callback.onConnect(session, controller("com.google.android.projection.gearhead", verified = false)).isAccepted)
    }
}
