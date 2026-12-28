/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.content.Context
import com.skynet.jarvis.actions.ActionExecutor
import com.skynet.jarvis.brain.CommandRouter
import com.skynet.jarvis.brain.LlmBrain
import com.skynet.jarvis.brain.RuleCompiler
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.data.AppDatabase
import com.skynet.jarvis.data.RoomReceiptSink
import com.skynet.jarvis.events.Places
import com.skynet.jarvis.exec.ActionLedger
import com.skynet.jarvis.exec.AndroidProbe
import com.skynet.jarvis.exec.Coordinator
import com.skynet.jarvis.exec.PrefsLedgerStore
import com.skynet.jarvis.finance.BudgetWatcher
import com.skynet.jarvis.finance.Finance
import com.skynet.jarvis.finance.Ledger
import com.skynet.jarvis.models.ModelManager
import com.skynet.jarvis.net.Net
import com.skynet.jarvis.net.NetLogDatabase
import com.skynet.jarvis.rules.RuleControl
import com.skynet.jarvis.rules.RuleEngine
import com.skynet.jarvis.rules.RuleStore
import com.skynet.jarvis.rules.Scheduler
import com.skynet.jarvis.voice.Speaker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hand-wired dependency graph. One instance per process, owned by [JarvisApp]. */
class Graph(context: Context) {
    val app: Context = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val prefs = Prefs(app)
    val db = AppDatabase.get(app)
    val events = EventBus(scope)

    val memory = Memory(app, db.aliasDao())
    val places = Places(app, db.placeDao())
    val speaker = Speaker(app, prefs)
    val llm = LlmBrain(app, scope).also {
        // FR-38: image input only for a Gemma 3n model and only when the owner turned icon descriptions on.
        it.visionWanted = prefs.agentVision && com.skynet.jarvis.vision.VisionGate.isVisionModel(prefs.llmName)
    }

    val ruleStore = RuleStore(db.ruleDao())
    val scheduler = Scheduler(app)
    /** Pause / resume / delete routines and automations (FR-23). */
    val ruleControl = RuleControl(ruleStore, scheduler) { Audit.record(Category.OTHER, it, dedupeMs = 0) }
    val ledger = Ledger(db.txnDao())
    val budget = BudgetWatcher(app, prefs, ledger, speaker)
    val finance = Finance(ledger, budget, llm, events)

    /** FR-39/40: learned skills (Room, one writer thread), matched before the grammar and the LLM. */
    val skillStore = com.skynet.jarvis.skills.SkillStore(db.skillDao(), CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)))
    val skills = com.skynet.jarvis.skills.SkillLibrary(
        skillStore,
        foreground = { com.skynet.jarvis.actions.JarvisAccessibilityService.instance?.foregroundPackage?.takeIf { it.isNotBlank() } },
        appLabel = { pkg -> runCatching { com.skynet.jarvis.os.AppIndex.get(app).label(pkg) }.getOrNull()?.takeIf { it.isNotBlank() } },
        log = { DebugLog.log("SKILL", it) },
    )

    val actions = ActionExecutor(app, prefs, memory, places, speaker, llm, ledger, budget, ruleStore)
    val ruleEngine: RuleEngine = RuleEngine(ruleStore, actions, scheduler, places, ledger, prefs) { coordinator }
    /** The one way Skynet acts: voice, typed, routines, automations, suggestions and gestures. */
    val coordinator = Coordinator(
        executor = actions, probe = AndroidProbe(app), ledger = ActionLedger(PrefsLedgerStore(app)),
        // FR-21: receipts survive restarts; one writer thread keeps the writes in order.
        receipts = RoomReceiptSink(db.receiptDao(), CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))),
        saver = ruleEngine, scope = scope,
        planner = com.skynet.jarvis.exec.Planner(skills = skills), skillFeedback = skills,
    ).apply {
        // FR-22: structured JSON lines, redacted unless Debug → "Show private details".
        trace = { e -> DebugLog.log("EXEC", e.toJson(redact = true, names = DebugLog.privateNames), e.toJson(redact = false)) }
        // Stop also drops anything waiting for a 👍 (queued WhatsApp sends).
        addStopHook { PendingActions.clear() }
        addStopHook { com.skynet.jarvis.core.Resources.releaseAll("stop") } // FR-25
    }
    /** Inspect, correct and delete what Skynet remembers (FR-18). */
    val memoryStore = MemoryStore(
        db.aliasDao(), db.placeDao(), ruleControl, coordinator.receipts,
        access = { if (Audit.ready) Audit.dao() else null },
        habitStore = com.skynet.jarvis.suggest.SuggestionEngine.habitStore,
        onPlacesChanged = { places.registerAll() },
        note = { Audit.record(Category.OTHER, it, dedupeMs = 0) },
        skills = skills,
    )
    val compiler = RuleCompiler(llm, memory, places)
    val router = CommandRouter(compiler, coordinator, skills = skills, watchMe = { com.skynet.jarvis.skills.DemoSession.watchMe })

    // The only network access in the app: model downloads, every request logged.
    val netLog = NetLogDatabase.get(app).dao()
    val net = Net(netLog)
    val models = ModelManager(app, net, prefs, llm, speaker::onNeuralVoiceChanged) { voiceId.modelChanged() }
    /** FR-41 Voice ID: model on demand, voiceprint encrypted on the phone only. */
    val voiceId by lazy { com.skynet.jarvis.voice.SpeakerVerifier(app, prefs) }

    init {
        Replies.bind(prefs)
        scope.launch { runCatching { DebugLog.privateNames = memory.all().map { it.displayName }.toSet() } }
        events.subscribe { ruleEngine.onEvent(it) }
        events.subscribe { if (it is Event.PlaceEntered) places.onEntered(it.place) }
        com.skynet.jarvis.rules.Routines.bind(ruleStore, scope)
        // FR-31/32/33: the agent cursor + takeover checkpoint before each screen act; session hooks.
        com.skynet.jarvis.os.Screen.visualizer = com.skynet.jarvis.ui.cursor.AgentVisualizer(coordinator) { prefs.agentCursor }
        coordinator.sessionHooks = com.skynet.jarvis.ui.cursor.AgentSession(app) { coordinator }
        com.skynet.jarvis.suggest.SuggestionEngine.bind(this)
        scope.launch { skillStore.load() }
        actions.onScreenGoalCompleted = { goal, pkg, steps -> skills.onGoalCompleted(goal, pkg, com.skynet.jarvis.skills.SkillSteps.fromAgent(steps)) }
        com.skynet.jarvis.skills.DemoSession.bind(skills, app)
    }
}
