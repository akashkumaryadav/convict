/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.skynet.jarvis.core.DebugLog
import java.util.concurrent.ConcurrentHashMap

/** What an app can be asked to do via standard Android intents (discovered, not hardcoded). */
data class Capabilities(
    val search: ComponentName? = null,          // android.intent.action.SEARCH
    val webSearch: ComponentName? = null,       // android.intent.action.WEB_SEARCH
    val playFromSearch: ComponentName? = null,  // MEDIA_PLAY_FROM_SEARCH
    val sendText: ComponentName? = null,        // ACTION_SEND text/plain
    val viewWeb: Boolean = false,               // opens https links (deep links)
) {
    fun summary() = listOfNotNull(
        "search".takeIf { search != null }, "web_search".takeIf { webSearch != null },
        "play_from_search".takeIf { playFromSearch != null }, "share_text".takeIf { sendText != null },
        "links".takeIf { viewWeb },
    ).joinToString().ifEmpty { "launch only" }
}

/** A name resolved to something launchable. */
sealed interface Resolved {
    val label: String
    data class App(val entry: AppEntry, val score: Int) : Resolved { override val label get() = entry.label }
    /** Generic role ("browser", "camera", "dialer") → whichever app handles it on this phone. */
    data class Role(val intent: Intent, override val label: String) : Resolved
}

/**
 * Every launchable app on the phone, indexed for instant name matching. Built once in the background
 * (~100–300 ms for a few hundred apps), then kept fresh on package add/remove/update and locale change.
 */
class AppIndex private constructor(private val ctx: Context) {
    private val pm: PackageManager = ctx.packageManager
    @Volatile private var matcher: AppMatcher? = null
    private val caps = ConcurrentHashMap<String, Capabilities>()

    fun matcher(): AppMatcher = matcher ?: synchronized(this) { matcher ?: build().also { matcher = it } }

    fun refreshAsync() {
        Thread({ val m = build(); synchronized(this) { matcher = m } }, "skynet-appindex").apply { isDaemon = true }.start()
    }

