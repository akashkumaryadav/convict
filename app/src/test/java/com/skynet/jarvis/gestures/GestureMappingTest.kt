/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GestureMappingTest {
    private val yt = "com.google.android.youtube"

    @Test fun defaultsReproduceOriginalBehaviour() {
        val m = GestureMapping()
        // Swipes follow the owner's words: left = back (smart previous), right = forward.
        assertEquals(Resolved(GestureTarget.of(TargetType.SMART_PREVIOUS), MapScope.DEFAULT), m.resolve(GestureKind.SWIPE_LEFT, yt))
        assertEquals(TargetType.FORWARD, m.resolve(GestureKind.SWIPE_RIGHT, null).target.type)
        assertEquals(TargetType.VOLUME_UP, m.resolve(GestureKind.KNOB_CW, null).target.type)
        assertEquals(TargetType.VOLUME_DOWN, m.resolve(GestureKind.KNOB_CCW, null).target.type)
        assertEquals(TargetType.CONFIRM_PENDING, m.resolve(GestureKind.THUMBS_UP, null).target.type)
        assertEquals(TargetType.STOP_GESTURES, m.resolve(GestureKind.FIST, null).target.type)
        GestureKind.entries.forEach { assert(GestureMapping.DEFAULTS.containsKey(it)) { "no default for $it" } }
    }

    @Test fun appOverrideBeatsGlobalBeatsDefault() {
        val m = GestureMapping()
            .with(null, GestureKind.PINCH, GestureTarget.of(TargetType.SCREENSHOT))
            .with(yt, GestureKind.PINCH, GestureTarget.command("open YouTube Music"))
        assertEquals(Resolved(GestureTarget.command("open YouTube Music"), MapScope.APP), m.resolve(GestureKind.PINCH, yt))
        assertEquals(Resolved(GestureTarget.of(TargetType.SCREENSHOT), MapScope.GLOBAL), m.resolve(GestureKind.PINCH, "com.other"))
        assertEquals(MapScope.GLOBAL, m.resolve(GestureKind.PINCH, null).scope)
        assertEquals(MapScope.DEFAULT, m.resolve(GestureKind.POINT, yt).scope)
    }

    @Test fun clearingFallsBack() {
        val m = GestureMapping().with(yt, GestureKind.POINT, GestureTarget.of(TargetType.HOME))
        val cleared = m.with(yt, GestureKind.POINT, null)
        assertEquals(MapScope.DEFAULT, cleared.resolve(GestureKind.POINT, yt).scope)
        assertEquals(emptyMap<String, Any>(), cleared.apps) // empty app scope is dropped
        assertEquals(GestureMapping(), m.resetScope(yt))
    }

    @Test fun jsonRoundTrip() {
        val m = GestureMapping()
            .with(null, GestureKind.V_SIGN, GestureTarget.command("torch on"))
            .with(null, GestureKind.SWIPE_UP, GestureTarget.of(TargetType.HOME))
            .with(yt, GestureKind.SWIPE_LEFT, GestureTarget.of(TargetType.SCROLL_DOWN))
            .with(yt, GestureKind.PINCH, GestureTarget.command("call papa: now"))
        val back = GestureMapping.fromJson(m.toJson())
        assertEquals(m, back)
        assertEquals("call papa: now", back.resolve(GestureKind.PINCH, yt).target.command)
        assertEquals(setOf("torch on", "call papa: now"), back.commands())
    }

    @Test fun corruptOrUnknownJsonIsTolerated() {
        assertEquals(GestureMapping(), GestureMapping.fromJson("not json"))
        assertEquals(GestureMapping(), GestureMapping.fromJson(null))
        val m = GestureMapping.fromJson("""{"v":1,"global":{"PINCH":"WARP_DRIVE","POINT":"HOME","NOPE":"BACK"},"apps":{"x":{"FIST":"COMMAND:"}}}""")
        assertEquals(mapOf(GestureKind.POINT to GestureTarget.of(TargetType.HOME)), m.global)
        assertEquals(emptyMap<String, Any>(), m.apps)
        assertNull(GestureTarget.decode("COMMAND"))
    }
}
