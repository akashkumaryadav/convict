package com.skynet.jarvis.core

import android.app.Application

class JarvisApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        Notifications.createChannels(this)
        graph = Graph(this)
    }

    companion object {
        lateinit var instance: JarvisApp
            private set
        val graph: Graph get() = instance.graph
    }
}
