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
import com.skynet.jarvis.data.AppDatabase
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
import com.skynet.jarvis.rules.RuleEngine
import com.skynet.jarvis.rules.RuleStore
import com.skynet.jarvis.rules.Scheduler
import com.skynet.jarvis.voice.Speaker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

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
    val llm = LlmBrain(app, scope)

    val ruleStore = RuleStore(db.ruleDao())
    val scheduler = Scheduler(app)
    val ledger = Ledger(db.txnDao())
    val budget = BudgetWatcher(app, prefs, ledger, speaker)
    val finance = Finance(ledger, budget, llm, events)

    val actions = ActionExecutor(app, prefs, memory, places, speaker, llm, ledger, budget, ruleStore)
    val ruleEngine: RuleEngine = RuleEngine(ruleStore, actions, scheduler, places, ledger, prefs) { coordinator }
    /** The one way Skynet acts: voice, typed, routines, automations, suggestions and gestures. */
    val coordinator = Coordinator(
        executor = actions, probe = AndroidProbe(app), ledger = ActionLedger(PrefsLedgerStore(app)),
        saver = ruleEngine, scope = scope,
    ).apply {
        trace = { DebugLog.log("EXEC", it) }
        // Stop also drops anything waiting for a 👍 (queued WhatsApp sends).
        addStopHook { PendingActions.clear() }
        addStopHook { com.skynet.jarvis.core.Resources.releaseAll("stop") } // FR-25
    }
    val compiler = RuleCompiler(llm, memory, places)
    val router = CommandRouter(compiler, coordinator)

    // The only network access in the app: model downloads, every request logged.
    val netLog = NetLogDatabase.get(app).dao()
    val net = Net(netLog)
    val models = ModelManager(app, net, prefs, llm, speaker::onNeuralVoiceChanged)

    init {
        Replies.bind(prefs)
        events.subscribe { ruleEngine.onEvent(it) }
        events.subscribe { if (it is Event.PlaceEntered) places.onEntered(it.place) }
        com.skynet.jarvis.rules.Routines.bind(ruleStore, scope)
        com.skynet.jarvis.suggest.SuggestionEngine.bind(this)
    }
}
