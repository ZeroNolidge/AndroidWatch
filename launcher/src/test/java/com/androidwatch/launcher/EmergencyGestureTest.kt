package com.androidwatch.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmergencyGestureTest {
    /** Plays touches: each is (press length ms, pause after ms). Returns the first action triggered. */
    private fun play(vararg touches: Pair<Long, Long>, moved: Boolean = false): Emergency.Action? {
        val d = EmergencyGestureDetector()
        var t = 1_000L
        for ((len, gap) in touches) {
            d.onTouch(t, t + len, moved)?.let { return it }
            t += len + gap
        }
        return null
    }
    private val tap = 120L
    private val hold = 800L

    @Test fun fiveQuickTapsCall() = assertEquals(Emergency.Action.CALL, play(*Array(5) { tap to 250L }))

    @Test fun fourTapsDoNothing() = assertNull(play(*Array(4) { tap to 250L }))

    @Test fun fiveSlowTapsDoNothing() = assertNull(play(*Array(5) { tap to 900L }))  // spread over >3 s

    @Test fun tapHoldTapHoldTapTexts() =
        assertEquals(Emergency.Action.TEXT, play(tap to 300L, hold to 300L, tap to 300L, hold to 300L, tap to 300L))

    @Test fun patternWithLongPauseResets() =
        assertNull(play(tap to 300L, hold to 300L, tap to 2_500L, hold to 300L, tap to 300L))

    @Test fun swipesNeverCount() = assertNull(play(*Array(6) { tap to 200L }, moved = true))

    @Test fun holdsAloneDoNothing() = assertNull(play(*Array(6) { hold to 300L }))

    @Test fun mediumPressBreaksThePattern() =
        // 450 ms is neither a tap nor a hold: the pattern must start over.
        assertNull(play(tap to 300L, 450L to 300L, tap to 300L, hold to 300L, tap to 300L))

    @Test fun patternTextsEvenAfterEarlierTaps() =
        assertEquals(Emergency.Action.TEXT, play(tap to 300L, tap to 300L, hold to 300L, tap to 300L, hold to 300L, tap to 300L))
}
