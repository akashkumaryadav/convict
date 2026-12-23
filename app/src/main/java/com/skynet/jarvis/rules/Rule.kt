/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * A rule = WHEN [trigger] happens, DO [actions].
 * A one-off command ("call papa") is just a rule with trigger = Now.
 * This exact JSON shape is what the on-device LLM is asked to produce.
 */
@Serializable
data class Rule(
    val id: String = UUID.randomUUID().toString(),
    val description: String = "",
    val trigger: Trigger = Trigger.Now,
    val actions: List<Action>,
    /** Delete after it fires once. */
    val once: Boolean = true,
    /** "today" | "tomorrow" | "week" | null (forever). Converted to [expiresAt] when saved. */
    val validFor: String? = null,
    val expiresAt: Long? = null,
)

@Serializable
sealed interface Trigger {
    @Serializable @SerialName("now")
    data object Now : Trigger

    /** app: "whatsapp" | "sms" | "telegram" | "any". from: alias or contact name. */
    @Serializable @SerialName("message")
    data class Message(val app: String = "whatsapp", val from: String? = null, val contains: String? = null) : Trigger

    @Serializable @SerialName("call_ended")
    data object CallEnded : Trigger

    /** repeat: "once" | "daily" | "weekdays" | "weekends". */
    @Serializable @SerialName("time")
    data class Time(val hour: Int, val minute: Int = 0, val repeat: String = "once") : Trigger

    @Serializable @SerialName("place")
    data class PlaceEnter(val place: String) : Trigger

    /** Fires (at most once per period) when spending crosses [over]. period: "today" | "week" | "month". */
    @Serializable @SerialName("spend")
    data class Spend(val over: Double, val period: String = "month", val category: String? = null) : Trigger
}

@Serializable
sealed interface Action {
    /** Reply to the message that triggered the rule. Fixed [text], or let the LLM write it from [instruction]. */
    @Serializable @SerialName("reply")
    data class Reply(val text: String? = null, val instruction: String? = null) : Action

    @Serializable @SerialName("call")
    data class Call(val contact: String) : Action

    /** Proactively send a WhatsApp message. [vary] = LLM personalises the text per person. */
    @Serializable @SerialName("send")
    data class SendMessage(val to: List<String>, val text: String, val vary: Boolean = false) : Action

    /** payee: saved place name, "here" (nearest saved place), contact, or a raw UPI ID. */
    @Serializable @SerialName("pay")
    data class Pay(val payee: String, val amount: Double? = null, val note: String? = null) : Action

    @Serializable @SerialName("speak")
    data class Speak(val text: String) : Action

    @Serializable @SerialName("notify")
    data class Notify(val text: String) : Action

    @Serializable @SerialName("volume")
    data class Volume(val steps: Int) : Action

    @Serializable @SerialName("open_app")
    data class OpenApp(val name: String) : Action

    @Serializable @SerialName("gesture_mode")
    data class GestureMode(val on: Boolean) : Action

    @Serializable @SerialName("remember")
    data class Remember(val alias: String, val contact: String) : Action

    @Serializable @SerialName("spend_query")
    data class SpendQuery(val period: String = "month", val category: String? = null) : Action

    @Serializable @SerialName("set_budget")
    data class SetBudget(val amount: Double, val category: String? = null) : Action

    @Serializable @SerialName("list_rules")
    data object ListRules : Action

    @Serializable @SerialName("cancel_rule")
    data class CancelRule(val match: String) : Action
}

val RuleJson = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
    coerceInputValues = true
    explicitNulls = false
}
