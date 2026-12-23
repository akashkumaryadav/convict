/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.net

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Build-time guarantee behind the internet log: no code outside the `net` package may open a
 * network connection. If someone adds networking elsewhere, this test fails the build.
 */
class NetworkIsolationTest {
    private val forbidden = listOf(
        "openConnection(", "HttpURLConnection", "HttpsURLConnection", "java.net.Socket", "SocketChannel",
        "okhttp3", "HttpClient", "URL(", ".openStream(", "DownloadManager", "WebView", "Retrofit",
    )

    @Test fun onlyNetPackageTouchesTheNetwork() {
        val src = listOf("src/main/java", "app/src/main/java").map(::File).firstOrNull { it.isDirectory }
            ?: error("source dir not found from ${File(".").absolutePath}")
        val offenders = src.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && !it.path.contains("/jarvis/net/") }
            .flatMap { f ->
                f.readLines().mapIndexedNotNull { i, line ->
                    val code = line.substringBefore("//")
                    forbidden.firstOrNull { it in code }?.let { "${f.name}:${i + 1} uses $it" }
                }
            }
            .toList()
        assertTrue("Network code outside net/:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }
}
