/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.net

import android.util.Log
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * THE ONLY place in Skynet that touches the network (enforced by NetworkIsolationTest).
 *  • only with your consent for this exact purpose ([NetConsent]) — checked on every hop
 *  • HTTPS only, allowlisted hosts only — checked on every redirect hop
 *  • every hop is written to the internet log, including blocked and failed attempts
 *  • resumable downloads (HTTP Range) so a 4 GB model survives a dropped connection
 */
class Net(private val log: NetLogDao) {

    class Blocked(host: String) : IOException("Blocked: $host is not on Skynet's allowlist")

    suspend fun download(
        url: String,
        dest: File,
        purpose: String,
        bearerToken: String? = null,
        onProgress: (done: Long, total: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        var current = URL(url)
        var hops = 0
        while (true) {
            val host = current.host.orEmpty()
            val started = System.currentTimeMillis()
            if (!NetConsent.isGranted(purpose)) {
                record("GET", current, host, purpose, 0, 0, 0, started, "BLOCKED: no consent")
                Audit.blocked(Category.NETWORK, "Request without your consent", "$host · $purpose")
                throw IOException("Not allowed — tap Download and approve to go online")
            }
            if (current.protocol != "https") {
                record("GET", current, host, purpose, 0, 0, 0, started, "BLOCKED: not HTTPS")
                Audit.blocked(Category.NETWORK, "Non-HTTPS request", host)
                throw IOException("Only HTTPS is allowed")
            }
            if (!NetPolicy.isAllowed(host)) {
                record("GET", current, host, purpose, 0, 0, 0, started, "BLOCKED: host not on allowlist")
                Audit.blocked(Category.NETWORK, "Request to a host not on the allowlist", host)
                throw Blocked(host)
            }

            val resumeFrom = if (dest.exists()) dest.length() else 0L
            val headers = buildMap {
                put("User-Agent", "Skynet-ModelDownloader/1")
                if (bearerToken != null && NetPolicy.sendsToken(host)) put("Authorization", "Bearer $bearerToken")
                if (resumeFrom > 0) put("Range", "bytes=$resumeFrom-")
            }
            val bytesOut = (current.toString().length + 16 + headers.entries.sumOf { it.key.length + it.value.length + 4 }).toLong()

            val conn = (current.openConnection() as HttpsURLConnection).apply {
                instanceFollowRedirects = false // we follow manually so every hop is checked + logged
                connectTimeout = 20_000
                readTimeout = 60_000
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            var bodyBytes = 0L
            var status = -1
            try {
                status = conn.responseCode
                when {
                    status in 300..399 -> {
                        val next = URL(current, conn.getHeaderField("Location") ?: throw IOException("Redirect without Location"))
                        record("GET", current, host, purpose, status, 0, bytesOut, started, "redirect → ${next.host}")
                        current = next
                        if (++hops > 8) throw IOException("Too many redirects")
                        continue
                    }
                    status == 416 && resumeFrom > 0 -> { // range not satisfiable = we already have it all
                        record("GET", current, host, purpose, status, 0, bytesOut, started, "already complete")
                        onProgress(resumeFrom, resumeFrom)
                        return@withContext
                    }
                    status == 401 || status == 403 -> {
                        record("GET", current, host, purpose, status, 0, bytesOut, started, "refused")
                        throw IOException(
                            if (host.endsWith("huggingface.co")) "Hugging Face refused ($status). Open the model page, accept " +
                                "Google's Gemma license, and check your access token."
                            else "Server refused ($status)"
                        )
                    }
                    status !in 200..299 -> {
                        record("GET", current, host, purpose, status, 0, bytesOut, started, "HTTP error")
                        throw IOException("HTTP $status from $host")
                    }
                }

                val append = status == 206
                val length = conn.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                val total = if (length < 0) -1L else if (append) length + resumeFrom else length
                var done = if (append) resumeFrom else 0L
                var lastUi = 0L
                FileOutputStream(dest, append).use { out ->
                    conn.inputStream.use { input ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            ensureActive() // cancel button
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            bodyBytes += n
                            val now = System.currentTimeMillis()
                            if (now - lastUi > 300) { onProgress(done, total); lastUi = now }
                        }
                    }
                }
                onProgress(done, total)
                record("GET", current, host, purpose, status, bodyBytes, bytesOut, started,
                    if (append) "resumed from ${resumeFrom / 1_048_576} MB" else null)
                return@withContext
            } catch (e: Exception) {
                if (status == -1 || status in 200..299) {
                    // Failed before/while reading the body — log what we got (partial downloads resume next time).
                    record("GET", current, host, purpose, status, bodyBytes, bytesOut, started, "failed: ${e.message}")
                }
                Log.w("Skynet", "download failed", e)
                throw e
            } finally {
                conn.disconnect()
            }
        }
    }

    private suspend fun record(
        method: String, url: URL, host: String, purpose: String,
        status: Int, bytesIn: Long, bytesOut: Long, started: Long, note: String?,
    ) {
        DebugLog.log("NET", "$status $method $host ${note ?: ""}".trim())
        if (status != 0) Audit.record(Category.NETWORK, "$method $host → ${if (status < 0) "failed" else status}", purpose, dedupeMs = 0)
        log.insert(
            NetLogEntry(
                time = started, method = method, url = NetPolicy.redact(url.toString()), host = host,
                purpose = purpose, status = status, bytesIn = bytesIn, bytesOutApprox = bytesOut,
                durationMs = System.currentTimeMillis() - started, note = note,
            )
        )
    }
}
