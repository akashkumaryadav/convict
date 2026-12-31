/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.app.Application
import com.skynet.jarvis.audit.AccessWatcher
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.AuditDatabase
import com.skynet.jarvis.net.NetConsent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class JarvisApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.skynet.jarvis.ui.neo.Neo.init(this) // bundled fonts (Ember design language)
        Power.init(this) // FR-43: battery accounting per feature (observes core/Resources; nothing scheduled)
        Notifications.createChannels(this)
        graph = Graph(this)
        Audit.init(this, AuditDatabase.get(this).dao(), graph.scope)
        AccessWatcher.install(this) // Android reports every private-data access by this app
        com.skynet.jarvis.safety.BankingMode.init(this) // FR-27…29: protected apps list; idle until one is in use
        com.skynet.jarvis.agent.TaskUi.install(this) // live task card + ongoing notification (idle until a task runs)
        graph.scope.launch { delay(5_000); NetConsent.checkTraffic(graph.netLog) }
    }

    /** FR-26: memory pressure feeds the power policy (the AI model also unloads itself on critical). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.skynet.jarvis.context.PowerEngine.onTrimMemory(level)
    }

    companion object {
        lateinit var instance: JarvisApp
            private set
        val graph: Graph get() = instance.graph
    }
}
