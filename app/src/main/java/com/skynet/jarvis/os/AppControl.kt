/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import android.content.Context
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Replies
import kotlinx.coroutines.delay

/** Result of an app/device operation, with the spoken reply in English and Hindi. */
data class Outcome(val ok: Boolean, val en: String, val hi: String, val refused: Boolean = false) {
    companion object {
        fun ok(en: String, hi: String) = Outcome(true, en, hi)
        fun fail(en: String, hi: String) = Outcome(false, en, hi)
    }
}

/**
 * Universal app control: open any installed app, search inside it, play something in it, tap / type /
 * scroll on whatever is on screen. Prefers Android intents the app declares (instant, reliable),
 * and falls back to driving the UI through the accessibility service.
 */
class AppControl(private val ctx: Context, val apps: AppIndex, val device: DeviceControl) {

    suspend fun open(name: String, query: String? = null): Outcome {
        val r = apps.resolve(name)
        if (r == null) {
            if (!query.isNullOrBlank()) return webSearch("$query $name")
            // Maybe it's a tab/section of the current app ("open Subscriptions").
            if (Screen.available) {
                val t = Screen.tap(name, timeoutMs = 600)
                if (t is Screen.TapResult.Tapped) return Outcome.ok(Replies.p.opened("en", t.label), Replies.p.opened("hi", t.label))
            }
            return Outcome.fail("I couldn't find an app called $name.", "$name नाम का ऐप नहीं मिला।")
        }
        if (query.isNullOrBlank()) return launch(r)
        return searchIn(r, query)
    }

    private fun launch(r: Resolved): Outcome {
        val intent = apps.launchIntent(r) ?: return Outcome.fail("${r.label} can't be opened.", "${r.label} खुल नहीं सकता।")
        device.launch(intent)
        Audit.record(Category.OTHER, "Opened an app", r.label, dedupeMs = 5_000)
        if (!Screen.available) return Outcome.ok(
            "Opening ${r.label}. If it didn't open: " + com.skynet.jarvis.actions.A11y.explain(com.skynet.jarvis.core.JarvisApp.instance),
            "${r.label} खोल रहा हूँ। न खुले तो Accessibility में Skynet चालू करें।",
        )
        return Outcome.ok(Replies.p.opening("en", r.label), Replies.p.opening("hi", r.label))
    }

    /** Search inside a specific app: its declared search intent if any (verified on screen), else its search box. */
    suspend fun searchIn(r: Resolved, query: String): Outcome {
        val done = Outcome.ok(Replies.p.searching("en", query, r.label), Replies.p.searching("hi", query, r.label))
        val pkg = (r as? Resolved.App)?.entry?.pkg
        if (pkg != null) {
            val si = apps.searchIntent(apps.capabilities(pkg), query)
            if (si != null) {
                DebugLog.log("SCREEN", "search via intent ${si.component?.flattenToShortString()}")
                device.launch(si)
                if (!Screen.available) return done
                Screen.waitForApp(pkg, 4_000)
                if (Screen.waitFor(2_500) { c -> true.takeIf { c.snap.pkg == pkg && Screen.shows(c, query) } } != null) return done
                DebugLog.log("SCREEN", "intent search not visible; using the app's search box")
                return if (Screen.searchHere(query)) done
                else Outcome.ok("Opened ${r.label} with $query.", "${r.label} में $query खोला।")
            }
        }
        launch(r)
        if (!Screen.available) return Outcome.fail(
            "Opened ${r.label}. Turn on Skynet in Accessibility so I can search inside apps.",
            "${r.label} खोला। ऐप के अंदर खोजने के लिए Accessibility में Skynet चालू करें।",
        )
        if (pkg != null) Screen.waitForApp(pkg) else delay(1_200)
        return if (Screen.searchHere(query)) done
        else Outcome.fail("Opened ${r.label}, but I couldn't find its search box.", "${r.label} खोला, पर उसका सर्च बॉक्स नहीं मिला।")
    }

