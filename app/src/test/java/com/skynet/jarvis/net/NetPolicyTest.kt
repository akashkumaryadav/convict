/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetPolicyTest {
    @Test fun allowsModelHostsAndTheirCdns() {
        listOf(
            "huggingface.co", "cdn-lfs.huggingface.co", "cdn-lfs-us-1.huggingface.co",
            "cdn-lfs.hf.co", "cas-bridge.xethub.hf.co", "alphacephei.com", "storage.googleapis.com",
        ).forEach { assertTrue(it, NetPolicy.isAllowed(it)) }
    }

    @Test fun blocksEverythingElse() {
        listOf(
            "google.com", "evil-huggingface.co", "huggingface.co.evil.com", "hf.co.attacker.net",
            "api.openai.com", "graph.facebook.com", "googleapis.com", "firebase.googleapis.com",
        ).forEach { assertFalse(it, NetPolicy.isAllowed(it)) }
    }

    @Test fun allowsGitHubReleaseDownloadsButNotTheRestOfGitHub() {
        listOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
            .forEach { assertTrue(it, NetPolicy.isAllowed(it)) }
        listOf("api.github.com", "gist.github.com", "raw.githubusercontent.com", "evil.github.com", "github.com.evil.net")
            .forEach { assertFalse(it, NetPolicy.isAllowed(it)) }
        assertFalse(NetPolicy.sendsToken("github.com"))
    }

    @Test fun tokenOnlyGoesToHuggingFaceItself() {
        assertTrue(NetPolicy.sendsToken("huggingface.co"))
        assertFalse(NetPolicy.sendsToken("cdn-lfs.hf.co"))
        assertFalse(NetPolicy.sendsToken("cas-bridge.xethub.hf.co"))
        assertFalse(NetPolicy.sendsToken("alphacephei.com"))
    }

    @Test fun redactsSignedQueryStrings() {
        assertEquals(
            "https://cdn-lfs.hf.co/repos/ab/cd/file?…",
            NetPolicy.redact("https://cdn-lfs.hf.co/repos/ab/cd/file?X-Amz-Signature=secret&Expires=1"),
        )
        assertEquals("https://alphacephei.com/a.zip", NetPolicy.redact("https://alphacephei.com/a.zip"))
    }
}
