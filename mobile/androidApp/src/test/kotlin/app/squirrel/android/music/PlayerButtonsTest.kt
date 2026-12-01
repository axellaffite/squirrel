package app.squirrel.android.music

import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The player's Shuffle and Repeat buttons: what they show and what a press does. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PlayerButtonsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun theButtonsShowTheCurrentModes() {
        val (shuffle, repeat) = PlayerButtons.of(shuffle = false, repeatMode = Player.REPEAT_MODE_OFF)
        assertEquals(CommandButton.ICON_SHUFFLE_OFF, shuffle.icon)
        assertEquals("Shuffle: off", shuffle.displayName)
        assertEquals(CommandButton.ICON_REPEAT_OFF, repeat.icon)
        assertEquals("Repeat: off", repeat.displayName)

        val (on, one) = PlayerButtons.of(shuffle = true, repeatMode = Player.REPEAT_MODE_ONE)
        assertEquals(CommandButton.ICON_SHUFFLE_ON, on.icon)
        assertEquals(CommandButton.ICON_REPEAT_ONE, one.icon)
        assertEquals("Repeat: this track", one.displayName)
        assertEquals(CommandButton.ICON_REPEAT_ALL, PlayerButtons.of(false, Player.REPEAT_MODE_ALL)[1].icon)
        // The car (a legacy controller) only gets buttons that may go to the overflow slot.
        assertTrue(shuffle.slots.contains(CommandButton.SLOT_OVERFLOW))
        assertTrue(repeat.slots.contains(CommandButton.SLOT_OVERFLOW))
    }

    @Test
    fun repeatCyclesOffThenTheQueueThenThisTrack() {
        val player = ExoPlayer.Builder(context).setLooper(Looper.getMainLooper()).build()
        try {
            assertEquals(Player.REPEAT_MODE_OFF, player.repeatMode)
            val seen = (1..3).map {
                assertTrue(PlayerButtons.apply(PlayerButtons.REPEAT, player))
                shadowOf(Looper.getMainLooper()).idle()
                player.repeatMode
            }
            assertEquals(listOf(Player.REPEAT_MODE_ALL, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_OFF), seen)

            assertFalse(player.shuffleModeEnabled)
            PlayerButtons.apply(PlayerButtons.SHUFFLE, player)
            assertTrue(player.shuffleModeEnabled)
            PlayerButtons.apply(PlayerButtons.SHUFFLE, player)
            assertFalse(player.shuffleModeEnabled)

            assertFalse(PlayerButtons.apply(SessionCommand("other", Bundle.EMPTY), player))
        } finally {
            player.release()
        }
    }
}
