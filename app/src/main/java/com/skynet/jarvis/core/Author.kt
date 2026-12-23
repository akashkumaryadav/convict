/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.content.Context
import android.content.pm.PackageManager
import com.skynet.jarvis.BuildConfig
import java.security.MessageDigest

/**
 * Authorship and build identity. Shown in Setup → About and on Home.
 * Stays on the phone: it is never sent in network requests (the downloader uses a generic name).
 */
object Author {
    const val NAME = BuildConfig.AUTHOR
    const val COPYRIGHT = BuildConfig.COPYRIGHT
    const val SOURCE = "github.com/akashkumaryadav/convict"

    /** SHA-256 of the certificate that signs the official APKs. A copy signed by anyone else won't match. */
    private val OFFICIAL_SIGNERS = setOf(
        "80fbee6f352bbcbf4c054666996ccec30ddfab1a0825e7b35fdc23525365140b",
    )

    fun signerSha256(ctx: Context): String? = runCatching {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val cert = info.signingInfo?.apkContentsSigners?.firstOrNull() ?: return null
        MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    fun isOfficialBuild(ctx: Context): Boolean = signerSha256(ctx) in OFFICIAL_SIGNERS

    /** "80:FB:EE:6F … 14:0B" */
    fun shortFingerprint(sha: String?): String =
        sha?.uppercase()?.chunked(2)?.let { it.take(4).joinToString(":") + " … " + it.takeLast(2).joinToString(":") } ?: "unknown"
}
