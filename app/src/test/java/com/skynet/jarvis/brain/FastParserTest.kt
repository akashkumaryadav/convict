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
        // App names stay as spoken; os/AppMatcher resolves "यूट्यूब" → YouTube at run time (see AppMatcherTest).
        assertEquals(Action.OpenApp("यूट्यूब"), action("यूट्यूब ओपन करो"))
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

    // --- universal app control (app names stay as spoken; resolved at run time) ---

    @Test fun openAnyApp() {
        assertEquals(Action.OpenApp("YouTube"), action("open YouTube"))
        assertEquals(Action.OpenApp("camera"), action("launch the camera app"))
        assertEquals(Action.OpenApp("instagram"), action("instagram kholo"))
        assertEquals(Action.OpenApp("यूट्यूब"), action("यूट्यूब खोलो"))
        assertEquals(Action.OpenApp("whatsapp"), action("whatsapp kholo"))
        assertEquals(Action.OpenApp("Some Random Thing"), action("open Some Random Thing"))
    }

    @Test fun searchInApp() {
        assertEquals(Action.OpenApp("youtube", "lofi beats"), action("search lofi beats on youtube"))
        assertEquals(Action.OpenApp("amazon", "headphones"), action("search for headphones in amazon"))
        assertEquals(Action.OpenApp("youtube", "arijit singh"), action("youtube pe arijit singh search karo"))
        assertEquals(Action.OpenApp("यूट्यूब", "लोफी गाने"), action("यूट्यूब में लोफी गाने खोजो"))
        assertEquals(Action.OpenApp("youtube", "lofi"), action("open youtube and search lofi"))
        assertEquals(Action.OpenApp("youtube", "lofi"), action("youtube kholo aur lofi search karo"))
        assertEquals(Action.OpenApp("youtube", "rock and roll"), action("search rock and roll on youtube"))
    }

    @Test fun searchWithoutAppIsAScreenGoal() =
        assertEquals(Action.ScreenAct("search pizza near me"), action("search pizza near me"))

    @Test fun playOnApp() {
        assertEquals(Action.ScreenAct("play lofi on spotify"), action("play lofi on spotify"))
        assertEquals(Action.ScreenAct("youtube pe lofi chalao"), action("youtube pe lofi chalao"))
        assertEquals(Action.ScreenAct("यूट्यूब पर लोफी गाने चलाओ"), action("यूट्यूब पर लोफी गाने चलाओ"))
    }

    @Test fun compoundGoal() = assertEquals(
        Action.ScreenAct("in YouTube search lofi and play the first video"),
        action("in YouTube search lofi and play the first video"),
    )

    @Test fun tapTypeScroll() {
        assertEquals(Action.Tap("Subscriptions"), action("tap on Subscriptions"))
        assertEquals(Action.Tap("the first video"), action("click the first video"))
        assertEquals(Action.Tap("search"), action("search pe click karo"))
        assertEquals(Action.Tap("सर्च"), action("सर्च पर टैप करो"))
        assertEquals(Action.Tap("like"), action("like dabao"))
        assertEquals(Action.TypeText("hello world", false), action("type hello world"))
        assertEquals(Action.TypeText("lofi", true), action("type lofi and search"))
        assertEquals(Action.Scroll("down"), action("scroll down"))
        assertEquals(Action.Scroll("up"), action("upar scroll karo"))
        assertEquals(Action.Scroll("down"), action("नीचे स्क्रॉल करो"))
    }

    @Test fun systemCommands() {
        assertEquals(Action.SystemCmd("back"), action("go back"))
        assertEquals(Action.SystemCmd("back"), action("wapas jao"))
        assertEquals(Action.SystemCmd("home"), action("go home"))
        assertEquals(Action.SystemCmd("recents"), action("recent apps"))
        assertEquals(Action.SystemCmd("notifications"), action("show notifications"))
        assertEquals(Action.SystemCmd("screenshot"), action("take a screenshot"))
        assertEquals(Action.SystemCmd("screenshot"), action("स्क्रीनशॉट लो"))
        assertEquals(Action.SystemCmd("flashlight_on"), action("torch on karo"))
        assertEquals(Action.SystemCmd("flashlight_off"), action("turn off the flashlight"))
        assertEquals(Action.SystemCmd("flashlight_on"), action("टॉर्च जलाओ"))
        assertEquals(Action.SystemCmd("lock"), action("lock the phone"))
        assertEquals(Action.SystemCmd("lock"), action("phone lock karo"))
    }

    @Test fun mediaCommands() {
        assertEquals(Action.Media("pause"), action("pause"))
        assertEquals(Action.Media("pause"), action("pause the music"))
        assertEquals(Action.Media("play"), action("play music"))
        assertEquals(Action.Media("play"), action("gaana chalao"))
        assertEquals(Action.Media("next"), action("next song"))
        assertEquals(Action.Media("next"), action("agla gaana"))
        assertEquals(Action.Media("previous"), action("previous track"))
        assertEquals(Action.Media("previous"), action("पिछला गाना"))
        assertEquals(Action.Media("pause"), action("गाना रोको"))
    }

    @Test fun messagesStillWin() {
        assertEquals(Action.SendMessage(listOf("mom"), "I'm coming"), action("message mom I'm coming"))
        assertEquals(Action.Call("papa"), action("call papa"))
    }
}