    /** "search X" with no app: the app in front if it has a search box, else a web search. */
    suspend fun searchHere(query: String): Outcome {
        val fg = JarvisAccessibilityService.instance?.foregroundPackage.orEmpty()
        val realApp = fg.isNotBlank() && fg != ctx.packageName && fg !in apps.launchers && !JarvisAccessibilityService.isOverlayPackage(fg)
        if (realApp && Screen.available && Screen.searchHere(query)) {
            return Outcome.ok(Replies.p.searching("en", query), Replies.p.searching("hi", query))
        }
        return webSearch(query)
    }

    fun webSearch(query: String): Outcome {
        device.launch(apps.webSearchIntent(query))
        return Outcome.ok(Replies.p.webSearch("en", query), Replies.p.webSearch("hi", query))
    }

    /** Play [query] ("" = anything) in [appName], or in a player that can play by name. */
    suspend fun play(query: String, appName: String?): Outcome {
        val fg = JarvisAccessibilityService.instance?.foregroundPackage.orEmpty()
        val entry: AppEntry
        if (appName != null) {
            entry = (apps.resolve(appName) as? Resolved.App)?.entry
                ?: return Outcome.fail("I couldn't find an app called $appName.", "$appName नाम का ऐप नहीं मिला।")
        } else {
            val players = apps.playersForSearch()
            val pkg = players.firstOrNull { it == fg } ?: players.firstOrNull()
            if (pkg == null) return if (query.isBlank()) media("play") else searchHere(query)
            entry = AppEntry(pkg, apps.label(pkg))
        }
        val what = query.ifBlank { "music" }
        apps.playIntent(apps.capabilities(entry.pkg), query)?.let {
            DebugLog.log("SCREEN", "play via MEDIA_PLAY_FROM_SEARCH in ${entry.pkg}")
            device.launch(it)
            return Outcome.ok(Replies.p.playing("en", what, entry.label), Replies.p.playing("hi", what, entry.label))
        }
        if (query.isBlank()) { launch(Resolved.App(entry, 100)); return media("play") }
        val s = searchIn(Resolved.App(entry, 100), query)
        if (!s.ok) return s
        delay(800)
        val hit = Screen.waitFor(4_000) { ScreenMatcher.nthItem(it.snap, 1) }
            ?: return Outcome.ok("Searched $query on ${entry.label}; pick a result.", "${entry.label} पर $query खोजा; कोई नतीजा चुनें।")
        Screen.click(hit.first, hit.second)
        return Outcome.ok(Replies.p.playing("en", what, entry.label), Replies.p.playing("hi", what, entry.label))
    }

    suspend fun tap(target: String, goal: String = target): Outcome = when (val t = Screen.tap(target, goal)) {
        is Screen.TapResult.Tapped -> Outcome.ok(Replies.p.tapped("en", t.label.take(40)), Replies.p.tapped("hi", t.label.take(40)))
        is Screen.TapResult.Refused -> Outcome(false,
            "I didn't press \"${t.label.take(40)}\" because you didn't ask for that. Say it explicitly if you want it.",
            "\"${t.label.take(40)}\" नहीं दबाया, क्योंकि आपने वो नहीं कहा था।",
            refused = true,
        )
        Screen.TapResult.NotFound -> Outcome.fail("I can't see $target on the screen.", "स्क्रीन पर $target नहीं दिखा।")
    }

    suspend fun type(text: String, submit: Boolean): Outcome =
        if (Screen.type(text, submit)) Outcome.ok(Replies.p.typed("en", submit), Replies.p.typed("hi", submit))
        else Outcome.fail("There's no text field on the screen.", "स्क्रीन पर लिखने की जगह नहीं है।")

    suspend fun scroll(direction: String): Outcome {
        Screen.scroll(direction)
        return Outcome(true, "", "")
    }

    fun media(command: String): Outcome {
        device.media(command)
        return Outcome(true, "", "")
    }

    fun system(command: String): Outcome {
        val err = device.system(command) ?: return Outcome(true, "", "")
        return Outcome.fail(err, err)
    }
}
