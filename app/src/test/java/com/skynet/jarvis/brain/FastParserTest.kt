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
}
