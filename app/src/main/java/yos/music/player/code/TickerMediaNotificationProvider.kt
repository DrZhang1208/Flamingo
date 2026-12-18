package yos.music.player.code

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import com.google.common.collect.ImmutableList
import yos.music.player.R
import yos.music.player.data.libraries.SettingsLibrary

@OptIn(UnstableApi::class)
internal class TickerMediaNotificationProvider(
    private val delegate: DefaultMediaNotificationProvider,
    private val tickerProvider: () -> String?
) : MediaNotification.Provider {
    override fun createNotification(
        mediaSession: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback
    ): MediaNotification {
        val result = delegate.createNotification(
            mediaSession,
            customLayout,
            actionFactory,
            onNotificationChangedCallback
        )
        val ticker = tickerProvider()
        result.notification.tickerText = ticker
        if (!ticker.isNullOrBlank()) {
            result.notification.extras.putInt("ticker_icon", R.drawable.flamingo_ticker_icon)
            result.notification.extras.putBoolean("ticker_icon_switch", false)
        }
        return result
    }

    override fun handleCustomCommand(mediaSession: MediaSession, action: String, extras: Bundle): Boolean =
        delegate.handleCustomCommand(mediaSession, action, extras)
}

@OptIn(UnstableApi::class)
internal fun buildMediaSessionCustomButtons(
    player: Player,
    shuffleAction: String,
    repeatAction: String
): ImmutableList<CommandButton> {
    if (!SettingsLibrary.NotificationEnableIcon) return ImmutableList.of()
    val useSmallerIcon = SettingsLibrary.NotificationSmallerIcon

    val shuffleButtonIcon = if (MediaController.shuffleEnabled.value) {
        if (useSmallerIcon) R.drawable.ic_mini_shuffle else R.drawable.ic_shuffle
    } else {
        if (useSmallerIcon) R.drawable.ic_mini_shuffle_off else R.drawable.ic_shuffle_off
    }
    val shuffleButton = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
        .setCustomIconResId(shuffleButtonIcon)
        .setDisplayName(shuffleAction)
        .setSessionCommand(SessionCommand(shuffleAction, Bundle()))
        .build()

    val repeatButtonIcon = when (player.repeatMode) {
        Player.REPEAT_MODE_ONE -> if (useSmallerIcon) R.drawable.ic_mini_repeat_one else R.drawable.ic_repeat_one
        Player.REPEAT_MODE_ALL -> if (useSmallerIcon) R.drawable.ic_mini_repeat else R.drawable.ic_repeat
        else -> if (useSmallerIcon) R.drawable.ic_mini_repeat_off else R.drawable.ic_repeat_off
    }
    val repeatButton = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
        .setCustomIconResId(repeatButtonIcon)
        .setDisplayName(repeatAction)
        .setSessionCommand(SessionCommand(repeatAction, Bundle()))
        .build()

    return ImmutableList.of(shuffleButton, repeatButton)
}

/**
 * Resolves the exposed [Player.Commands] for the active playback mode:
 * - In Wander mode (`wanderMode == true`), the queue holds only the current song
 *   with `REPEAT_MODE_OFF`, so ExoPlayer itself omits `COMMAND_SEEK_TO_NEXT` /
 *   `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM`. Explicitly expose next commands while
 *   removing previous commands so notification/lockscreen/headset next always works.
 */
internal fun resolveWanderCommandSet(
    baseCommands: Set<Int>,
    wanderMode: Boolean
): Set<Int> {
    if (!wanderMode) return baseCommands
    val result = LinkedHashSet(baseCommands)
    result.remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
    result.remove(Player.COMMAND_SEEK_TO_PREVIOUS)
    result.add(Player.COMMAND_SEEK_TO_NEXT)
    result.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
    return result
}

@OptIn(UnstableApi::class)
internal fun resolveWanderAvailableCommands(
    base: Player.Commands,
    wanderMode: Boolean
): Player.Commands {
    if (!wanderMode) return base
    return base.buildUpon()
        .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
        .add(Player.COMMAND_SEEK_TO_NEXT)
        .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        .build()
}

internal fun resolveWanderCommandAvailable(
    command: Int,
    wanderMode: Boolean,
    fallback: (Int) -> Boolean
): Boolean {
    if (wanderMode) {
        if (command == Player.COMMAND_SEEK_TO_PREVIOUS ||
            command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        ) {
            return false
        }
        if (command == Player.COMMAND_SEEK_TO_NEXT ||
            command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
        ) {
            return true
        }
    }
    return fallback(command)
}

/**
 * Reserves the Android 13+ SystemUI "previous" media notification slot when
 * Wander mode hides previous so custom actions (Shuffle on far-left, Repeat on
 * far-right) keep the exact same 5-slot alignment as normal playback instead of
 * collapsing inward into the previous slot.
 */
@OptIn(UnstableApi::class)
internal fun shouldReservePrevNotificationSlot(wanderMode: Boolean): Boolean = wanderMode

@OptIn(UnstableApi::class)
internal fun buildWanderSessionExtras(wanderMode: Boolean): Bundle {
    if (!shouldReservePrevNotificationSlot(wanderMode)) return Bundle.EMPTY
    return Bundle().apply {
        putBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_PREV, true)
    }
}
