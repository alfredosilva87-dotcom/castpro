package io.github.jqssun.airplay

import android.view.KeyEvent

enum class RemoteCommand { PLAY_PAUSE, PLAY, PAUSE, NEXT, PREVIOUS }

// what the remote asked of the sender; answered is null until it replies
data class RemoteHint(val command: RemoteCommand, val seq: Int, val answered: Boolean? = null)

// Fire TV remotes have no next/previous keys, only rewind and fast forward, and senders have no 10 s jump
fun remoteCommand(keyCode: Int): RemoteCommand? = when (keyCode) {
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK,
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> RemoteCommand.PLAY_PAUSE
    KeyEvent.KEYCODE_MEDIA_PLAY -> RemoteCommand.PLAY
    KeyEvent.KEYCODE_MEDIA_PAUSE -> RemoteCommand.PAUSE
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> RemoteCommand.NEXT
    KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> RemoteCommand.PREVIOUS
    else -> null
}
