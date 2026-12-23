/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.Manifest
import android.content.Intent
import android.widget.LinearLayout
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.MeterView
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.add
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.input
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.text
import com.skynet.jarvis.voice.JarvisService
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalTime

class HomeScreen(host: MainActivity) : Screen(host) {

    override fun build(root: LinearLayout): Unit = with(root) {
        label(greeting())
        h1("Say “Convict”")
        muted("or tap below  ·  English · हिन्दी · Hinglish", 22)

        pop("Tap to talk") {
            host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { JarvisService.start(host, talk = true) }
        }

        val listen = pop("", Style.SECONDARY) {
            if (JarvisService.running) host.stopService(Intent(host, JarvisService::class.java))
            else host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { JarvisService.start(host) }
        }
        val gestures = pop("", Style.SECONDARY, bottomDp = 8) {
            if (GestureService.running) host.stopService(Intent(host, GestureService::class.java))
            else host.withPermissions(arrayOf(Manifest.permission.CAMERA)) {
                host.startForegroundService(Intent(host, GestureService::class.java))
            }
        }
        pop("Gesture map", Style.SECONDARY, compact = true, bottomDp = 22) { host.openGestures() }
        scope.launch {
            while (isActive) {
                listen.label = when {
                    !JarvisService.running -> "○ Not listening — tap to start"
                    com.skynet.jarvis.voice.VoiceSession.conversationOpen -> "● Conversation open — just speak"
                    else -> "● Listening — tap to stop"
                }
                gestures.label = if (GestureService.running) "✋ Gestures on — tap to stop" else "✋ Gestures off — tap to start"
                delay(700)
            }
        }

        card(accentTop = Neo.ACCENT) {
            label("Ask Skynet")
            val q = input("“kitna kharcha hua is mahine?”")
            val answer = text("", 15f, Neo.TEXT, bottomDp = 10)
            pop("Send", Style.LIGHT, compact = true, bottomDp = 0) {
                val t = q.text.toString().trim()
                if (t.isEmpty()) return@pop
                answer.text = "…"
                scope.launch {
                    answer.text = g.router.handle(t) { question -> answer.text = "$question  → auto-yes (typed)"; "yes" }
                }
            }
        }

        card {
            label("Spent this month")
            val value = text("—", 32f, Neo.TEXT, Neo.bold, bottomDp = 4)
            val sub = muted("", 10)
            val meter = MeterView(context).also { add(it, 6) }
            scope.launch {
                val spent = g.ledger.spent("month")
                val budget = g.budget.budget(null)
                value.text = Neo.rupees(spent)
                if (budget != null) {
                    meter.set(spent, budget)
                    val pct = (100 * spent / budget).toInt()
                    sub.text = "$pct% of ${Neo.rupees(budget)} budget"
                } else {
                    meter.visibility = android.view.View.GONE
                    sub.text = "No budget set — Money tab"
                }
            }
        }

        card {
            label("Automations")
            val list = column()
            pop("See all", Style.SECONDARY, compact = true, bottomDp = 0) { host.go(MainActivity.TAB_RULES) }
            scope.launch {
                g.ruleStore.observe().collect { rules ->
                    list.removeAllViews()
                    if (rules.isEmpty()) list.muted("None yet. Try: “every day at 7 send good morning to Rahul”.")
                    rules.take(3).forEach { r -> list.text("→  ${Describe.rule(r)}", 14f, bottomDp = 10) }
                }
            }
        }
        text("Skynet ${com.skynet.jarvis.BuildConfig.VERSION_NAME}  ·  ${com.skynet.jarvis.core.Author.COPYRIGHT}",
            11f, Neo.FAINT, bottomDp = 4).gravity = android.view.Gravity.CENTER
    }

    private fun greeting(): String = when (LocalTime.now().hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..21 -> "Good evening"
        else -> "Up late"
    }
}
