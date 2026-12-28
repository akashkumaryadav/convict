/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

/**
 * The screen agent's and crop-only vision's view of the protected-app list (FR-27, FR-38): the one
 * user-editable list in [com.skynet.jarvis.safety.ProtectedApps]. [check] stays swappable for tests.
 */
object ProtectedAppsHook {
    @Volatile var check: (String) -> Boolean = com.skynet.jarvis.safety.ProtectedApps::isProtected

    fun isProtected(pkg: String): Boolean = check(pkg)
}
