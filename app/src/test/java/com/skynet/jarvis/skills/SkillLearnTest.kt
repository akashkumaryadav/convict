/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.ScreenSnapshot
import com.skynet.jarvis.os.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillLearnTest {
    private val yt = "com.google.android.youtube"
    private val snap = ScreenSnapshot(yt, 1000, 2000, emptyList())
    private val searchIcon = UiNode(0, desc = "Search", viewId = "menu_item_1", cls = "ImageButton", l = 800, t = 50, r = 900, b = 150, clickable = true)
    private val field = UiNode(1, text = "lofi beats", hint = "Search YouTube", viewId = "search_edit_text", cls = "EditText", editable = true, focused = true)
    private val result = UiNode(2, text = "lofi beats live radio", viewId = "title", cls = "TextView", l = 0, t = 400, r = 1000, b = 600, clickable = true)
    private val password = UiNode(3, hint = "Password", viewId = "pwd", cls = "EditText", editable = true, password = true)

    private fun learn(goal: String, steps: List<SkillStep>, pkg: String = yt, app: String = "YouTube") =
        SkillLearner.learn(goal, pkg, app, steps, Skill.SOURCE_AGENT, now = 42, id = "s1")

    private fun learned(goal: String, steps: List<SkillStep>): Skill =
        (learn(goal, steps) as SkillLearner.Result.Learned).skill

    private val trace = listOf(
        SkillSteps.tap(searchIcon, snap),
        SkillSteps.type("lofi beats", submit = true, field = field, snap = snap),
        SkillSteps.tap(result, snap),
    )

    @Test fun aCompletedTraceBecomesASkillWithASlot() {
        val s = learned("search lofi beats on youtube", trace)
        assertEquals("search {q} on youtube", s.goalPattern)
        assertEquals(listOf("q"), s.slots)
        assertEquals(yt, s.pkg)
        assertEquals("it starts by opening the app", SkillOp.Open("YouTube", yt), s.steps.first().op)
        assertEquals(SkillOp.Type(slot = "q", submit = true), s.steps[2].op)
        assertNull("the typed text itself is not stored", s.steps[2].text())
        assertEquals(42L, s.createdAt)
        assertEquals(Skill.SOURCE_AGENT, s.source)
    }

    @Test fun elementsAreStoredByIdentityNotPixels() {
        val s = learned("search lofi beats on youtube", trace)
        val icon = s.steps[1].target!!
        assertEquals("Search", icon.label)
        assertEquals("menu_item_1", icon.viewId)
        assertEquals("ImageButton", icon.role)
        assertNull("a labelled element keeps no coordinates", icon.x)
        assertEquals("the edit field is named by its hint, not by what was typed in it", "", s.steps[2].target!!.label)
        assertEquals("Search YouTube", s.steps[2].target!!.hint)
    }

    @Test fun aLabelThatContainsTheSlotValueIsGeneralised() {
        val s = learned("search lofi beats on youtube", trace)
        assertEquals("{q} live radio", s.steps[3].target!!.label)
    }

    @Test fun textNotInTheGoalStaysLiteralWhenHarmless() {
        val s = learned("show my library on youtube", listOf(SkillSteps.type("music", false, field, snap)))
        assertEquals(SkillOp.Type(literal = "music"), s.steps[1].op)
        assertTrue(s.slots.isEmpty())
        assertEquals("show my library on youtube", s.goalPattern)
    }

    @Test fun secretFieldsAreNeverLearned() {
        val r = learn("log in to youtube", listOf(SkillSteps.type("hunter2", false, password, snap)))
        assertEquals(SkillLearner.Result.Rejected(SkillLearner.Why.SECRET_FIELD), r)
        val otp = UiNode(4, hint = "Enter OTP", cls = "EditText", editable = true)
        assertEquals(SkillLearner.Result.Rejected(SkillLearner.Why.SECRET_FIELD), learn("verify", listOf(SkillSteps.type("123456", false, otp, snap))))
    }

    @Test fun tappingASecretFieldIsDroppedButTheRestIsKept() {
        val s = learned("search lofi beats on youtube", listOf(SkillSteps.tap(password, snap)) + trace)
        assertFalse(s.steps.any { it.target?.viewId == "pwd" })
    }

    @Test fun privateTypedTextIsNotStored() {
        // A phone number / a long message body that isn't in the goal: nothing to make a slot of.
        assertEquals(SkillLearner.Result.Rejected(SkillLearner.Why.PRIVATE_TEXT),
            learn("message the shop", listOf(SkillSteps.type("call me on 9876543210", false, field, snap))))
        assertEquals(SkillLearner.Result.Rejected(SkillLearner.Why.PRIVATE_TEXT),
            learn("reply to the group", listOf(SkillSteps.type("I will be there at six, please keep my seat for me", false, field, snap))))
        // Text followed by a Send button is a message body even when it is short.
        val send = UiNode(5, desc = "Send", viewId = "send", cls = "ImageButton", clickable = true)
        assertEquals(SkillLearner.Result.Rejected(SkillLearner.Why.PRIVATE_TEXT),
            learn("message mom", listOf(SkillSteps.type("on my way", false, field, snap), SkillSteps.tap(send, snap))))
    }

    @Test fun aMessageInTheGoalBecomesASlotSoItIsNeverStored() {
        val send = UiNode(5, desc = "Send", viewId = "send", cls = "ImageButton", clickable = true)
        val s = learned("message mom on my way", listOf(SkillSteps.type("on my way", false, field, snap), SkillSteps.tap(send, snap)))
        assertEquals("message mom {q}", s.goalPattern)
        assertEquals(SkillOp.Type(slot = "q"), s.steps[1].op)
    }

    @Test fun longLabelsAndPrivateLabelsAreNotStored() {
        val bubble = UiNode(6, text = "Hey, are you coming to the party tonight at Rahul's place?", cls = "TextView", clickable = true, l = 0, t = 0, r = 10, b = 10)
        val num = UiNode(7, text = "+91 98765 43210", cls = "TextView", clickable = true, l = 0, t = 0, r = 10, b = 10)
        assertEquals("", SkillSteps.tap(bubble, snap).target!!.label)
        assertEquals("", SkillSteps.tap(num, snap).target!!.label)
        assertTrue("an unnamed element keeps its position instead", SkillSteps.tap(bubble, snap).target!!.x != null)
    }

    @Test fun nothingToLearn() {
        assertEquals(SkillLearner.Result.Rejected(SkillLearner.Why.EMPTY), learn("search lofi on youtube", emptyList()))
    }

    @Test fun storedJsonNeverContainsTheSecretFlagOrTypedText() {
        val s = learned("search lofi beats on youtube", trace)
        val json = SkillCodec.encodeSteps(s.steps)
        assertFalse(json.contains("secret"))
        assertFalse(json.contains("lofi beats\""))
        assertEquals(s.steps, SkillCodec.decodeSteps(json))
    }
}