    private fun build(): AppMatcher {
        val t0 = SystemClock.elapsedRealtime()
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString().trim(), it.activityInfo.name) }
            .distinctBy { it.pkg to it.label }
        val m = AppMatcher(apps)
        DebugLog.log("APPS", "Indexed ${apps.size} apps in ${SystemClock.elapsedRealtime() - t0} ms")
        return m
    }

    /** Name as spoken (any script) → app or role. */
    fun resolve(name: String): Resolved? {
        val t0 = SystemClock.elapsedRealtimeNanos()
        val best = matcher().match(name)
        val result: Resolved? = if (best != null && best.score >= STRONG) {
            Resolved.App(best.app, best.score)
        } else {
            role(name) ?: best?.let { Resolved.App(it.app, it.score) }
        }
        DebugLog.log("APPS", "\"$name\" → ${result?.label ?: "no match"}${(result as? Resolved.App)?.let { " (${it.score})" } ?: ""} in ${(SystemClock.elapsedRealtimeNanos() - t0) / 1000} µs")
        return result
    }

    fun candidates(name: String, n: Int = 5) = matcher().candidates(name, n)

    fun launchIntent(r: Resolved): Intent? = when (r) {
        is Resolved.App -> (pm.getLaunchIntentForPackage(r.entry.pkg)
            ?: r.entry.activity?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(r.entry.pkg, it) })
        is Resolved.Role -> Intent(r.intent)
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun capabilities(pkg: String): Capabilities = caps.getOrPut(pkg) {
        fun first(i: Intent): ComponentName? {
            @Suppress("DEPRECATION")
            val ri = pm.queryIntentActivities(i.setPackage(pkg), 0).firstOrNull { it.activityInfo.exported } ?: return null
            return ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
        }
        Capabilities(
            search = first(Intent(Intent.ACTION_SEARCH)),
            webSearch = first(Intent(Intent.ACTION_WEB_SEARCH)),
            playFromSearch = first(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)),
            sendText = first(Intent(Intent.ACTION_SEND).setType("text/plain")),
            viewWeb = first(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE)) != null,
        ).also { DebugLog.log("APPS", "$pkg can: ${it.summary()}") }
    }

    /** Apps that can play a spoken query directly (music/video players), for "play X" with no app named. */
    fun playersForSearch(): List<String> {
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH), 0)
            .filter { it.activityInfo.exported }.map { it.activityInfo.packageName }.distinct()
    }

    /** Packages that are home screens (searching "here" on a launcher means a web search instead). */
    val launchers: Set<String> by lazy {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()
    }

    fun label(pkg: String): String =
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    // --- Generic roles: whatever app on this phone handles the job ---

    private class RoleDef(val names: List<String>, val label: String, val intent: () -> Intent) {
        val keys = names.map(Fuzzy::key)
    }

    private val roles = listOf(
        RoleDef(listOf("browser", "internet", "web browser", "web"), "Browser") {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://")).addCategory(Intent.CATEGORY_BROWSABLE)
        },
        RoleDef(listOf("camera"), "Camera") { Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA) },
        RoleDef(listOf("dialer", "dial pad", "phone", "keypad"), "Phone") { Intent(Intent.ACTION_DIAL) },
        RoleDef(listOf("messages", "sms", "messaging", "text messages"), "Messages") { selector(Intent.CATEGORY_APP_MESSAGING) },
        RoleDef(listOf("maps", "map", "navigation"), "Maps") { selector(Intent.CATEGORY_APP_MAPS) },
        RoleDef(listOf("email", "mail", "inbox"), "Email") { selector(Intent.CATEGORY_APP_EMAIL) },
        RoleDef(listOf("music", "music player"), "Music") { selector(Intent.CATEGORY_APP_MUSIC) },
        RoleDef(listOf("gallery", "photos", "pictures"), "Gallery") { selector(Intent.CATEGORY_APP_GALLERY) },
        RoleDef(listOf("calendar"), "Calendar") { selector(Intent.CATEGORY_APP_CALENDAR) },
        RoleDef(listOf("contacts"), "Contacts") { selector(Intent.CATEGORY_APP_CONTACTS) },
        RoleDef(listOf("calculator"), "Calculator") { selector(Intent.CATEGORY_APP_CALCULATOR) },
        RoleDef(listOf("files", "file manager", "my files"), "Files") { selector(Intent.CATEGORY_APP_FILES) },
        RoleDef(listOf("app store", "store", "play store"), "App store") { selector(Intent.CATEGORY_APP_MARKET) },
        RoleDef(listOf("settings"), "Settings") { Intent(Settings.ACTION_SETTINGS) },
        RoleDef(listOf("clock", "alarm", "alarms"), "Clock") { Intent(AlarmClock.ACTION_SHOW_ALARMS) },
    )

    private fun selector(category: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category)

    private fun role(name: String): Resolved.Role? {
        val q = Fuzzy.key(AppMatcher.clean(name))
        val def = roles.maxByOrNull { d -> d.keys.maxOf { Fuzzy.score(q, it) } } ?: return null
        if (def.keys.maxOf { Fuzzy.score(q, it) } < 85) return null
        val intent = def.intent()
        @Suppress("DEPRECATION")
        if (pm.resolveActivity(intent, 0) == null) return null
        return Resolved.Role(intent, def.label)
    }

    // --- Search helpers ---

    fun searchIntent(c: Capabilities, query: String): Intent? {
        val comp = c.search ?: c.webSearch ?: return null
        val action = if (c.search != null) Intent.ACTION_SEARCH else Intent.ACTION_WEB_SEARCH
        return Intent(action).setComponent(comp).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun playIntent(c: Capabilities, query: String): Intent? = c.playFromSearch?.let {
        Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setComponent(it)
            .putExtra(SearchManager.QUERY, query)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** System-wide web search (default assistant/search app), used when no app is named. */
    fun webSearchIntent(query: String): Intent {
        val i = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        @Suppress("DEPRECATION")
        return if (pm.resolveActivity(i, 0) != null) i
        else Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            i.data?.schemeSpecificPart?.let { caps.remove(it) }
            if (i.action == Intent.ACTION_LOCALE_CHANGED) caps.clear()
            refreshAsync()
        }
    }

    companion object {
        /** Above this, a label match beats a generic role ("Camera" app vs camera role). */
        const val STRONG = 80

        @Volatile private var instance: AppIndex? = null

        fun get(ctx: Context): AppIndex = instance ?: synchronized(this) {
            instance ?: AppIndex(ctx.applicationContext).also { idx ->
                instance = idx
                val pkgFilter = IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addAction(Intent.ACTION_PACKAGE_CHANGED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addDataScheme("package")
                }
                ContextCompat.registerReceiver(idx.ctx, idx.receiver, pkgFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
                ContextCompat.registerReceiver(idx.ctx, idx.receiver, IntentFilter(Intent.ACTION_LOCALE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
                // Warm up off the main thread so the first command doesn't pay for label loading.
                Thread({ idx.matcher() }, "skynet-appindex-warm").apply { isDaemon = true }.start()
            }
        }
    }
}
