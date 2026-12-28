/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FR-43: the app-wide [PowerLedger], kept for 24 h across restarts in `files/power_ledger.txt`.
 *
 * Zero idle cost: nothing is scheduled. A save happens on the back of a change that is at least
 * [SAVE_EVERY_MS] after the last save (one small file write on a background thread), and when the app
 * goes to the background ([flush]). Installed as [Resources]' observer, so every mic, camera, model,
 * poller and overlay hold is accounted without per-feature calls.
 */
object Power {
    @Volatile var ledger: PowerLedger = PowerLedger()
        private set

    private const val FILE = "power_ledger.txt"
    private const val SAVE_EVERY_MS = 5 * 60_000L
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "power-ledger").apply { isDaemon = true } }
    private val pending = AtomicBoolean(false)
    @Volatile private var lastSave = 0L
    @Volatile private var file: File? = null

    fun init(ctx: Context) {
        val f = File(ctx.filesDir, FILE)
        file = f
        ledger = runCatching { PowerLedger.decode(f.readText()) }.getOrElse { PowerLedger() }
        lastSave = SystemClock.elapsedRealtime()
        ledger.onChange = ::maybeSave
        Resources.observer = ledger
    }

    fun count(feature: PowerFeature, n: Int = 1) = ledger.count(feature, n)
    fun span(feature: PowerFeature, ms: Long) = ledger.span(feature, ms)

    /** Save now (the app went to the background / the kill switch). */
    fun flush() = save()

    private fun maybeSave() {
        if (SystemClock.elapsedRealtime() - lastSave >= SAVE_EVERY_MS) save()
    }

    private fun save() {
        val f = file ?: return
        if (!pending.compareAndSet(false, true)) return
        lastSave = SystemClock.elapsedRealtime()
        io.execute {
            pending.set(false)
            runCatching {
                val tmp = File(f.parentFile, "$FILE.tmp")
                tmp.writeText(ledger.encode())
                tmp.renameTo(f)
            }.onFailure { DebugLog.log("POWER", "ledger save failed: ${it.message}") }
        }
    }
}
