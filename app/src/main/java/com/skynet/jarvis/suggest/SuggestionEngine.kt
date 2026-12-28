/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.suggest

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.context.Capability
import com.skynet.jarvis.context.PowerEngine
import com.skynet.jarvis.context.PresenceTracker
import com.skynet.jarvis.context.Situation
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Graph
import com.skynet.jarvis.core.KillSwitch
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Routines
import com.skynet.jarvis.exec.Approval
import com.skynet.jarvis.exec.Request
import com.skynet.jarvis.exec.Risk
import com.skynet.jarvis.exec.Source
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleJson
import com.skynet.jarvis.rules.Trigger
import com.skynet.jarvis.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Proactive suggestions, on the phone only. Sources:
 *  a) habits from Skynet's own activity log ([HabitLog] → [HabitDetector]),
 *  b) routine nudges (you usually say "movie night" on Fridays around 21:00),
 *  c) context events from the power engine (home arrive/leave, headphones, car, charging at night),
 *  d) opt-in calendar: a meeting starting in ≤ 10 min → Do Not Disturb until it ends.
 * Surfaces: Home → "For you" cards ([cards]) and, for time-sensitive ones, a quiet notification
 * (max 3/day, never in quiet hours — [SuggestionPolicy]).
 *
 * Battery: no polling. Analysis runs on app open and when an alarm fires (at most every few hours);
 * the next alarm is one inexact alarm at the next habit time (or a non-waking re-check for calendars).
 * The kill switch disables the receiver and cancels the alarm.
 */
object SuggestionEngine {
    const val ACTION_ALARM = "com.skynet.jarvis.suggest.ALARM"
    const val ACTION_DO = "com.skynet.jarvis.suggest.DO"
    const val ACTION_NOT_NOW = "com.skynet.jarvis.suggest.NOT_NOW"
    const val ACTION_NEVER = "com.skynet.jarvis.suggest.NEVER"
    const val EXTRA_ID = "suggestion_id"

    const val REASON_APP_OPEN = "app open"
    const val REASON_SETUP = "setup"

    private const val ANALYZE_EVERY_MS = 3 * 3600_000L
    private const val APP_OPEN_MIN_GAP_MS = 10 * 60_000L
    private const val CARD_LEAD_MIN = 90
    private const val CARD_LAG_MIN = 30
    private const val NOTIFY_LEAD_MIN = 20
    private const val NOTIFY_LAG_MIN = 15
    private const val CONTEXT_TTL_MS = 30 * 60_000L
    private const val CALENDAR_RECHECK_MS = 3 * 3600_000L
    private const val MAX_CARDS = 4

    enum class Choice { DO, ROUTINE, NOT_NOW, NEVER }

    private var graph: Graph? = null
    private lateinit var app: Context
    lateinit var log: HabitLog
        private set

    private val _cards = MutableStateFlow<List<Suggestion>>(emptyList())
    val cards: StateFlow<List<Suggestion>> = _cards.asStateFlow()

    private val mutex = Mutex()
    @Volatile private var habits: List<Habit> = emptyList()
    @Volatile private var habitsAt = 0L
    @Volatile private var nextMeetingAt: Long? = null

    private val zone get() = ZoneId.systemDefault()
    private val listSer = ListSerializer(Suggestion.serializer())
    private val mapSer = MapSerializer(String.serializer(), Long.serializer())

    fun bind(g: Graph) {
        graph = g
        app = g.app
        log = HabitLog(app)
        // Off the caller's thread (typed commands run on the UI thread): the log is a small file.
        g.coordinator.onExecuted = { action -> g.scope.launch(Dispatchers.IO) { log.command(listOf(action), true) } }
        Routines.onRoutineRan = { r -> g.scope.launch(Dispatchers.IO) { log.routine(r.id, Routines.name(r), r.actions) } }
        g.scope.launch {
            var prev: Situation? = null
            PowerEngine.situation.collect { s ->
                val p = prev
                prev = s
                // The engine's first reading isn't a change ("headphones were already in").
                if (p != null && p != Situation() && PowerEngine.running) onSituation(p, s)
            }
        }
        g.scope.launch { PowerEngine.presenceChanges.collect { onPresence(it) } }
    }

