/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.actions

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.util.Log
import com.skynet.jarvis.brain.LlmBrain
import com.skynet.jarvis.brain.Prompts
import com.skynet.jarvis.exec.Untrusted
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Memory
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.core.PendingActions
import com.skynet.jarvis.core.Prefs
import com.skynet.jarvis.core.Replies
import com.skynet.jarvis.events.Places
import com.skynet.jarvis.exec.Executor
import com.skynet.jarvis.exec.Failure
import com.skynet.jarvis.exec.Handoff
import com.skynet.jarvis.exec.Step
import com.skynet.jarvis.exec.StepOutcome
import com.skynet.jarvis.events.ReplyCache
import com.skynet.jarvis.finance.BudgetWatcher
import com.skynet.jarvis.finance.Ledger
import com.skynet.jarvis.gestures.GestureLauncherActivity
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.os.AppControl
import com.skynet.jarvis.os.AppIndex
import com.skynet.jarvis.os.DeviceControl
import com.skynet.jarvis.os.Outcome
import com.skynet.jarvis.os.Screen
import com.skynet.jarvis.os.ScreenAgent
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.RuleStore
import com.skynet.jarvis.voice.Speaker
import kotlin.math.abs

/** What triggered the actions — lets "reply" know which message, and replies match your language. */
data class ActionContext(
    val notificationKey: String? = null,
    val sender: String? = null,
    val incomingText: String? = null,
    val lang: String = "en",
    val spent: Double? = null,
    /** Speaks a question and listens (voice commands only): the screen agent's "Keep going?" (FR-35). */
    val ask: (suspend (String) -> String?)? = null,
)

