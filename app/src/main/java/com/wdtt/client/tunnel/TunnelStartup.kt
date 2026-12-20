package com.wdtt.client

/** One per Go process. A preserved interface alone cannot confirm a new session. */
internal class TunnelStartup(private val expected: ConnectionStep) {
    @Volatile private var localReady = false
    private var firstRequestMs: Long? = null
    val requested get() = firstRequestMs != null

    fun requested(nowMs: Long) {
        if (!requested) firstRequestMs = nowMs
    }

    fun localReady(step: ConnectionStep) {
        if (step == expected) localReady = true
    }

    fun ready(activeWorkers: Int) = localReady && activeWorkers > 0

    fun timedOut(nowMs: Long) = firstRequestMs?.let { nowMs - it >= 25_000L } ?: false
}