    private fun sp() = app.getSharedPreferences("suggest", Context.MODE_PRIVATE)

    // ── persisted state ──

    private fun never(): Set<String> = sp().getStringSet("never", emptySet())!!.toSet()
    private fun snoozed(): Map<String, Long> = readMap("snoozed")
    private fun notified(): Map<String, Long> = readMap("notified")
    private fun sent(): List<Long> = sp().getString("sent", "")!!.split(',').mapNotNull { it.toLongOrNull() }
    private fun live(): List<Suggestion> =
        runCatching { RuleJson.decodeFromString(listSer, sp().getString("live", "[]")!!) }.getOrDefault(emptyList())

    private fun readMap(k: String): Map<String, Long> =
        runCatching { RuleJson.decodeFromString(mapSer, sp().getString(k, "{}")!!) }.getOrDefault(emptyMap())

    private fun writeMap(k: String, m: Map<String, Long>) {
        val now = System.currentTimeMillis()
        val pruned = m.filterValues { now - it < 8L * 24 * 3600_000 || it > now }
        sp().edit().putString(k, RuleJson.encodeToString(mapSer, pruned)).apply()
    }

    private fun saveLive(list: List<Suggestion>) {
        val now = System.currentTimeMillis()
        sp().edit().putString("live", RuleJson.encodeToString(listSer, list.filter { now < it.expiresAt }.takeLast(12))).apply()
    }

    /** Setup → "Show blocked suggestions again". */
    fun resetNever() { sp().edit().remove("never").remove("snoozed").apply() }

    fun neverCount() = never().size

    /** The activity log for the Memory screen (FR-18): deleting an entry also drops the habits learned from it. */
    val habitStore: HabitStore = object : HabitStore {
        override fun all(): List<LogEntry> = if (::log.isInitialized) log.all() else emptyList()
        override fun delete(entry: LogEntry) { log.delete(entry); habits = emptyList(); habitsAt = 0L }
        override fun clear() = forgetLearned()
    }

    /** Setup → "Forget what Skynet learned". */
    fun forgetLearned() {
        log.clear(); habits = emptyList(); habitsAt = 0L
        sp().edit().remove("live").apply()
        _cards.value = emptyList()
    }

    // ── analysis ──

    suspend fun refresh(reason: String) = withContext(Dispatchers.IO) {
        mutex.withLock { refreshLocked(reason) }
    }

    private suspend fun refreshLocked(reason: String) {
        val g = graph ?: return
        if (KillSwitch.isOff(app)) { _cards.value = emptyList(); cancelAlarm(app); return }
        val prefs = g.prefs
        val now = System.currentTimeMillis()
        val entries = log.all()
        val stale = now - habitsAt > ANALYZE_EVERY_MS || (reason == REASON_APP_OPEN && now - habitsAt > APP_OPEN_MIN_GAP_MS)
        if (stale) {
            habits = HabitDetector.detect(entries, now, zone)
            habitsAt = now
            DebugLog.log("SUGGEST", "analysed ${entries.size} log entries ($reason): ${habits.size} habit(s)" +
                habits.joinToString("") { "\n  · ${it.label} — ${it.explain()}" })
        }
        val rules = g.ruleStore.all()
        val habitCards = habits.asSequence()
            .filter { HabitDetector.isDue(it, now, zone, CARD_LEAD_MIN, CARD_LAG_MIN) }
            .filter { !HabitDetector.doneToday(it, entries, now, zone) }
            .filter { h -> rules.none { r -> r.enabled && r.trigger is Trigger.Time && HabitLog.keyOf(r.actions) == h.key } }
            .mapNotNull { fromHabit(it, now, rules) }
            .toList()

        if (prefs.suggestCalendar) calendar(now)

        val never = never()
        val snoozed = snoozed()
        val all = (live() + habitCards).distinctBy { it.id }
            .filter { SuggestionPolicy.canShow(it, now, never, snoozed) }
            .sortedByDescending { it.timeSensitive }
        // FR-26: hot phone → proactive suggestions pause (the reason shows in Setup → Battery).
        val allowed = PowerEngine.plan.value.allows(Capability.SUGGESTIONS)
        _cards.value = if (prefs.proactiveCards && allowed) all.take(MAX_CARDS) else emptyList()
        // You're looking at the app (open / Setup): the cards are enough, no notification on top.
        val inApp = reason == REASON_APP_OPEN || reason == REASON_SETUP
        if (prefs.proactiveNotifications && allowed && !inApp) all.filter { it.timeSensitive }.forEach { notifyIfAllowed(it, now) }
        scheduleNext(now)
    }

