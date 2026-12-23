/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

/**
 * Leaving / arriving home from cheap signals:
 *  - leaving  = home Wi-Fi lost AND then real movement (significant-motion sensor) within
 *               [leaveWindowMs], or a car's Bluetooth connects while at / just leaving home.
 *  - arriving = home Wi-Fi connects after being away.
 * A Wi-Fi blip at home (router reboot, phone on the desk) never counts as leaving: no movement.
 *
 * Pure state machine — unit-tested in PresenceTrackerTest.
 */
class PresenceTracker(private val leaveWindowMs: Long = 30 * 60_000L) {
    enum class State { UNKNOWN, AT_HOME, LEAVING, AWAY }
    enum class Change { LEFT_HOME, ARRIVED_HOME }

    var state = State.UNKNOWN
        private set
    private var leavingSince = 0L

    /** True while we want the significant-motion sensor armed. */
    val wantsMotion get() = state == State.LEAVING

    fun onHomeWifi(connected: Boolean, now: Long): Change? {
        expire(now)
        return if (connected) {
            val prev = state
            state = State.AT_HOME
            if (prev == State.AWAY) Change.ARRIVED_HOME else null
        } else when (state) {
            State.AT_HOME -> { state = State.LEAVING; leavingSince = now; null }
            State.UNKNOWN -> { state = State.AWAY; null }
            else -> null
        }
    }

    fun onMotion(now: Long): Change? {
        expire(now)
        return if (state == State.LEAVING) { state = State.AWAY; Change.LEFT_HOME } else null
    }

    /** Car Bluetooth audio connected / disconnected. */
    fun onCar(connected: Boolean, homeWifiConnected: Boolean, now: Long): Change? {
        expire(now)
        return if (connected) {
            if (state != State.AWAY) { state = State.AWAY; Change.LEFT_HOME } else null // home not learned yet: a car still means a trip
        } else if (homeWifiConnected && state == State.AWAY) {
            state = State.AT_HOME; Change.ARRIVED_HOME // sat in the car in the driveway, then went back in
        } else null
    }

    /** A LEAVING that never saw movement just becomes AWAY quietly (Wi-Fi turned off at home, router down). */
    fun expire(now: Long) {
        if (state == State.LEAVING && now - leavingSince > leaveWindowMs) state = State.AWAY
    }

    fun leavingDeadline(): Long? = if (state == State.LEAVING) leavingSince + leaveWindowMs else null
}
