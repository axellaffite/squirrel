package app.squirrel.android.music

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand

/**
 * The player's Shuffle and Repeat buttons, beside the transport in the car's player and the
 * media notification. Shuffle toggles; Repeat cycles off → the whole queue → this track → off.
 */
@OptIn(UnstableApi::class)
object PlayerButtons {
    val SHUFFLE = SessionCommand("app.squirrel.shuffle", Bundle.EMPTY)
    val REPEAT = SessionCommand("app.squirrel.repeat", Bundle.EMPTY)

    /** The buttons for the player's current shuffle and repeat modes. */
    fun of(shuffle: Boolean, repeatMode: Int): List<CommandButton> = listOf(
        CommandButton.Builder(if (shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
            .setDisplayName(if (shuffle) "Shuffle: on" else "Shuffle: off")
            .setSessionCommand(SHUFFLE)
            // Overflow as a fallback: the car gets only buttons that may go there.
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(
            when (repeatMode) {
                Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
                Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
                else -> CommandButton.ICON_REPEAT_OFF
            },
        )
            .setDisplayName(
                when (repeatMode) {
                    Player.REPEAT_MODE_ALL -> "Repeat: all"
                    Player.REPEAT_MODE_ONE -> "Repeat: this track"
                    else -> "Repeat: off"
                },
            )
            .setSessionCommand(REPEAT)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build(),
    )

    fun of(player: Player): List<CommandButton> = of(player.shuffleModeEnabled, player.repeatMode)

    /** Off → all → one → off. */
    fun nextRepeat(mode: Int): Int = when (mode) {
        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
        else -> Player.REPEAT_MODE_OFF
    }

    /** Runs [command] on [player]; false when it is none of these buttons. */
    fun apply(command: SessionCommand, player: Player): Boolean = when (command.customAction) {
        SHUFFLE.customAction -> {
            player.shuffleModeEnabled = !player.shuffleModeEnabled
            true
        }
        REPEAT.customAction -> {
            player.repeatMode = nextRepeat(player.repeatMode)
            true
        }
        else -> false
    }
}