    private fun fromHabit(h: Habit, now: Long, rules: List<Rule>): Suggestion? {
        val today = LocalDate.now(zone)
        val at = today.atStartOfDay(zone).plusMinutes(h.minute.toLong()).toInstant().toEpochMilli()
        val sensitiveNow = HabitDetector.isDue(h, now, zone, NOTIFY_LEAD_MIN, NOTIFY_LAG_MIN)
        if (h.kind == LogEntry.KIND_ROUTINE) {
            val rule = rules.firstOrNull { it.id == h.ruleId && it.enabled } ?: return null
            return Suggestion(
                id = "routine:${rule.id}", title = "Start \"${Routines.name(rule)}\"?", detail = h.explain(),
                actions = rule.actions, source = Suggestion.SOURCE_ROUTINE, timeSensitive = sensitiveNow,
                createdAt = now, expiresAt = at + CARD_LAG_MIN * 60_000L,
            )
        }
        val id = "habit:" + Integer.toHexString(h.key.hashCode())
        return Suggestion(
            id = id, title = h.label.replaceFirstChar { it.uppercase() } + "?", detail = h.explain(),
            actions = h.actions, routine = h.asTimeTrigger(), source = Suggestion.SOURCE_HABIT,
            timeSensitive = sensitiveNow, createdAt = now, expiresAt = at + CARD_LAG_MIN * 60_000L,
        )
    }

    // ── calendar (opt-in) ──

    private fun calendar(now: Long) {
        val meetings = CalendarSource.upcoming(app, now - 2 * 60_000L, now + 12 * 3600_000L)
        nextMeetingAt = meetings.firstOrNull { it.begin - 10 * 60_000L > now }?.begin
        val soon = meetings.filter { it.begin - now <= 10 * 60_000L && it.end > now }
        if (soon.isEmpty()) return
        val nm = app.getSystemService(NotificationManager::class.java)
        if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return // DND already on
        val add = soon.map { m ->
            val end = Instant.ofEpochMilli(m.end).atZone(zone)
            val begin = Instant.ofEpochMilli(m.begin).atZone(zone)
            val until = "%d:%02d".format(end.hour, end.minute)
            Suggestion(
                id = "cal:${m.id}:${m.begin}", neverKey = "cal",
                title = "Turn on Do Not Disturb until $until?",
                detail = "Because \"${m.title.take(40)}\" starts at %d:%02d (from your calendar)".format(begin.hour, begin.minute),
                actions = listOf(Action.SystemCmd("dnd_on")),
                followUp = Rule(
                    description = "Turn off Do Not Disturb at $until (after a meeting)",
                    trigger = Trigger.Time(end.hour, end.minute, "once"),
                    actions = listOf(Action.SystemCmd("dnd_off")),
                ),
                source = Suggestion.SOURCE_CALENDAR, timeSensitive = true,
                createdAt = now, expiresAt = m.begin + 5 * 60_000L,
            )
        }
        saveLive((live() + add).distinctBy { it.id })
    }

    // ── context events (c) ──

