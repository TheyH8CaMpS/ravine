package dev.veil.launcher.data

import android.view.KeyEvent

/** One pending single press. All calls (including the timeout) run on the service main thread. */
internal class ScoresShortcut(
    private val postAt: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val single: (String) -> Unit,
    private val toggle: () -> Unit,
) {
    private var pending: Runnable? = null
    private var deadline = 0L
    private var firstCode = -1
    private var secondDown: Runnable? = null

    fun down(code: Int, time: Long, enabled: Boolean) {
        val first = pending ?: return
        remove(first)
        pending = null
        if (enabled && code == firstCode && time <= deadline) secondDown = first else first.run()
    }

    fun up(code: Int, time: Long, target: String, enabled: Boolean, canceled: Boolean) {
        val first = secondDown
        secondDown = null
        if (canceled) {
            first?.run()
            return
        }
        if (!enabled) {
            cancel()
            single(target)
        } else if (first != null) {
            toggle()
        } else {
            firstCode = code
            deadline = time + 350
            val action = Runnable { pending = null; single(target) }
            pending = action
            postAt(action, deadline)
        }
    }

    fun cancel() {
        pending?.let(remove)
        pending = null
        secondDown = null
    }
}

/** Keep ownership of each navigation press until UP, even if the window closes in between. */
internal class ScoresOverlayKeys {
    private val held = mutableSetOf<Int>()

    fun route(code: Int, action: Int, repeat: Int, open: Boolean, deliver: () -> Unit): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK -> Unit
            else -> return false
        }
        val consumed = when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (repeat == 0) {
                    held.remove(code)
                    if (open) held.add(code)
                }
                code in held
            }
            KeyEvent.ACTION_UP -> held.remove(code)
            else -> false
        }
        if (consumed && open) deliver()
        return consumed
    }
}
