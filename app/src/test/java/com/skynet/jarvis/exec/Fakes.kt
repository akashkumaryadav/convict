/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import kotlinx.coroutines.yield

/** Virtual time: sleeping just moves the clock (tests never wait for real). */
class FakeClock(var t: Long = 0) : Clock {
    val slept = mutableListOf<Long>()
    override fun now() = t
    override suspend fun sleep(ms: Long) { slept += ms; t += ms; yield() }
}

/** A phone whose state the test sets; [onRead] lets a value change "later" (after N reads). */
class FakeProbe : DeviceProbe {
    override var a11yOn = true
    override var locked = false
    var fg: String? = "com.android.launcher"
    var packages = mutableMapOf("youtube" to "com.google.android.youtube", "whatsapp" to "com.whatsapp", "amazon" to "in.amazon",
        "bhim" to "in.org.npci.upiapp")
    var vol: DeviceProbe.Volume? = DeviceProbe.Volume(5, 15)
    var text: String? = "Home"
    var hash: Int? = 1
    var focused: String? = null
    var denied = mutableSetOf<String>()
    var candidates = mutableMapOf<String, List<String>>()
    /** FR-30: the field typing would go into is a password / OTP / PIN field. */
    var secretTyping = false
    /** FR-30: tap targets that land on a password / OTP / PIN field. */
    var secretTaps = mutableSetOf<String>()
    var reads = 0
    var onRead: (FakeProbe, Int) -> Unit = { _, _ -> }

    private fun tick() { reads++; onRead(this, reads) }
    override fun foregroundPkg(): String? { tick(); return fg }
    override fun packageFor(app: String): String? = packages[app.lowercase()]
    override fun volume(): DeviceProbe.Volume? { tick(); return vol }
    override fun screenText(): String? { tick(); return text }
    override fun screenHash(): Int? { tick(); return hash }
    override fun focusedText(): String? { tick(); return focused }
    override fun hasPermission(permission: String) = permission !in denied
    override fun tapCandidates(target: String): List<String> = candidates[target] ?: emptyList()
    override fun typingIntoSecret(): Boolean = secretTyping
    override fun tapHitsSecret(target: String): Boolean = target in secretTaps
}
