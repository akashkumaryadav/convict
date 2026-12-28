/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.os.AppIndex
import com.skynet.jarvis.os.Resolved
import com.skynet.jarvis.os.Screen
import com.skynet.jarvis.os.ScreenMatcher

/** [DeviceProbe] on the phone: accessibility (screen), AudioManager (volume), KeyguardManager (lock). */
class AndroidProbe(private val ctx: Context) : DeviceProbe {
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val keyguard = ctx.getSystemService(KeyguardManager::class.java)

    override val a11yOn: Boolean get() = Screen.available
    override val locked: Boolean get() = keyguard?.isKeyguardLocked == true

    override fun foregroundPkg(): String? = runCatching {
        JarvisAccessibilityService.instance?.appRoot()?.packageName?.toString()
    }.getOrNull() ?: com.skynet.jarvis.safety.BankingMode.asideFor() // stepped aside: the service can't see, we know

    override fun packageFor(app: String): String? = runCatching {
        (AppIndex.get(ctx).resolve(app) as? Resolved.App)?.entry?.pkg
    }.getOrNull()

    override fun volume(): DeviceProbe.Volume? = audio?.let {
        DeviceProbe.Volume(it.getStreamVolume(AudioManager.STREAM_MUSIC), it.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
    }

    private fun capture(): Screen.Capture? = runCatching { Screen.capture() }.getOrNull()

    override fun screenText(): String? {
        // A window can be momentarily unreadable while an app switches: look twice before saying so.
        val c = capture() ?: run { Thread.sleep(120); capture() } ?: return null
        return c.snap.nodes.joinToString("\n") { n -> listOf(n.text, n.desc).filter { it.isNotBlank() }.joinToString(" ") }
    }

    override fun screenHash(): Int? = capture()?.snap?.let { s ->
        s.nodes.fold(s.pkg.hashCode()) { h, n -> 31 * h + (n.text + n.desc).hashCode() * 7 + n.t * 3 + n.l + if (n.selected) 1 else 0 }
    }

    override fun focusedText(): String? = capture()?.snap?.let { ScreenMatcher.typingTarget(it)?.text }

    override fun hasPermission(permission: String): Boolean =
        ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun typingIntoSecret(): Boolean = capture()?.snap?.let { ScreenMatcher.typingTarget(it)?.secret } == true

    override fun tapHitsSecret(target: String): Boolean = capture()?.snap?.let { ScreenMatcher.find(it, target)?.secret } == true

    override fun tapCandidates(target: String): List<String> =
        capture()?.snap?.let { s -> ScreenMatcher.findAll(s, target).map { it.label.ifBlank { it.viewId } } } ?: emptyList()
}

/** [LedgerStore] in SharedPreferences (small: ids and step numbers only, no content). */
class PrefsLedgerStore(ctx: Context) : LedgerStore {
    private val sp = ctx.getSharedPreferences("exec_ledger", Context.MODE_PRIVATE)
    override fun load(): String? = sp.getString(KEY, null)
    override fun save(data: String) = sp.edit().putString(KEY, data).apply()

    private companion object { const val KEY = "entries" }
}
