/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import com.skynet.jarvis.gestures.SeqSynth.FIST
import com.skynet.jarvis.gestures.SeqSynth.POINT
import com.skynet.jarvis.gestures.SeqSynth.VSIGN
import com.skynet.jarvis.gestures.SeqSynth.hand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class AirPointerTest {
    private val w = 1440; private val h = 3120
    private val events = mutableListOf<AirEvent>()
    private val air = AirPointer(PointerMapper(w, h, mirrored = false, rotationDeg = 0)) { events += it }
    private val rnd = Random(7)
    private var t = 0L

    /** Feed [n] frames (30 fps) of [f] at u = 0..1. */
    private fun feed(n: Int, f: (Float) -> List<P>?) {
        for (i in 0 until n) { air.onFrame(f(if (n == 1) 1f else i / (n - 1f)), t); t += 33 }
    }

    private fun point(wrist: P = P(0.5f, 0.7f), pinch: Float = 0f) = hand(POINT, wrist, thumb = 0.3f, pinch = pinch, noise = 0.0015f, rnd = rnd)

    private inline fun <reified T : AirEvent> only() = events.filterIsInstance<T>()

    @Test fun pointingMovesThePointer() {
        feed(10) { point(P(0.45f, 0.7f)) }
        val x0 = air.x
        feed(15) { u -> point(P(0.45f + 0.15f * u, 0.7f)) }
        feed(10) { point(P(0.6f, 0.7f)) }
        assertTrue(air.visible)
        assertTrue("moved right: $x0 → ${air.x}", air.x > x0 + 0.1f * w)
        assertTrue(events.isEmpty())
    }

    @Test fun stillHandIsQuiet() {
        feed(60) { point() }
        assertTrue(events.isEmpty())
    }

    @Test fun pinchIsATapWherePointerWas() {
        feed(15) { point() }
        val (px, py) = air.x to air.y
        feed(6) { point(pinch = 1f) }   // ~200 ms
        feed(5) { point() }
        val taps = only<AirEvent.Tap>()
        assertEquals(1, taps.size)
        assertEquals(px, taps[0].x, 4f); assertEquals(py, taps[0].y, 4f)
        assertTrue(only<AirEvent.LongPress>().isEmpty() && only<AirEvent.DragStart>().isEmpty())
    }

    @Test fun pinchHoldIsALongPress() {
        feed(15) { point() }
        feed(18) { point(pinch = 1f) }  // ~600 ms
        feed(5) { point() }
        assertEquals(1, only<AirEvent.LongPress>().size)
        assertTrue(only<AirEvent.Tap>().isEmpty())
    }

    @Test fun pinchAndMoveIsADrag() {
        feed(15) { point() }
        feed(3) { point(pinch = 1f) }
        feed(12) { u -> point(P(0.5f, 0.7f - 0.12f * u), pinch = 1f) }
        feed(5) { point(P(0.5f, 0.58f)) }
        val start = only<AirEvent.DragStart>()
        assertEquals(1, start.size)
        assertTrue(only<AirEvent.DragMove>().size >= 3)
        val end = only<AirEvent.DragEnd>()
        assertEquals(1, end.size)
        assertTrue("dragged up", end[0].y < start[0].y - 0.05f * h)
        assertTrue(only<AirEvent.Tap>().isEmpty() && only<AirEvent.LongPress>().isEmpty())
        // Short hold before moving: a plain drag, not a long-press-drag.
        assertTrue(!start[0].afterHold)
    }

    @Test fun holdThenMoveIsALongPressDrag() {
        feed(15) { point() }
        feed(15) { point(pinch = 1f) } // 500 ms still
        feed(10) { u -> point(P(0.5f - 0.1f * u, 0.7f), pinch = 1f) }
        feed(3) { point(P(0.4f, 0.7f)) }
        assertTrue(only<AirEvent.DragStart>().single().afterHold)
        assertTrue(only<AirEvent.LongPress>().isEmpty())
    }

    @Test fun twoFingersUpAndDownScroll() {
        feed(8) { hand(VSIGN, P(0.5f, 0.75f), thumb = 0f, noise = 0.0015f, rnd = rnd) }
        feed(12) { u -> hand(VSIGN, P(0.5f, 0.75f - 0.25f * u), thumb = 0f, noise = 0.0015f, rnd = rnd) }
        val up = only<AirEvent.Scroll>()
        assertTrue("scrolled: $up", up.isNotEmpty() && up.all { it.dir == Dir.UP })
        events.clear()
        feed(12) { u -> hand(VSIGN, P(0.5f, 0.5f + 0.25f * u), thumb = 0f, noise = 0.0015f, rnd = rnd) }
        val down = only<AirEvent.Scroll>()
        assertTrue("scrolled: $down", down.isNotEmpty() && down.all { it.dir == Dir.DOWN })
        assertTrue(only<AirEvent.Tap>().isEmpty())
    }

    @Test fun fistExits() {
        feed(10) { point() }
        feed(15) { hand(FIST, P(0.5f, 0.7f), thumb = 0f, noise = 0.0015f, rnd = rnd) }
        assertEquals(1, only<AirEvent.Exit>().size)
        assertTrue(only<AirEvent.Tap>().isEmpty())
    }

    @Test fun handGoneForAWhileExits() {
        feed(10) { point() }
        feed(20) { null }
        assertTrue(only<AirEvent.Exit>().isEmpty()) // a brief dropout is fine
        assertTrue(!air.visible)
        feed(100) { null }
        assertEquals(1, only<AirEvent.Exit>().size)
    }

    @Test fun pointerFeedsThePredictor() {
        feed(5) { point() }
        assertTrue(air.predictor.at(t - 33)) // at the last sample's time
        assertEquals(air.x, air.predictor.x, 1f)
    }

    @Test fun airCursorIsOptInInTheGestureMap() {
        assertTrue(GestureMapping.DEFAULTS.values.none { it.type == TargetType.AIR_CURSOR })
        val t = GestureTarget.of(TargetType.AIR_CURSOR)
        assertEquals(t, GestureTarget.decode(t.encode()))
        val m = GestureMapping().with(null, GestureKind.POINT, t)
        assertEquals(t, GestureMapping.fromJson(m.toJson()).resolve(GestureKind.POINT, null).target)
    }
}
