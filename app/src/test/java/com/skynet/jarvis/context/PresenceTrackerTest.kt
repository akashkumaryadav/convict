/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

import com.skynet.jarvis.context.PresenceTracker.Change
import com.skynet.jarvis.context.PresenceTracker.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceTrackerTest {
    @Test fun wifiLostThenWalkingIsLeaving() {
        val t = PresenceTracker()
        assertNull(t.onHomeWifi(true, 0))
        assertNull(t.onHomeWifi(false, 1_000))
        assertTrue(t.wantsMotion)
        assertEquals(Change.LEFT_HOME, t.onMotion(60_000))
        assertEquals(State.AWAY, t.state)
        assertEquals(Change.ARRIVED_HOME, t.onHomeWifi(true, 3_600_000))
    }

    @Test fun wifiBlipWithoutMotionIsNotLeavingOrArriving() {
        val t = PresenceTracker()
        t.onHomeWifi(true, 0)
        t.onHomeWifi(false, 1_000)
        assertNull(t.onHomeWifi(true, 20_000))
        assertEquals(State.AT_HOME, t.state)
    }

    @Test fun leavingExpiresQuietly() {
        val t = PresenceTracker(leaveWindowMs = 10_000)
        t.onHomeWifi(true, 0); t.onHomeWifi(false, 0)
        assertNull(t.onMotion(20_000))
        assertEquals(State.AWAY, t.state)
    }

    @Test fun carConnectMeansTrip() {
        val t = PresenceTracker()
        t.onHomeWifi(true, 0)
        assertEquals(Change.LEFT_HOME, t.onCar(true, homeWifiConnected = true, now = 1))
        assertNull(t.onCar(true, true, 2))
        // got out in the driveway and went back in, Wi-Fi never dropped
        assertEquals(Change.ARRIVED_HOME, t.onCar(false, homeWifiConnected = true, now = 3))
    }

    @Test fun startingAwayIsQuiet() {
        val t = PresenceTracker()
        assertNull(t.onHomeWifi(false, 0))
        assertEquals(State.AWAY, t.state)
        assertNull(t.onMotion(1))
    }
}
