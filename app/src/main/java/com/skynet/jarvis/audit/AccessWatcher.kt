/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.audit

import android.app.AppOpsManager
import android.app.AsyncNotedAppOp
import android.app.SyncNotedAppOp
import android.content.Context
import java.util.concurrent.Executors

/**
 * Android's own data-access auditing (AppOpsManager.OnOpNotedCallback). The OS calls this for
 * every private-data access by this app (contacts, camera, mic, location, SMS, phone…), including
 * accesses made by libraries inside the app, so nothing can skip the access log.
 *
 * Flags as suspicious:
 *  • camera or microphone use while no Skynet feature is supposed to be using it
 *  • private-data access from code that isn't Skynet or a known, bundled library
 */
object AccessWatcher {
    private const val APP_PKG = "com.skynet.jarvis"
    private val KNOWN = listOf(
        "java.", "javax.", "jdk.", "sun.", "kotlin.", "kotlinx.", "android.", "androidx.", "com.android.",
        "dalvik.", "libcore.", "org.json.", "com.google.android.gms.", "com.google.mediapipe.",
        "com.google.common.", "com.google.protobuf.", "org.vosk.", "com.sun.jna.",
    )

    fun install(ctx: Context) {
        val ops = ctx.getSystemService(AppOpsManager::class.java) ?: return
        runCatching {
            ops.setOnOpNotedCallback(Executors.newSingleThreadExecutor(), object : AppOpsManager.OnOpNotedCallback() {
                override fun onNoted(op: SyncNotedAppOp) = sync(op.op, op.attributionTag)
                override fun onSelfNoted(op: SyncNotedAppOp) = sync(op.op, op.attributionTag)
                override fun onAsyncNoted(op: AsyncNotedAppOp) = async(op.op, op.message)
            })
        }
    }

    private fun sync(op: String, tag: String?) {
        // We're still on the thread that made the access, so the stack tells us who did it.
        val frames = Throwable().stackTrace.map { it.className to it.methodName }
            .filterNot { it.first.startsWith("$APP_PKG.audit.") }
        val mine = frames.firstOrNull { it.first.startsWith(APP_PKG) }
        val unknown = frames.firstOrNull { (cls, _) -> !cls.startsWith(APP_PKG) && KNOWN.none { cls.startsWith(it) } }
        val source = mine?.let { "${it.first.removePrefix("$APP_PKG.")}.${it.second}" }
        handle(op, source, unknown?.first, tag, dedupeMs = 30_000)
    }

    private fun async(op: String, message: String) = handle(op, null, null, message.take(120).ifBlank { null }, dedupeMs = 10 * 60_000)

    private fun handle(op: String, source: String?, unknownCode: String?, detail: String?, dedupeMs: Long) {
        val cat = categorize(op)
        val opName = op.removePrefix("android:")
        when {
            unknownCode != null ->
                Audit.suspicious(cat, "$opName by unrecognised code", unknownCode, source)
            (cat == Category.CAMERA || cat == Category.MICROPHONE) && !Audit.isExpected(cat) ->
                Audit.suspicious(cat, "$opName while no Skynet feature was using it", detail, source)
            else -> Audit.record(cat, "OS: $opName", detail, source = source, dedupeMs = dedupeMs)
        }
    }

    fun categorize(op: String): Category {
        val o = op.lowercase()
        return when {
            "contacts" in o -> Category.CONTACTS
            "camera" in o -> Category.CAMERA
            "record_audio" in o || "hotword" in o -> Category.MICROPHONE
            "location" in o -> Category.LOCATION
            "sms" in o || "mms" in o || "wap_push" in o || "cell_broadcast" in o -> Category.SMS
            "call" in o || "phone" in o || "voicemail" in o || "sip" in o -> Category.PHONE
            "notification" in o -> Category.NOTIFICATIONS
            else -> Category.OTHER
        }
    }
}
