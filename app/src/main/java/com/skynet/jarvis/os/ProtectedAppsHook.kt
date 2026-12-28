/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

/**
 * HOOK (WS3 → WS1): the screen agent and crop-only vision never act inside a protected app (FR-27, FR-38).
 * WS1 owns the real, user-editable list in `safety/ProtectedApps`; at merge, point [check] at
 * `ProtectedApps::isProtected` (or replace this object with it). Until then: BHIM, the plan's default.
 */
object ProtectedAppsHook {
    @Volatile var check: (String) -> Boolean = { it in DEFAULT }

    fun isProtected(pkg: String): Boolean = check(pkg)

    private val DEFAULT = setOf("in.org.npci.upiapp")
}
