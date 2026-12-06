package dev.veil.launcher.data

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class ScoresShortcutTest {
    private var now = 0L
    private val timers = mutableMapOf<Runnable, Long>()
    private val actions = mutableListOf<String>()
    private val presses = ScoresShortcut(
        { task, at -> timers[task] = at }, { timers.remove(it) }, { actions.add(it) }, { actions.add("scores") },
    )
    private fun advance(ms: Long) {
        now += ms
        timers.filterValues { it <= now }.keys.forEach { timers.remove(it); it.run() }
    }
    private fun down(enabled: Boolean = true) = presses.down(900, now, enabled)
    private fun up(enabled: Boolean = true) = presses.up(900, now, "player", enabled, canceled = false)

    @Test fun singleWaitsAndDisabledSingleIsImmediate() {
        down(); up()
        advance(349)
        assertTrue(actions.isEmpty())
        advance(1)
        assertEquals(listOf("player"), actions)
        down(false); up(false)
        assertEquals(listOf("player", "player"), actions)
        assertTrue(timers.isEmpty())
    }

    @Test fun secondDownInsideWindowCancelsSingleEvenWhenReleaseIsLater() {
        down(); up()
        advance(340); down()
        advance(90); up()
        advance(400)
        assertEquals(listOf("scores"), actions)
    }

    @Test fun twoSeparatePressesAndACancelledSecondTapKeepTheSingleAction() {
        down(); up(); advance(351)
        down(); up(); advance(350)
        assertEquals(listOf("player", "player"), actions)

        down(); up(); advance(300); down()
        presses.up(900, now, "player", enabled = true, canceled = true)
        advance(350)
        assertEquals(listOf("player", "player", "player"), actions)
    }

    @Test fun cancelDiscardsAnOutstandingPress() {
        down(); up(); presses.cancel(); advance(400)
        assertTrue(actions.isEmpty())
    }

    @Test fun overlayOwnsNavigationThroughReleaseAndPassesPlayerControls() {
        val keys = ScoresOverlayKeys()
        var open = true
        val forwarded = mutableListOf<Int>()
        for (code in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            assertTrue(keys.route(code, KeyEvent.ACTION_DOWN, 0, open) { forwarded.add(code) })
            assertTrue(keys.route(code, KeyEvent.ACTION_UP, 0, open) { forwarded.add(code) })
        }
        for (code in listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)) {
            assertFalse(keys.route(code, KeyEvent.ACTION_DOWN, 0, open) { fail() })
            assertFalse(keys.route(code, KeyEvent.ACTION_UP, 0, open) { fail() })
        }
        assertEquals(14, forwarded.size)
        assertTrue(keys.route(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0, open) {})
        assertTrue(keys.route(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, 0, open) { open = false })
        assertFalse(open)
        assertTrue(keys.route(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN, 0, true) {})
        assertTrue(keys.route(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP, 0, false) { fail() })
        assertFalse(keys.route(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN, 0, false) { fail() })
    }
}
