/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.skynet.jarvis.core.DebugLog
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * FR-41: your voiceprint, on this phone only. An app-private file (no backup: backups and device
 * transfer are disabled app-wide) encrypted with AES-256-GCM under a key that lives in the Android
 * Keystore and can't be exported. Deleting the voiceprint deletes the key too.
 */
class VoicePrintStore(ctx: Context) {
    private val file = File(ctx.filesDir, "voiceid/voiceprint.bin")

    val exists: Boolean get() = file.isFile

    fun save(print: VoicePrint) {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key(create = true)); updateAAD(AAD) }
        val sealed = c.doFinal(print.encode())
        val iv = c.iv
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "voiceprint.tmp")
        tmp.writeBytes(byteArrayOf(iv.size.toByte()) + iv + sealed)
        if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
    }

    /** Null if there's none, or it can't be read (key gone after a restore, corrupt file). */
    fun load(): VoicePrint? {
        if (!file.isFile) return null
        return runCatching {
            val all = file.readBytes()
            val n = all[0].toInt()
            val c = Cipher.getInstance(TRANSFORM).apply {
                init(Cipher.DECRYPT_MODE, key(create = false) ?: return null, GCMParameterSpec(128, all, 1, n))
                updateAAD(AAD)
            }
            VoicePrint.decode(c.doFinal(all, 1 + n, all.size - 1 - n))
        }.onFailure { DebugLog.log("VOICE", "voiceprint unreadable: ${it.javaClass.simpleName}") }.getOrNull()
    }

    fun delete() {
        file.delete()
        runCatching { keystore().deleteEntry(ALIAS) }
    }

    private fun keystore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (keystore().getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "skynet.voiceprint"
        const val TRANSFORM = "AES/GCM/NoPadding"
        val AAD = "skynet-voiceprint-v1".toByteArray()
    }
}