    private fun onSituation(p: Situation, s: Situation) {
        if (graph == null) return
        if (KillSwitch.isOff(app)) return
        if (!p.headphones && s.headphones) {
            log.event(Events.HEADPHONES)
            offer(learned(Events.HEADPHONES) ?: resumeSuggestion())
        }
        if (!p.carAudio && s.carAudio) {
            log.event(Events.CAR)
            learned(Events.CAR)?.let(::offer)
        }
        if (!p.charging && s.charging) {
            val h = LocalTime.now(zone).hour
            val nm = app.getSystemService(NotificationManager::class.java)
            if ((h >= 21 || h < 2) && nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
                offer(Suggestion(
                    id = "ctx:night_charge:${LocalDate.now(zone)}", neverKey = "ctx:night_charge",
                    title = "Charging for the night — turn on Do Not Disturb?",
                    detail = "Because the phone just started charging late in the evening",
                    actions = listOf(Action.SystemCmd("dnd_on")), source = Suggestion.SOURCE_CONTEXT,
                    timeSensitive = true, createdAt = System.currentTimeMillis(),
                    expiresAt = System.currentTimeMillis() + CONTEXT_TTL_MS,
                ))
            }
        }
    }

    private fun onPresence(c: PresenceTracker.Change) {
        val g = graph ?: return
        if (KillSwitch.isOff(app)) return
        val key = if (c == PresenceTracker.Change.ARRIVED_HOME) Events.ARRIVED_HOME else Events.LEFT_HOME
        log.event(key)
        learned(key)?.let { offer(it); return }
        if (c == PresenceTracker.Change.ARRIVED_HOME) g.scope.launch {
            // A routine that is obviously about home ("I'm home", "ghar aa gaya").
            val r = g.ruleStore.all().firstOrNull { r ->
                r.enabled && (r.trigger as? Trigger.Phrase)?.phrases?.any { Regex("\\b(home|ghar)\\b|घर", RegexOption.IGNORE_CASE).containsMatchIn(it) } == true
            } ?: return@launch
            offer(Suggestion(
                id = "ctx:home_routine:${r.id}", neverKey = "ctx:home_routine:${r.id}",
                title = "Welcome home — start \"${Routines.name(r)}\"?", detail = "Because you just got home (home Wi-Fi connected)",
                actions = r.actions, source = Suggestion.SOURCE_CONTEXT, timeSensitive = true,
                createdAt = System.currentTimeMillis(), expiresAt = System.currentTimeMillis() + CONTEXT_TTL_MS,
            ))
        }
    }

    private fun learned(event: String): Suggestion? {
        val now = System.currentTimeMillis()
        val h = HabitDetector.afterEvent(log.all(), event, now, zone).firstOrNull() ?: return null
        val title = if (h.kind == LogEntry.KIND_ROUTINE) "Start \"${h.label}\"?" else h.label.replaceFirstChar { it.uppercase() } + "?"
        val id = "ctx:${event.removePrefix("ctx:")}:" + Integer.toHexString(h.key.hashCode())
        return Suggestion(
            id = id, title = title, detail = h.explain(), actions = h.actions, source = Suggestion.SOURCE_CONTEXT,
            timeSensitive = true, createdAt = now, expiresAt = now + CONTEXT_TTL_MS,
        )
    }

    private val mediaApp = Regex("youtube|spotify|music|saavn|gaana|wynk|netflix|prime|hotstar|podcast|audible|yt", RegexOption.IGNORE_CASE)

    /** Headphones in: resume the media app you used last (from the log), or just press play. */
    private fun resumeSuggestion(): Suggestion {
        val now = System.currentTimeMillis()
        val lastApp = log.all().asReversed().asSequence()
            .filter { now - it.t < 3L * 24 * 3600_000 }
            .flatMap { it.actions.asSequence() }
            .mapNotNull { (it as? Action.OpenApp)?.name?.takeIf { n -> mediaApp.containsMatchIn(n) } }
            .firstOrNull()
        val title = when {
            lastApp == null -> "Resume what you were playing?"
            Regex("youtube", RegexOption.IGNORE_CASE).containsMatchIn(lastApp) -> "Resume your last $lastApp video?"
            else -> "Resume $lastApp?"
        }
        return Suggestion(
            id = "ctx:headphones_resume", neverKey = "ctx:headphones_resume", title = title,
            detail = "Because headphones just connected" + (lastApp?.let { " and you last played $it" } ?: ""),
            actions = listOfNotNull(lastApp?.let { Action.OpenApp(it) }, Action.Media("play")),
            source = Suggestion.SOURCE_CONTEXT, timeSensitive = true, createdAt = now, expiresAt = now + CONTEXT_TTL_MS,
        )
    }

