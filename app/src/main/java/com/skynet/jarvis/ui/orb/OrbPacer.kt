/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.orb

import com.skynet.jarvis.ui.neo.Tokens

/**
 * How often the orb redraws — the battery rule for the one continuously animated thing in the app.
 *
 *  - STOP when it can't be seen (screen off, app in the background, Home not showing, scrolled away) or
 *    when motion is off (Remove animations / reduce motion): one still frame, no callbacks at all.
 *  - FULL (every vsync) only while something is moving: a morph, the burst, a drag or fling, the voice pulse.
 *  - IDLE (every other vsync, ~30 fps on a 60 Hz panel; ~40 fps at 120 Hz panels' half rate) for the slow
 *    spin, and only for [Tokens.Motion.ORB_IDLE_SLEEP_MS] after the last touch or state change.
 *  - Battery saver: never FULL for the idle spin, and no idle spin at all.
 */
object OrbPacer {
    enum class Rate { STOP, IDLE, FULL }

    data class Input(
        val visible: Boolean,
        val motion: Boolean,
        val powerSave: Boolean,
        val settled: Boolean,
        val touching: Boolean,
        val spinning: Boolean,
        val voice: Boolean,
        val msSinceWake: Long,
    )

    fun rate(i: Input): Rate = when {
        !i.visible || !i.motion -> Rate.STOP
        !i.settled || i.touching || i.spinning || i.voice -> Rate.FULL
        i.powerSave -> Rate.STOP
        i.msSinceWake < Tokens.Motion.ORB_IDLE_SLEEP_MS -> Rate.IDLE
        else -> Rate.STOP
    }
}
