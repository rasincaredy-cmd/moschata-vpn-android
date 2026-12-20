package com.wdtt.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelStartupTest {
    @Test fun activeRelaysWithoutAndroidVpnAreNotProtection() {
        val startup = TunnelStartup(ConnectionStep.RAW)
        assertFalse(startup.ready(27))
        startup.localReady(ConnectionStep.SOCKS)
        assertFalse(startup.ready(27))
        startup.localReady(ConnectionStep.RAW)
        assertFalse(startup.ready(0))
        assertTrue(startup.ready(27))
        assertFalse(TunnelStartup(ConnectionStep.RAW).ready(27))
    }

    @Test fun localEndpointMustMatchTheSelectedMode() {
        for (step in listOf(ConnectionStep.VPN, ConnectionStep.SOCKS)) {
            val startup = TunnelStartup(step)
            startup.localReady(ConnectionStep.RAW)
            assertFalse(startup.ready(1))
            startup.localReady(step)
            assertTrue(startup.ready(1))
        }
    }

    @Test fun retriesDoNotExtendStartupIndefinitely() {
        val startup = TunnelStartup(ConnectionStep.RAW)
        assertFalse(startup.timedOut(60_000))
        startup.requested(60_000)
        // Repeat the observed failure for two minutes of simulated time.
        for (elapsed in 0L..120_000L step 1_000L) {
            if (elapsed % 3_000L == 0L) startup.requested(60_000L + elapsed)
            assertFalse(startup.ready(27))
            assertTrue(startup.timedOut(60_000L + elapsed) == (elapsed >= 25_000L))
        }
        assertFalse(TunnelStartup(ConnectionStep.RAW).timedOut(180_000))
    }
}