    /** A context suggestion appears now: card + (rate-limited) notification. */
    private fun offer(s: Suggestion) {
        val g = graph ?: return
        g.scope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (s.neverKey in never()) return@withLock
                DebugLog.log("SUGGEST", "context: ${s.title} — ${s.detail}")
                saveLive((live().filterNot { it.id == s.id } + s))
            }
            refresh("context")
        }
    }

    // ── acting on a suggestion ──

    fun find(id: String): Suggestion? = _cards.value.firstOrNull { it.id == id } ?: live().firstOrNull { it.id == id }

    /**
     * @param confirm asks you before sensitive steps (calls…); notification buttons pass `{ false }` —
     *   they never offer "Do it" for those.
     * @return a short result line for the UI, or null.
     */
    suspend fun act(id: String, choice: Choice, confirm: suspend (String) -> Boolean = { false }): String? {
        val g = graph ?: return null
        val s = find(id) ?: return null
        Notifications.cancel(app, notifId(id))
        val result: String? = when (choice) {
            Choice.DO -> {
                // A readable list of the steps was just approved in the app; a notification button gets the card.
                val approval = if (Risk.needsReview(s.actions)) { if (!confirm(s.title)) return null; Approval.Given } else Approval.Card()
                Audit.record(Category.OTHER, "Suggestion acted: ${s.title}", s.detail, dedupeMs = 0)
                val day = LocalDate.now(zone).toString()
                val r = g.coordinator.run(Request(Source.SUGGESTION, Rule(actions = s.actions), id = "suggest:${s.id}:$day",
                    title = s.title, approval = approval, learn = true))
                if (r.ok) s.followUp?.let { g.ruleEngine.save(it) }
                r.reply.ifBlank { null }
            }
            Choice.ROUTINE -> {
                val t = s.routine ?: return null
                val rule = Rule(trigger = t, actions = s.actions, once = false)
                g.ruleEngine.save(rule)
                Audit.record(Category.OTHER, "Suggestion made a routine: ${Describe.rule(rule)}", dedupeMs = 0)
                "Saved: ${Describe.rule(rule)}"
            }
            Choice.NOT_NOW -> {
                val tomorrow = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                writeMap("snoozed", snoozed() + (s.id to tomorrow))
                null
            }
            Choice.NEVER -> {
                sp().edit().putStringSet("never", never() + s.neverKey).apply()
                DebugLog.log("SUGGEST", "never again: ${s.neverKey}")
                null
            }
        }
        if (choice == Choice.DO || choice == Choice.ROUTINE) {
            writeMap("snoozed", snoozed() + (s.id to LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()))
        }
        mutex.withLock { saveLive(live().filterNot { it.id == s.id }) }
        _cards.value = _cards.value.filterNot { it.id == s.id }
        return result
    }

    // ── notifications ──

    private fun notifId(id: String) = 0x5000 + (id.hashCode() and 0x0FFF)

    private fun notifyIfAllowed(s: Suggestion, now: Long) {
        val prefs = graph?.prefs ?: return
        if (!SuggestionPolicy.canNotify(s, now, sent(), never(), notified(), prefs.quietStartMin, prefs.quietEndMin, zone = zone)) return
        // Keep it findable for its buttons even if the process restarts.
        saveLive((live().filterNot { it.id == s.id } + s))
        val sentList = (sent() + now).takeLast(20)
        sp().edit().putString("sent", sentList.joinToString(",")).apply()
        writeMap("notified", notified() + (s.id to now))

        fun pi(action: String, req: Int) = PendingIntent.getBroadcast(
            app, req, Intent(app, SuggestionReceiver::class.java).setAction(action).putExtra(EXTRA_ID, s.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val base = notifId(s.id) * 4
        val open = PendingIntent.getActivity(app, base, Intent(app, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(app, Notifications.CH_SUGGEST)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(s.title)
            .setContentText(s.detail)
            .setStyle(Notification.BigTextStyle().bigText(s.detail))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setTimeoutAfter((s.expiresAt - now).coerceIn(60_000L, 2 * 3600_000L))
        // Sensitive steps (calls…) are only ever run from the app, after you confirm.
        if (!Risk.needsReview(s.actions)) b.addAction(Notification.Action.Builder(null, "Do it", pi(ACTION_DO, base + 1)).build())
        else b.addAction(Notification.Action.Builder(null, "Open", open).build())
        b.addAction(Notification.Action.Builder(null, "Not now", pi(ACTION_NOT_NOW, base + 2)).build())
        b.addAction(Notification.Action.Builder(null, "Never", pi(ACTION_NEVER, base + 3)).build())
        app.getSystemService(NotificationManager::class.java).notify(notifId(s.id), b.build())
        DebugLog.log("SUGGEST", "notified (${SuggestionPolicy.sentToday(sentList, now, zone)}/${SuggestionPolicy.MAX_PER_DAY} today): ${s.title}")
    }

    // ── scheduling (one alarm, inexact) ──

    private fun alarmPi(ctx: Context, flags: Int = PendingIntent.FLAG_UPDATE_CURRENT) = PendingIntent.getBroadcast(
        ctx, 0x5EED, Intent(ctx, SuggestionReceiver::class.java).setAction(ACTION_ALARM), PendingIntent.FLAG_IMMUTABLE or flags,
    )

    private fun scheduleNext(now: Long) {
        val prefs = graph?.prefs ?: return
        val am = app.getSystemService(AlarmManager::class.java)
        val pi = alarmPi(app)
        val notify = prefs.proactiveNotifications
        val habitAt = if (notify) habits.mapNotNull { HabitDetector.nextDue(it, now + 60_000L, zone, NOTIFY_LEAD_MIN) }
            .filter { t -> Instant.ofEpochMilli(t).atZone(zone).let { !SuggestionPolicy.inQuietHours(it.hour * 60 + it.minute, prefs.quietStartMin, prefs.quietEndMin) } }
            .minOrNull() else null
        val meetingAt = if (notify && prefs.suggestCalendar) nextMeetingAt?.minus(10 * 60_000L)?.takeIf { it > now } else null
        val at = listOfNotNull(habitAt, meetingAt).minOrNull()
        when {
            at != null -> am.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60_000L, pi)
            // Calendar on: re-check now and then, only while the phone is awake anyway (never wakes it).
            prefs.suggestCalendar -> am.set(AlarmManager.RTC, now + CALENDAR_RECHECK_MS, pi)
            else -> am.cancel(pi)
        }
    }

    /** Kill switch. */
    fun cancelAlarm(ctx: Context) {
        runCatching { ctx.getSystemService(AlarmManager::class.java).cancel(alarmPi(ctx.applicationContext)) }
    }
}

/** The suggestion alarm and notification buttons. Disabled by the kill switch. */
class SuggestionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (KillSwitch.isOff(context)) return
        val pending = goAsync()
        val g = com.skynet.jarvis.core.JarvisApp.graph
        g.scope.launch {
            try {
                when (intent.action) {
                    SuggestionEngine.ACTION_ALARM -> {
                        com.skynet.jarvis.core.Power.count(com.skynet.jarvis.core.PowerFeature.SUGGESTIONS)
                        SuggestionEngine.refresh("alarm")
                    }
                    else -> {
                        val id = intent.getStringExtra(SuggestionEngine.EXTRA_ID) ?: return@launch
                        val choice = when (intent.action) {
                            SuggestionEngine.ACTION_DO -> SuggestionEngine.Choice.DO
                            SuggestionEngine.ACTION_NEVER -> SuggestionEngine.Choice.NEVER
                            else -> SuggestionEngine.Choice.NOT_NOW
                        }
                        val r = SuggestionEngine.act(id, choice)
                        if (choice == SuggestionEngine.Choice.DO && r != null && r.contains("didn't work")) Notifications.info(context, r)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