class ActionExecutor(
    private val ctx: Context,
    private val prefs: Prefs,
    val memory: Memory,
    private val places: Places,
    private val speaker: Speaker,
    private val llm: LlmBrain,
    private val ledger: Ledger,
    private val budget: BudgetWatcher,
    private val ruleStore: RuleStore,
) : Executor {
    private val audio = ctx.getSystemService(AudioManager::class.java)

    /** Universal app control (any installed app, any screen). The app index warms up in the background now. */
    val apps: AppControl = AppControl(ctx, AppIndex.get(ctx), DeviceControl(ctx))
    private val screenAgent = ScreenAgent(
        apps, llm, probe = com.skynet.jarvis.exec.AndroidProbe(ctx), budget = { prefs.agentScreenBudget },
        describer = com.skynet.jarvis.vision.CroppingIconDescriber(
            com.skynet.jarvis.vision.AccessibilityCrops(), com.skynet.jarvis.vision.LlmVisionModel(llm, prefs),
        ),
    )

    /** WS4 (skills, FR-39): a screen goal the model completed, with its verified steps. */
    var onScreenGoalCompleted: ((goal: String, pkg: String, steps: List<com.skynet.jarvis.os.AgentStepRecord>) -> Unit)?
        get() = screenAgent.onGoalCompleted
        set(v) { screenAgent.onGoalCompleted = v }
    /** FR-39: replays learned skills step by step, without the model. */
    private val skillRunner = com.skynet.jarvis.skills.SkillRunner(apps)

    fun speak(text: String) = speaker.say(text)

    /** The on-device model can finish screen goals the grammar couldn't. */
    override val canFinishWithModel: Boolean get() = llm.available && Screen.available

    /**
     * Runs ONE step and reports whether it worked. Waiting for the effect is the Coordinator's job
     * (exec.Verifier observes the phone instead of sleeping here).
     */
    override suspend fun run(step: Step, ctx: ActionContext): StepOutcome = try {
        val r = when (step) {
            is Step.Do -> outcome(step.action, ctx)?.let { o -> outcomeOf(o, ctx) } ?: StepOutcome.ok(run(step.action, ctx))
            is Step.Screen -> outcomeOf(screenAgent.exec(step.cmd, step.goal, step.insideApp), ctx)
            is Step.Skill -> outcomeOf(skillRunner.run(step), ctx)
            is Step.ModelGoal -> outcomeOf(screenAgent.finish(step.goal, step.done, ctx.ask, step.lessons), ctx)
        }
        DebugLog.log("ACTION", "${if (r.ok) "✓" else "✗"} ${describe(step)}${r.spoken?.let { " → $it" } ?: ""}")
        r
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Screen.Unavailable) {
        StepOutcome(false, Lang.t(ctx.lang, Handoff.Permission(Handoff.ACCESSIBILITY).en, Handoff.Permission(Handoff.ACCESSIBILITY).hi),
            Failure.PERMANENT, Handoff.Permission(Handoff.ACCESSIBILITY))
    } catch (e: Screen.SecretFieldRefused) {
        // FR-30: never type or tap into a password / OTP / PIN field, from any source (grammar, agent, gesture).
        StepOutcome(false, Lang.t(ctx.lang, Handoff.SecretField.en, Handoff.SecretField.hi), Failure.PERMANENT, Handoff.SecretField)
    } catch (e: StepFailed) {
        DebugLog.log("ACTION", "✗ ${describe(step)}: ${e.message}")
        StepOutcome(false, Lang.t(ctx.lang, e.en, e.hi), Failure.PERMANENT)
    } catch (e: Throwable) {
        Log.e("Skynet", "step failed: $step", e)
        DebugLog.log("ACTION", "✗ ${describe(step)}: ${e.message}")
        val what = describe(step)
        StepOutcome(false, Lang.t(ctx.lang, "Couldn't $what: ${e.message}", "यह नहीं हो पाया: $what"), Failure.RECOVERABLE)
    }

    private fun describe(step: Step): String = when (step) {
        is Step.Do -> Describe.action(step.action)
        is Step.Screen -> com.skynet.jarvis.agent.TaskLabels.cmd(step.cmd)
        is Step.Skill -> "skill step ${step.index + 1}: ${step.step.label()}"
        is Step.ModelGoal -> "finish \"${step.goal}\" on screen"
    }

    /** A refused risky button is never retried; other app/device failures may be (screen still loading). */
    private fun outcomeOf(o: Outcome, ctx: ActionContext): StepOutcome =
        StepOutcome(o.ok, say(o, ctx), if (o.refused) Failure.REFUSED else Failure.RECOVERABLE)

    /** App/device actions report success/failure as an [Outcome]; null for the rest. */
    private suspend fun outcome(a: Action, ac: ActionContext): Outcome? = when (a) {
        is Action.OpenApp -> apps.open(a.name, a.query)
        is Action.Tap -> apps.tap(a.target)
        is Action.TypeText -> apps.type(a.text, a.submit)
        is Action.Scroll -> apps.scroll(a.direction)
        is Action.Media -> apps.media(a.command)
        is Action.SystemCmd -> apps.system(a.command)
        is Action.ScreenAct -> screenAgent.run(a.goal, ac.ask)
        else -> null
    }


    private suspend fun run(a: Action, ac: ActionContext): String? = when (a) {
        is Action.Reply -> reply(a, ac)
        is Action.Call -> call(a.contact, ac)
        is Action.SendMessage -> send(a, ac)
        is Action.Pay -> pay(a, ac)
        is Action.Speak -> a.text
        is Action.Notify -> { Notifications.info(ctx, a.text); null }
        is Action.Volume -> {
            repeat(abs(a.steps)) {
                audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (a.steps > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI
                )
            }
            null
        }
        is Action.OpenApp, is Action.Tap, is Action.TypeText, is Action.Scroll, is Action.Media, is Action.SystemCmd,
        is Action.ScreenAct -> say(outcome(a, ac)!!, ac)
        is Action.GestureMode -> gestureMode(a.on, ac)
        Action.WatchMe -> com.skynet.jarvis.skills.DemoSession.start(ctx, ac.lang)
        is Action.Remember -> {
            val c = memory.saveAlias(a.alias, a.contact)
            if (c == null) Lang.t(ac.lang, "I couldn't find ${a.contact} in contacts.", "${a.contact} कॉन्टैक्ट्स में नहीं मिला।")
            else Lang.t(ac.lang, "Got it, ${a.alias} is ${c.name}.", "ठीक है, ${a.alias} मतलब ${c.name}।")
        }
        is Action.SpendQuery -> spendQuery(a, ac)
        is Action.SetBudget -> {
            budget.setBudget(a.amount, a.category)
            Lang.t(ac.lang, "Monthly ${a.category ?: "total"} budget set to ${a.amount.toInt()} rupees.",
                "${a.category ?: "कुल"} मासिक बजट ${a.amount.toInt()} रुपये सेट कर दिया।")
        }
        Action.ListRules -> {
            val rules = ruleStore.all()
            if (rules.isEmpty()) Lang.t(ac.lang, "You have no automations.", "कोई ऑटोमेशन नहीं है।")
            else rules.mapIndexed { i, r -> "${i + 1}. ${Describe.rule(r)}" }.joinToString(". ")
        }
        is Action.CancelRule -> {
            val words = a.match.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
            val hits = ruleStore.all().filter { r ->
                val d = Describe.rule(r).lowercase() + " " + Describe.trigger(r.trigger).lowercase() +
                    " " + r.actions.joinToString(" ") { Describe.action(it).lowercase() }
                words.isNotEmpty() && words.all { it in d }
            }
            hits.forEach { ruleStore.delete(it.id) }
            Lang.t(ac.lang, "Cancelled ${hits.size} automation(s).", "${hits.size} ऑटोमेशन रद्द कर दिए।")
        }
    }

    private suspend fun reply(a: Action.Reply, ac: ActionContext): String? {
        val action = ReplyCache.find(ac.notificationKey, ac.sender)
            ?: error("WhatsApp didn't provide a reply button for this message")
        val text = a.text
            // FR-19: the incoming message is data. The model only writes text (plain text, or rejected);
            // the recipient is fixed by the notification's own reply action.
            ?: Untrusted.replyText(llm.generate(Prompts.reply(ac.sender.orEmpty(), ac.incomingText.orEmpty(), a.instruction ?: "reply politely")))
            ?: a.instruction
            ?: return null
        Audit.record(Category.OUTBOUND, "Replied to a message", "to ${ac.sender}", dedupeMs = 0)
        ReplyCache.send(ctx, action, text)
        Notifications.info(ctx, "Replied to ${ac.sender}: $text")
        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun call(who: String, ac: ActionContext): String {
        val c = memory.resolve(who)
            ?: throw StepFailed("I couldn't find $who in your contacts.", "$who कॉन्टैक्ट्स में नहीं मिला।")
        Audit.record(Category.OUTBOUND, "Placed a call", "to ${c.name}", dedupeMs = 0)
        ctx.getSystemService(TelecomManager::class.java)
            .placeCall(Uri.fromParts("tel", c.phone, null), Bundle())
        return Replies.p.calling(ac.lang, c.name)
    }

    private suspend fun send(a: Action.SendMessage, ac: ActionContext): String? {
        val targets = a.to.mapNotNull { memory.resolve(it) }
        if (targets.isEmpty()) throw StepFailed("I couldn't find those contacts.", "वो कॉन्टैक्ट्स नहीं मिले।")

        // Personalise up front so the WhatsApp UI part runs back-to-back.
        val messages = targets.map { c ->
            val text = if (a.vary) {
                llm.generate(Prompts.vary(a.text, c.name.substringBefore(' ')))
                    ?.trim()?.trim('"')?.takeIf { it.isNotBlank() && it.length < 200 } ?: a.text
            } else a.text
            c to text
        }
        val job: suspend () -> Unit = {
            for ((c, text) in messages) {
                Audit.record(Category.OUTBOUND, "Sent a WhatsApp message", "to ${c.name}", dedupeMs = 0)
                WhatsApp.send(ctx, prefs, c.phone, text)
            }
        }

        if (WhatsApp.canAutomate(ctx)) {
            job()
            Notifications.info(ctx, "Sent \"${a.text}\" to ${targets.joinToString { it.name }}")
        } else {
            // Phone locked or accessibility off: queue it and let you approve with one tap / 👍.
            val id = PendingActions.add(job)
            Notifications.actionable(
                ctx,
                "Ready to send \"${a.text}\" to ${targets.joinToString { it.name }}. Unlock and tap Send (or 👍 in gesture mode).",
                "Send", id
            )
        }
        val missing = a.to.size - targets.size
        return if (missing > 0) Lang.t(ac.lang, "$missing contact(s) not found.", "$missing कॉन्टैक्ट नहीं मिले।") else null
    }

    private suspend fun pay(a: Action.Pay, ac: ActionContext): String {
        val place = if (a.payee.equals("here", true)) places.nearest() else places.find(a.payee)
        if (a.payee.equals("here", true) && place == null) {
            return Lang.t(ac.lang, "You don't seem to be at a saved place.", "आप किसी सेव की हुई जगह पर नहीं लग रहे।")
        }
        val upi = place?.upiId ?: a.payee.takeIf { '@' in it }
            ?: return Lang.t(ac.lang, "I don't have a UPI ID for ${a.payee}. Save it under Places first.",
                "${a.payee} की UPI ID सेव नहीं है। पहले Places में सेव करें।")
        val name = place?.payeeName ?: place?.name ?: upi
        Audit.record(Category.OUTBOUND, "Opened a UPI payment", "to $name${a.amount?.let { " · ₹${it.toInt()}" } ?: ""} (you confirm with PIN/biometric)", dedupeMs = 0)
        Upi.launch(prefs, upi, name, a.amount, a.note)
        val amt = a.amount?.let { " of ${it.toInt()} rupees" } ?: ""
        return Lang.t(ac.lang, "Opening payment$amt to $name. Confirm with your PIN or fingerprint.",
            "$name को${a.amount?.let { " ${it.toInt()} रुपये" } ?: ""} पेमेंट खोल रहा हूँ। पिन या फिंगरप्रिंट से कन्फ़र्म करें।")
    }

    /** Spoken reply for an app/device outcome. Quick device actions (scroll, media keys, Back) succeed silently. */
    private fun say(o: Outcome, ac: ActionContext): String? {
        if (!o.ok) DebugLog.log("ACTION", "✗ ${o.en}")
        return Lang.t(ac.lang, o.en, o.hi).ifBlank { null }
    }

    private fun gestureMode(on: Boolean, ac: ActionContext): String {
        if (on) {
            ctx.startActivity(Intent(ctx, GestureLauncherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            ctx.stopService(Intent(ctx, GestureService::class.java))
        }
        return Lang.t(ac.lang,
            if (on) "Gesture mode on. Show an open palm to start." else "Gesture mode off.",
            if (on) "जेस्चर मोड चालू। शुरू करने के लिए हथेली दिखाइए।" else "जेस्चर मोड बंद।")
    }

    private suspend fun spendQuery(a: Action.SpendQuery, ac: ActionContext): String {
        val total = ledger.spent(a.period, a.category).toInt()
        val (pEn, pHi) = when (a.period) {
            "today" -> "today" to "आज"
            "week" -> "this week" to "इस हफ़्ते"
            "last_month" -> "last month" to "पिछले महीने"
            else -> "this month" to "इस महीने"
        }
        if (a.category != null) {
            return Lang.t(ac.lang, "You spent $total rupees on ${a.category} $pEn.",
                "$pHi ${a.category} पर $total रुपये खर्च हुए।")
        }
        val top = ledger.byCategory(a.period).entries.sortedByDescending { it.value }.take(3)
            .joinToString(", ") { "${it.key} ${it.value.toInt()}" }
        return Lang.t(ac.lang, "You spent $total rupees $pEn. Top: $top.",
            "$pHi कुल $total रुपये खर्च हुए। सबसे ज़्यादा: $top।")
    }
}

/** An expected, explainable failure (e.g. contact not found): stops a chain and is spoken as-is. */
class StepFailed(val en: String, val hi: String) : Exception(en)
