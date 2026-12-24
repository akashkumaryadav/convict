/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.widget.LinearLayout
import com.skynet.jarvis.actions.A11y
import com.skynet.jarvis.context.CapMode
import com.skynet.jarvis.context.Home
import com.skynet.jarvis.context.MemoryPressure
import com.skynet.jarvis.context.Thermal
import com.skynet.jarvis.context.LocationControl
import com.skynet.jarvis.context.Plan
import com.skynet.jarvis.context.PowerEngine
import com.skynet.jarvis.context.Situation
import com.skynet.jarvis.context.WakeMode
import com.skynet.jarvis.context.WifiFingerprint
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.mono
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import com.skynet.jarvis.voice.JarvisService
import com.skynet.jarvis.voice.WakeWordDetector
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Setup → Battery: what the power engine sees, what's running and why, and its modes. */
fun Screen.batteryCard(root: LinearLayout) = root.card(accentTop = Neo.ACCENT) {
    val prefs = g.prefs
    label("Battery")
    muted("Skynet runs only what the moment needs, from cheap signals (screen, charger, headphones, home Wi-Fi) — never GPS polling.")
    val now = column()
    val car = column()
    scope.launch {
        combine(PowerEngine.situation, PowerEngine.plan) { s, p -> s to p }.collect { (s, p) ->
            renderPower(now, s, p)
            car.removeAllViews()
            val name = s.btAudioName?.takeIf { PowerEngine.running }
            val marked = name != null && prefs.carDevices.any { it.equals(name, true) }
            if (name != null && (!s.carAudio || marked)) {
                car.pop(if (marked) "\"$name\" is not my car" else "\"$name\" is my car", Style.SECONDARY, compact = true) {
                    PowerEngine.markCar(name, !marked)
                    host.toast(if (!marked) "Got it — connecting to $name means a trip" else "OK, $name is not a car")
                }
            }
        }
    }

    text("Wake word", 14f, Neo.TEXT, Neo.medium)
    val modes = listOf(WakeMode.SMART, WakeMode.ALWAYS, WakeMode.SCREEN_ON)
    chips(modes.map { it.label }, modes.indexOf(prefs.wakeMode)) { prefs.wakeMode = modes[it]; PowerEngine.replan() }
    muted("Smart: listens while the screen is on, and with the screen off only when charging, in the car or with headphones. " +
        "The Talk button and unlocking always work. Quiet audio never reaches the recognizer in any mode.")

    text("AI model after screen off", 14f, Neo.TEXT, Neo.medium)
    val mins = listOf(2, 10, 30)
    chips(mins.map { "$it min" }, mins.indexOf(prefs.llmIdleMinutes).coerceAtLeast(1)) { prefs.llmIdleMinutes = mins[it]; PowerEngine.replan() }
    muted("Freed from memory after this long with the screen off (kept while charging). Reloads in the background when you say \"Convict\".")

    text("Gesture camera", 14f, Neo.TEXT, Neo.medium)
    chips(listOf("Pause face down", "Keep on"), if (prefs.gesturePauseFaceDown) 0 else 1) { prefs.gesturePauseFaceDown = it == 0; PowerEngine.replan() }
    muted("Always released while the screen is off. Gesture mode ends itself after 10 min without a hand.")

    text("Location assistant", 14f, Neo.TEXT, Neo.medium)
    chips(listOf("Ask when leaving home", "Off"), if (prefs.locationAssistant) 0 else 1) { prefs.locationAssistant = it == 0 }
    chips(listOf("Suggest off at home", "Never suggest"), if (prefs.locationSuggestOff) 0 else 1) { prefs.locationSuggestOff = it == 0 }
    muted("Leaving home (Wi-Fi lost + walking, or car connects) with location off and place triggers saved → Skynet asks to turn it on, " +
        "and turns it back off when you're home. Location you turned on yourself is never switched off automatically.")

    val home = muted("")
    fun showHome() {
        val homes = WifiFingerprint.decodeAll(prefs.homeWifi)
        home.text = if (homes.isEmpty()) "Home Wi-Fi: not set — tap below while connected at home."
        else "Home Wi-Fi: remembered (${homes.joinToString { it.strength }} fingerprint). No location used."
    }
    showHome()
    pop("I'm home now — remember this Wi-Fi", Style.LIGHT, compact = true) { host.toast(PowerEngine.rememberHome(host)); showHome() }
    pop("Forget home Wi-Fi", Style.SECONDARY, compact = true) { PowerEngine.forgetHome(); showHome() }

    if (LocationControl.canControl(host)) muted("Direct location control: on (adb permission granted).", 0)
    else muted("Without it, Skynet opens the location settings for you. For one-tap on/off, run once from a computer:\n${A11y.ADB_GRANT}", 0)
}

private fun renderPower(box: LinearLayout, s: Situation, p: Plan) = with(box) {
    removeAllViews()
    if (!PowerEngine.running) {
        status(null, "Power engine idle — starts with listening or gesture mode")
        return@with
    }
    val where = when (s.home) {
        Home.AT_HOME -> "home"
        Home.AWAY -> "away" + (PowerEngine.presence()?.let { if (it.name == "LEAVING") " (just left Wi-Fi)" else "" } ?: "")
        Home.UNKNOWN -> "home Wi-Fi not set"
    }
    val bits = listOfNotNull(
        where, if (s.screenOn) "screen on" else "screen off", if (s.charging) "charging" else "on battery",
        "headphones".takeIf { s.headphones }, "car".takeIf { s.carAudio }, "face down".takeIf { s.faceDown },
        "location ${if (s.locationOn) "on" else "off"}",
        "thermal ${s.thermal.name.lowercase()}".takeIf { s.thermal > Thermal.NONE },
        "memory ${s.memory.name.lowercase()}".takeIf { s.memory > MemoryPressure.NORMAL },
        "battery saver".takeIf { s.powerSave }, "battery low".takeIf { s.batteryLow },
    )
    mono("Now: " + bits.joinToString(" · "))
    // FR-26: what the phone's heat, memory or battery is holding back right now, and why.
    p.caps.values.filter { it.mode != CapMode.RUN }.forEach { status(if (it.mode == CapMode.PAUSED) false else null, it.en) }
    status(p.wakeWord && JarvisService.running, "Wake word — ${if (!JarvisService.running) "service off" else p.wakeWhy}")
    val total = WakeWordDetector.framesTotal.get()
    if (total > 200) muted("Voice gate: recognizer ran on ${(WakeWordDetector.framesDecoded.get() * 100 / total)}% of audio", 4)
    status(p.llmResident, "AI model — ${p.llmWhy}")
    status(if (GestureService.running) p.gestures else null, "Gesture camera — ${if (GestureService.running) p.gesturesWhy else "gesture mode off"}")
    status(p.geofences, "Geofences — ${p.geofencesWhy}${if (p.geofences) " (${PowerEngine.geofencesRegistered})" else ""}")
}
