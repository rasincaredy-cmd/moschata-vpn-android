package com.wdtt.client

/** One per Go process. A preserved interface alone cannot confirm a new session. */
internal class TunnelStartup(private val expected: ConnectionStep) {
    @Volatile private var localReady = false
    private var rawReply = false
    private var firstRequestMs: Long? = null
    val requested get() = firstRequestMs != null

    fun requested(nowMs: Long) {
        if (!requested) firstRequestMs = nowMs
    }

    fun localReady(step: ConnectionStep) {
        if (step == expected) localReady = true
    }

    fun onEngineLine(line: String) {
        if (expected == ConnectionStep.RAW && line == "[RAW_LINK] UP") rawReply = true
    }

    // AmneziaWG publishes active=1 only after its own successful handshake.
    fun ready(activeWorkers: Int, interfaceUp: Boolean, direct: Boolean = false): Boolean {
        if (!localReady || activeWorkers <= 0) return false
        return when (expected) {
            ConnectionStep.SOCKS -> true
            ConnectionStep.RAW -> interfaceUp && (direct || rawReply)
            ConnectionStep.VPN -> interfaceUp
            else -> false
        }
    }

    fun timedOut(nowMs: Long) = firstRequestMs?.let { nowMs - it >= 25_000L } ?: false
}
