/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.rules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FastParserTest {
    private fun action(s: String) = FastParser.parse(s)?.actions?.single()

    @Test fun callEnglish() = assertEquals(Action.Call("papa"), action("call papa"))
    @Test fun callHinglish() = assertEquals(Action.Call("papa"), action("papa ko call karo"))

    @Test fun conditionalGoesToLlm() {
        assertNull(FastParser.parse("call papa once my current call disconnects"))
        assertNull(FastParser.parse("every day at 7 send good morning to rahul"))
        assertNull(FastParser.parse("agar mummy ka message aaye to reply karo"))
    }

    @Test fun volume() {
        assertEquals(Action.Volume(2), action("volume badhao"))
        assertEquals(Action.Volume(-2), action("awaaz kam karo"))
    }

    @Test fun payAtRegularShop() = assertEquals(Action.Pay("here", 250.0), action("I'm at my regular shop, pay 250"))
    @Test fun payToUpiId() = assertEquals(Action.Pay("sharmastore@ybl", 500.0), action("pay 500 to sharmastore@ybl"))

    @Test fun spendQueryHinglish() =
        assertEquals(Action.SpendQuery("week", "food"), action("kitna kharcha hua is hafte khane pe"))

    @Test fun spendQueryEnglish() =
        assertEquals(Action.SpendQuery("month", null), action("how much did I spend this month"))

    @Test fun gestures() {
        assertEquals(Action.GestureMode(true), action("gesture mode on"))
        assertEquals(Action.GestureMode(false), action("gesture band karo"))
    }

    @Test fun remember() = assertEquals(Action.Remember("mom", "Mummy"), action("remember mom is Mummy"))

    // Exact phrases from the voice log that used to fall through to the slow LLM.
    @Test fun openApp() {
        assertEquals(Action.OpenApp("YouTube"), action("open YouTube"))
        assertEquals(Action.OpenApp("YouTube"), action("यूट्यूब ओपन करो"))
        assertEquals(Action.OpenApp("camera"), action("launch the camera app"))
        assertEquals(Action.OpenApp("instagram"), action("instagram kholo"))
    }

    @Test fun messageNow() {
        assertEquals(Action.SendMessage(listOf("Vishwa"), "hi"), action("message Vishwa high"))
        assertEquals(Action.SendMessage(listOf("mom"), "I'm coming"), action("text mom I'm coming"))
        assertEquals(Action.SendMessage(listOf("papa"), "I'll be late"), action("tell my papa I'll be late"))
        assertEquals(Action.SendMessage(listOf("Rahul"), "good morning"), action("send good morning to Rahul"))
        assertEquals(Action.SendMessage(listOf("Vishwa"), "hi"), action("Vishwa ko hi bolo"))
        assertEquals(Action.SendMessage(listOf("mummy"), "main aa raha hoon"), action("mummy ko message karo ki main aa raha hoon"))
        assertEquals(Action.SendMessage(listOf("पापा"), "गुड मॉर्निंग"), action("पापा को गुड मॉर्निंग भेजो"))
    }

    @Test fun messageTriggerStillGoesToLlm() = assertNull(FastParser.parse("when Vishwa messages reply hi"))

    @Test fun callHindi() = assertEquals(Action.Call("पापा"), action("पापा को कॉल करो"))
}
