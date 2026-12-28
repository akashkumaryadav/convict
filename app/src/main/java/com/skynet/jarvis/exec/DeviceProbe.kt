/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import kotlinx.coroutines.delay

/**
 * Port: what the execution core may observe on the phone (FR-02, FR-03). The Android adapter is
 * [AndroidProbe]; tests use a fake. Calls are cheap (a few ms) and never throw.
 */
interface DeviceProbe {
    /** Skynet's accessibility service is running (it can read and drive the screen). */
    val a11yOn: Boolean
    val locked: Boolean
    /** Package of the app window in front, or null if unknown. */
    fun foregroundPkg(): String?
    /** Installed package for a spoken app name ("YouTube" → com.google.android.youtube), or null. */
    fun packageFor(app: String): String?
    /** Media (STREAM_MUSIC) volume. */
    fun volume(): Volume?
    /** All visible text, one element per line; null when the screen can't be read. */
    fun screenText(): String?
    /** Changes whenever what is on screen changes. */
    fun screenHash(): Int?
    /** Text of the focused (or first) editable field. */
    fun focusedText(): String?
    fun hasPermission(permission: String): Boolean
    /** Labels of the on-screen elements that match [target] about equally well (FR-14). */
    fun tapCandidates(target: String): List<String>
    /** FR-30: the field typing would go into is a password / OTP / PIN field. */
    fun typingIntoSecret(): Boolean = false
    /** FR-30: the element [target] would tap is a password / OTP / PIN field. */
    fun tapHitsSecret(target: String): Boolean = false

    data class Volume(val level: Int, val max: Int)
}

/** Time for polling; virtual in tests. */
interface Clock {
    fun now(): Long
    suspend fun sleep(ms: Long)

    object System : Clock {
        override fun now(): Long = java.lang.System.nanoTime() / 1_000_000
        override suspend fun sleep(ms: Long) = delay(ms)
    }
}
