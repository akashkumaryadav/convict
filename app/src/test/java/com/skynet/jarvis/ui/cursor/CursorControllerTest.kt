/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CursorControllerTest {
    private var scale = 1f
    private val c = CursorController(1440, 3120) { scale }

    @Test fun startsHiddenAndDetached() {
        assertEquals(CursorState.HIDDEN, c.state)
        assertFalse(c.attached); assertFalse(c.needsFrames); assertNull(c.nextWakeAt())
    }

    @Test fun fullCycle_moveLabelActRippleIdleHidden() {
        val travel = c.moveTo(300f, 400f, targetPx = 120f, label = "Tapping “Search”", kind = ActKind.TAP, now = 1_000)
        assertTrue("Fitts timing $travel", travel in Fitts.MIN_MS..Fitts.MAX_MS)
        assertEquals(CursorState.MOVING, c.state)
        assertTrue(c.attached); assertTrue(c.needsFrames)
        val (sx, sy) = c.x to c.y
        c.frame(1_000 + travel / 2)
        assertTrue("on the way", c.y < sy && c.y > 400f)
        assertTrue(c.x != sx || sx == 300f)
        c.frame(1_000 + travel)
        assertEquals(CursorState.LABEL, c.state)
        assertEquals(300f, c.x, 0f); assertEquals(400f, c.y, 0f)
        assertEquals("Tapping “Search”", c.label)
        c.act(1_000 + travel)
        assertEquals(CursorState.ACTING, c.state)
        c.done(ok = true, now = 1_000 + travel + 10)
        assertEquals(CursorState.RIPPLE, c.state)
        assertTrue(c.needsFrames)
        val t = 1_000 + travel + 10 + CursorController.RIPPLE_MS
        c.frame(t)
        assertEquals(CursorState.IDLE, c.state)
        // Idle holds no animator: one wake-up later, nothing per frame.
        assertFalse(c.needsFrames)
        assertEquals(t + CursorController.IDLE_HIDE_MS, c.nextWakeAt())
        c.frame(t + CursorController.IDLE_HIDE_MS)
        assertEquals(CursorState.HIDING, c.state)
        assertTrue(c.needsFrames)
        c.frame(t + CursorController.IDLE_HIDE_MS + CursorController.HIDE_MS)
        assertEquals(CursorState.HIDDEN, c.state)
        assertFalse(c.attached); assertFalse(c.needsFrames); assertNull(c.nextWakeAt())
    }

    @Test fun appearsFromTheBottomAndFadesIn() {
        c.moveTo(700f, 500f, 100f, "x", ActKind.TAP, 0)
        assertTrue(c.y > 3120 * 0.7f)
        assertTrue(c.alpha < 0.2f)
        c.frame(Fitts.MAX_MS)
        assertEquals(1f, c.alpha, 0f)
    }

    @Test fun nextTargetGlidesFromWhereItIs_andCancelsTheHide() {
        val d1 = c.moveTo(300f, 400f, 120f, "a", ActKind.TAP, 0)
        c.frame(d1); c.act(d1); c.done(true, d1)
        c.frame(d1 + CursorController.RIPPLE_MS)
        assertEquals(CursorState.IDLE, c.state)
        val t = d1 + CursorController.RIPPLE_MS + 500
        c.moveTo(900f, 2_000f, 120f, "b", ActKind.TYPE, t)
        assertEquals(CursorState.MOVING, c.state)
        assertEquals(300f, c.x, 0.5f); assertEquals(400f, c.y, 0.5f)
        assertEquals(1f, c.alpha, 0f)
        assertEquals(ActKind.TYPE, c.kind)
    }

    @Test fun hidingIsInterruptedByANewTarget() {
        val d = c.moveTo(300f, 400f, 120f, "a", ActKind.TAP, 0)
        c.frame(d); c.act(d); c.done(true, d)
        val idle = d + CursorController.RIPPLE_MS
        c.frame(idle); c.frame(idle + CursorController.IDLE_HIDE_MS)
        assertEquals(CursorState.HIDING, c.state)
        c.moveTo(500f, 500f, 120f, "b", ActKind.TAP, idle + CursorController.IDLE_HIDE_MS + 50)
        assertEquals(CursorState.MOVING, c.state)
        assertTrue(c.attached)
    }

    @Test fun animatorScaleZero_jumpsWithNoDelayAndNoAnimation() {
        scale = 0f
        assertEquals(0L, c.moveTo(300f, 400f, 120f, "a", ActKind.TAP, 0))
        assertEquals(CursorState.LABEL, c.state)
        assertEquals(300f, c.x, 0f); assertEquals(1f, c.alpha, 0f)
        assertFalse(c.needsFrames)
        c.act(0); c.done(true, 0)
        assertEquals(CursorState.IDLE, c.state)
        assertFalse(c.needsFrames)
        c.frame(CursorController.IDLE_HIDE_MS)
        assertEquals(CursorState.HIDDEN, c.state) // no hide animation either
    }

    @Test fun failedActIsMarked() {
        val d = c.moveTo(300f, 400f, 120f, "a", ActKind.TAP, 0)
        c.frame(d); c.act(d); c.done(false, d)
        assertTrue(c.failed)
    }

    @Test fun scrollLeavesATrailAlongTheSwipe() {
        val d = c.moveTo(720f, 2_000f, 600f, "Scrolling down", ActKind.SCROLL_DOWN, 0)
        c.frame(d); c.act(d); c.done(true, d)
        c.frame(d + CursorController.RIPPLE_MS / 2)
        assertTrue("finger moves up for 'scroll down'", c.y < 2_000f)
        assertTrue(c.trailCount >= 2)
    }

    @Test fun pinnedPointerFollowsAndNeverAutoHides() {
        c.pinned = true
        c.place(100f, 200f, 0)
        assertEquals(CursorState.IDLE, c.state)
        assertTrue(c.attached)
        assertNull(c.nextWakeAt())
        c.frame(60_000)
        assertEquals(CursorState.IDLE, c.state)
        c.place(110f, 210f, 60_016)
        assertEquals(110f, c.x, 0f)
        c.pinned = false
        assertEquals(60_016 + CursorController.IDLE_HIDE_MS, c.nextWakeAt())
    }

    @Test fun hideNowDetaches() {
        c.moveTo(300f, 400f, 120f, "a", ActKind.TAP, 0)
        c.hideNow()
        assertEquals(CursorState.HIDDEN, c.state); assertFalse(c.attached)
    }

    @Test fun frameIsAllocationFree() {
        // Unit tests compile against android.jar (no java.lang.management): reach the JVM's MXBean reflectively.
        val bean = runCatching { Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null) }.getOrNull() ?: return
        val getter = runCatching { Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType) }.getOrNull() ?: return
        val id = Thread.currentThread().id
        fun allocated() = getter.invoke(bean, id) as Long
        var t = 0L
        repeat(2_000) { // warm up
            c.moveTo((it % 1000).toFloat(), 500f, 100f, "a", ActKind.SCROLL_DOWN, t); c.frame(t + 100); c.act(t + 300); c.done(true, t + 300); c.frame(t + 400); t += 500
        }
        val before = allocated()
        repeat(10_000) {
            c.moveTo((it % 1000).toFloat(), 500f, 100f, "a", ActKind.SCROLL_DOWN, t); c.frame(t + 100); c.act(t + 300); c.done(true, t + 300); c.frame(t + 400); t += 500
        }
        val bytes = allocated() - before
        assertTrue("allocated $bytes bytes in 50k calls", bytes < 64_000)
    }
}
