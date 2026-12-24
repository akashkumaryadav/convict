/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import com.skynet.jarvis.exec.Risk
import com.skynet.jarvis.exec.Source
import com.skynet.jarvis.exec.TraceEvent
import com.skynet.jarvis.net.NetPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactTest {
    private fun hides(input: String, secret: String, token: String, names: List<String> = emptyList()) {
        val out = Redact.text(input, names)
        assertFalse("$input → $out still contains $secret", out.contains(secret))
        assertTrue("$input → $out lacks $token", out.contains(token))
    }

    @Test fun phoneNumbers() {
        hides("calling +91 98765 43210 now", "98765", Redact.PHONE)
        hides("number 9876543210", "9876543210", Redact.PHONE)
        hides("call 98765-43210", "43210", Redact.PHONE)
        hides("mom → Mummy · +919876543210", "9876543210", Redact.PHONE)
    }

    @Test fun timesDatesAndSmallNumbersStay() {
        listOf("2026-12-24 10:22:33.123", "at 07:30", "volume 8 of 15", "took 1234 ms", "step 3/5", "API 35")
            .forEach { assertEquals(it, Redact.text(it)) }
    }

    @Test fun upiIdsAndEmails() {
        hides("pay to store@ybl please", "store@ybl", Redact.UPI)
        hides("UPI 9876543210@paytm", "9876543210", Redact.UPI)
        hides("mail me at a.b@example.com", "example.com", Redact.EMAIL)
    }

    @Test fun amounts() {
        hides("pay ₹1,200 to shop", "1,200", Redact.AMOUNT)
        hides("spent Rs. 500 today", "500", Redact.AMOUNT)
        hides("INR 99.50 debited", "99.50", Redact.AMOUNT)
        hides("200 rupees bhejo", "200", Redact.AMOUNT)
        hides("500 रुपये भेजो", "500", Redact.AMOUNT)
    }

    @Test fun messageBodiesAndTypedText() {
        hides("send \"I'll be late\" to mom", "be late", Redact.TEXT)
        hides("Type “my secret”", "secret", Redact.TEXT)
        hides("reply ‘ok see you’", "see you", Redact.TEXT)
    }

    @Test fun contactNamesMarkedPrivate() {
        hides("Calling Priya Sharma", "Priya", Redact.CONTACT, listOf("Priya Sharma"))
        hides("message from priya", "priya", Redact.CONTACT, listOf("Priya"))
        // whole words only: "Priyanka" is not "Priya"
        assertEquals("Priyanka", Redact.text("Priyanka", listOf("Priya")))
    }

    @Test fun urlsLoseQueriesAndCredentials() {
        assertEquals("https://cdn-lfs.hf.co/repos/ab/cd/file?…", Redact.url("https://cdn-lfs.hf.co/repos/ab/cd/file?X-Amz-Signature=secret&Expires=1"))
        assertEquals("https://alphacephei.com/a.zip", Redact.url("https://alphacephei.com/a.zip"))
        assertEquals("https://host.com/x", Redact.url("https://user:pass@host.com/x"))
        hides("GET https://hf.co/f?token=abc 200", "token=abc", "?…")
    }

    @Test fun netPolicyUsesTheSameRedactor() {
        val u = "https://huggingface.co/x?sig=1"
        assertEquals(Redact.url(u), NetPolicy.redact(u))
    }

    @Test fun contentOnlyHidesBodiesNotAmountsOrNames() {
        assertEquals("send ‹text› to mom", Redact.content("send \"hi there\" to mom"))
        assertEquals("pay ₹200 to shop", Redact.content("pay ₹200 to shop"))
    }

    @Test fun plainTextIsUntouched() {
        val s = "Open YouTube → COMPLETED: Opened YouTube."
        assertEquals(s, Redact.text(s))
    }

    // ── FR-22: the structured trace ──

    private val event = TraceEvent(
        requestId = "req-1", source = Source.VOICE, event = "step", step = 1, label = "Message Mom",
        risk = Risk.OUTBOUND, expectation = "—", outcome = "sent \"see you at 8\" to 9876543210", ms = 42,
    )

    @Test fun traceIsOneJsonLineWithAllFields() {
        val line = event.toJson(redact = false)
        assertFalse(line.contains('\n'))
        val o = Json.parseToJsonElement(line).jsonObject
        assertEquals("req-1", o["id"]!!.jsonPrimitive.content)
        assertEquals("VOICE", o["source"]!!.jsonPrimitive.content)
        assertEquals("OUTBOUND", o["risk"]!!.jsonPrimitive.content)
        assertEquals(42L, o["ms"]!!.jsonPrimitive.long)
        assertTrue(o["outcome"]!!.jsonPrimitive.content.contains("see you at 8"))
    }

    @Test fun traceIsRedactedByDefault() {
        val line = event.toJson()
        val o = Json.parseToJsonElement(line).jsonObject
        assertFalse(line.contains("see you"))
        assertFalse(line.contains("9876543210"))
        assertEquals("req-1", o["id"]!!.jsonPrimitive.content) // ids and numbers survive
        assertEquals(1L, o["step"]!!.jsonPrimitive.long)
    }

    @Test fun traceOmitsMissingFields() {
        val o = Json.parseToJsonElement(TraceEvent(null, null, "stop", outcome = "2 cancelled").toJson()).jsonObject
        assertEquals(setOf("event", "outcome"), o.keys)
    }
}
