/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.safety

import android.content.Context

/** An installed app as the suggestion list sees it. */
data class AppInfo(val pkg: String, val label: String)

/** What the rest of Skynet asks about protected apps (FR-27). */
interface AppProtection {
    fun isProtected(pkg: String): Boolean
    /** Short name for messages ("BHIM"). */
    fun label(pkg: String): String
}

/**
 * FR-27, pure core: the apps Skynet must never read, tap or type in (banking and UPI apps that refuse
 * to run next to an accessibility service). Skynet steps aside for them instead (see [StepAside]).
 * Not thread-safe on its own; [ProtectedApps] guards the app-wide instance.
 */
class ProtectedAppList private constructor(private val apps: LinkedHashMap<String, String>) : AppProtection {

    override fun isProtected(pkg: String): Boolean = pkg.isNotEmpty() && pkg in apps

    override fun label(pkg: String): String =
        apps[pkg]?.takeIf { it.isNotBlank() } ?: KNOWN[pkg] ?: pkg.substringAfterLast('.')

    fun all(): List<AppInfo> = apps.map { (p, l) -> AppInfo(p, l) }

    fun add(pkg: String, label: String) { if (pkg.isNotBlank()) apps[pkg.trim()] = label.trim() }

    fun remove(pkg: String) { apps.remove(pkg) }

    /**
     * One-tap suggestions among [installed] apps: known UPI / bank apps first, then apps whose package
     * or name looks like a bank or payment app. Only suggestions: nothing is ever added on its own.
     */
    fun suggestions(installed: List<AppInfo>, own: String, max: Int = 8): List<AppInfo> {
        val open = installed.filter { it.pkg != own && !isProtected(it.pkg) }.distinctBy { it.pkg }
        val byPkg = open.associateBy { it.pkg }
        val known = KNOWN.keys.mapNotNull { byPkg[it] }
        val looks = open.filter { it.pkg !in KNOWN && looksFinancial(it) }
        return (known + looks).take(max)
    }

    /**
     * Would this launch put a protected app in front? [resolved] is the activity's package (or the
     * system chooser, or null when nothing is preselected); [handlers] every app that can take it.
     */
    fun launchTouchesProtected(resolved: String?, handlers: List<String>): Boolean = when {
        resolved != null && resolved !in CHOOSERS -> isProtected(resolved)
        else -> handlers.any(::isProtected)
    }

    fun encode(): String = apps.entries.joinToString("\n") { (p, l) -> "$p|${l.replace('\n', ' ').replace('|', ' ')}" }

    companion object {
        const val BHIM = "in.org.npci.upiapp"

        /** Well-known UPI and bank apps in India: suggestion order and readable names. */
        val KNOWN: Map<String, String> = linkedMapOf(
            BHIM to "BHIM",
            "com.phonepe.app" to "PhonePe",
            "com.google.android.apps.nbu.paisa.user" to "Google Pay",
            "net.one97.paytm" to "Paytm",
            "com.sbi.lotusintouch" to "YONO SBI",
            "com.csam.icici.bank.imobile" to "iMobile (ICICI)",
            "com.snapwork.hdfc" to "HDFC Bank",
            "com.axis.mobile" to "Axis Mobile",
            "com.msf.kbank.mobile" to "Kotak",
            "com.bankofbaroda.mconnect" to "Bank of Baroda",
            "com.mobikwik_new" to "MobiKwik",
            "com.dreamplug.androidapp" to "CRED",
        )

        /** The system "Open with" chooser: the owner may still pick a protected app there. */
        private val CHOOSERS = setOf("android", "com.android.intentresolver", "com.google.android.intentresolver")

        private val pkgWord = Regex("(^|[._])(bank\\w*|\\w*bank|upi\\w*|\\w*pay|pay\\w*|netbanking|yono|wallet)($|[._])", RegexOption.IGNORE_CASE)
        private val labelWord = Regex("\\b(bank|banking|upi|pay|netbanking|yono|wallet)\\b|बैंक", RegexOption.IGNORE_CASE)
        private val notFinancial = Regex("\\b(play|display|player|replay|playstore)\\b", RegexOption.IGNORE_CASE)

        private fun looksFinancial(a: AppInfo): Boolean =
            (pkgWord.containsMatchIn(a.pkg) || labelWord.containsMatchIn(a.label)) && !notFinancial.containsMatchIn(a.label)

        fun defaults() = ProtectedAppList(linkedMapOf(BHIM to "BHIM"))

        /** null = never saved (the defaults); "" = the owner removed everything. */
        fun decode(s: String?): ProtectedAppList {
            if (s == null) return defaults()
            val m = LinkedHashMap<String, String>()
            s.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                m[line.substringBefore('|').trim()] = line.substringAfter('|', "").trim()
            }
            return ProtectedAppList(m)
        }
    }
}

/**
 * The app-wide protected-app list, saved in app-private preferences. Works without [init]
 * (defaults only) so pure code and JVM tests can ask it.
 */
object ProtectedApps : AppProtection {
    private const val PREF = "banking_mode"
    private const val KEY = "protected_apps"

    @Volatile private var list: ProtectedAppList = ProtectedAppList.defaults()
    @Volatile private var app: Context? = null
    private val lock = Any()

    fun init(ctx: Context) = synchronized(lock) {
        val c = ctx.applicationContext
        app = c
        list = ProtectedAppList.decode(c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null))
    }

    override fun isProtected(pkg: String) = list.isProtected(pkg)
    override fun label(pkg: String) = list.label(pkg)
    fun all(): List<AppInfo> = list.all()
    fun suggestions(installed: List<AppInfo>, own: String) = list.suggestions(installed, own)
    fun launchTouchesProtected(resolved: String?, handlers: List<String>) = list.launchTouchesProtected(resolved, handlers)

    fun add(pkg: String, label: String) = edit { it.add(pkg, label) }
    fun remove(pkg: String) = edit { it.remove(pkg) }

    private fun edit(change: (ProtectedAppList) -> Unit) = synchronized(lock) {
        val next = ProtectedAppList.decode(list.encode()).also(change)
        list = next
        app?.getSharedPreferences(PREF, Context.MODE_PRIVATE)?.edit()?.putString(KEY, next.encode())?.apply()
    }
}
