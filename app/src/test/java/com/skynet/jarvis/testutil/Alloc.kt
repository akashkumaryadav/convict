/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.testutil

/**
 * Bytes allocated by this thread while [block] runs, or null when the JVM can't say.
 * Unit tests compile against android.jar (no java.lang.management): the MXBean is reached reflectively.
 * Warm [block] up first (JIT, class loading), then measure many iterations.
 */
object Alloc {
    private val bean = runCatching { Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null) }.getOrNull()
    private val getter = runCatching {
        Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
    }.getOrNull()

    /** Primitive int argument: a plain `(Int) -> Unit` would box every iteration's index. */
    fun interface Body { fun run(i: Int) }

    fun bytes(warmup: Int = 2_000, iterations: Int = 10_000, block: Body): Long? {
        val b = bean ?: return null
        val g = getter ?: return null
        val id = Thread.currentThread().id
        var i = 0
        while (i < warmup) block.run(i++)
        val before = g.invoke(b, id) as Long
        i = 0
        while (i < iterations) block.run(i++)
        return (g.invoke(b, id) as Long) - before
    }
}
