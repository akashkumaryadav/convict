/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandTrackerRotationTest {
    // Real S25 Ultra front-camera frame (rotation 270°) of an upright open palm: in the raw sensor
    // frame the fingers point sideways (toward smaller x). After rotation they must point up.
    @Test fun s25FrontCameraUprightPalm() {
        val wrist = HandTracker.upright(0.174f, 0.284f, 0f, 270)
        val middleTip = HandTracker.upright(0.5f, 0.288f, 0f, 270)
        assertTrue("fingertip above wrist", middleTip.y < wrist.y)
        assertEquals(0.284f, wrist.x, 1e-4f); assertEquals(0.826f, wrist.y, 1e-4f)
    }

    @Test fun zeroRotationIsIdentity() {
        val p = HandTracker.upright(0.3f, 0.7f, 0.1f, 0)
        assertEquals(0.3f, p.x, 0f); assertEquals(0.7f, p.y, 0f)
    }

    @Test fun fullTurnComposes() {
        var p = P(0.2f, 0.9f, 0f)
        repeat(4) { p = HandTracker.upright(p.x, p.y, p.z, 90) }
        assertEquals(0.2f, p.x, 1e-5f); assertEquals(0.9f, p.y, 1e-5f)
    }
}
