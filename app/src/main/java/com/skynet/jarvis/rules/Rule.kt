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
    /** Off = kept but never fires (routines can be paused from the Rules tab). Absent in old JSON → on. */
    val enabled: Boolean = true,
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

    /**
     * A spoken routine: saying any of [phrases] ("movie night", "मूवी नाइट") runs the actions in order.
     * Matched before the normal command grammar — see [com.skynet.jarvis.rules.Routines].
     */
    @Serializable @SerialName("phrase")
    data class Phrase(val phrases: List<String>) : Trigger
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

    /** Open any installed app by spoken name (any script). With [query]: search inside that app. */
    @Serializable @SerialName("open_app")
    data class OpenApp(val name: String, val query: String? = null) : Action

    /** Tap an on-screen element by its visible text/description ("Subscriptions", "first video"). */
    @Serializable @SerialName("tap")
    data class Tap(val target: String) : Action

    /** Type into the focused / first text field; [submit] presses the keyboard's Enter/Search key. */
    @Serializable @SerialName("type_text")
    data class TypeText(val text: String, val submit: Boolean = false) : Action

    /** direction: "down" | "up" | "left" | "right". */
    @Serializable @SerialName("scroll")
    data class Scroll(val direction: String = "down") : Action

    /** command: "play_pause" | "play" | "pause" | "next" | "previous" | "stop". */
    @Serializable @SerialName("media")
    data class Media(val command: String = "play_pause") : Action

    /**
     * command: "back" | "home" | "recents" | "notifications" | "quick_settings" | "dismiss_notifications" |
     * "screenshot" | "lock" | "power_menu" | "split_screen" | "flashlight_on" | "flashlight_off" |
     * "mute" | "unmute" | "wifi" | "bluetooth" | "volume_panel" | "settings" | "dnd_on" | "dnd_off".
     */
    @Serializable @SerialName("system")
    data class SystemCmd(val command: String) : Action

    /** Multi-step goal inside any app ("in YouTube search lofi and play the first video"). */
    @Serializable @SerialName("screen_act")
    data class ScreenAct(val goal: String) : Action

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

/**
 * True when the action could act in the owner's name inside another app (submit typed text, press a
 * Send/Pay-like button, or a screen goal that mentions such things). Callers should confirm first,
 * like SendMessage.
 */
fun Action.actsOnYourBehalf(): Boolean = when (this) {
    is Action.TypeText -> submit
    is Action.Tap -> com.skynet.jarvis.os.Safety.isRisky(target)
    is Action.ScreenAct -> com.skynet.jarvis.os.Safety.isRisky(goal) ||
        Regex("\\b(send|pay|buy|order|delete|post|share|call)\\b", RegexOption.IGNORE_CASE).containsMatchIn(goal)
    else -> false
}

val RuleJson = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
    coerceInputValues = true
    explicitNulls = false
}
