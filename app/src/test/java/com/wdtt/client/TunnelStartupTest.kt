package com.wdtt.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelStartupTest {
    @Test fun activeRelaysWithoutAndroidVpnAreNotProtection() {
        val startup = TunnelStartup(ConnectionStep.RAW)
        assertFalse(startup.ready(27, true))
        startup.localReady(ConnectionStep.SOCKS)
        assertFalse(startup.ready(27, true))
        startup.localReady(ConnectionStep.RAW)
        assertFalse(startup.ready(27, true))
        startup.onEngineLine("[READY] Поток работает")
        assertFalse(startup.ready(27, true))
        startup.onEngineLine("[RAW_LINK] UP")
        assertFalse(startup.ready(27, false))
        assertFalse(startup.ready(0, true))
        assertTrue(startup.ready(27, true))
        assertFalse(TunnelStartup(ConnectionStep.RAW).ready(27, true))
    }

    @Test fun localEndpointMustMatchTheSelectedMode() {
        for (step in listOf(ConnectionStep.VPN, ConnectionStep.SOCKS)) {
            val startup = TunnelStartup(step)
            startup.localReady(ConnectionStep.RAW)
            assertFalse(startup.ready(1, true))
            startup.localReady(step)
            assertTrue(startup.ready(1, true))
        }
    }

    @Test fun readinessIsScopedToCurrentSessionAndTransport() {
        val raw = TunnelStartup(ConnectionStep.RAW)
        raw.onEngineLine("[RAW_LINK] UP")
        assertFalse(raw.ready(27, true))
        raw.localReady(ConnectionStep.RAW)
        assertTrue(raw.ready(27, true))
        val next = TunnelStartup(ConnectionStep.RAW)
        next.localReady(ConnectionStep.RAW)
        assertFalse(next.ready(27, true))
        assertFalse(next.ready(1, false, direct = true))
        assertTrue(next.ready(1, true, direct = true))
        val wg = TunnelStartup(ConnectionStep.VPN)
        wg.localReady(ConnectionStep.VPN)
        assertFalse(wg.ready(27, false))
        val proxy = TunnelStartup(ConnectionStep.SOCKS)
        proxy.localReady(ConnectionStep.SOCKS)
        assertTrue(proxy.ready(1, false))
    }

    @Test fun subscriptionResetUsesOnlyTheMatchingEndpoint() {
        val url = "https://storage.yandexcloud.net/moschata/sub/example-01_test.json"
        org.junit.Assert.assertEquals("https://201.58.182.65/sub/example-01_test/unbind",
            ProfileUnbindHelper.endpoint(url + "?format=json"))
        org.junit.Assert.assertEquals("https://example.org/sub/example/unbind",
            ProfileUnbindHelper.endpoint("https://example.org/sub/example/?format=json"))
        for (invalid in listOf(url.replace("moschata","other"), url.replace("https:", "http:"),
            url.replace("net/","net.example.org/"), url.replace("example-01_test", "../other"),
            url.replace("example-01_test","%2fother"), url.replace("storage.", "user@storage."))) {
            org.junit.Assert.assertNull(ProfileUnbindHelper.endpoint(invalid))
        }
    }

    @Test fun retriesDoNotExtendStartupIndefinitely() {
        val startup = TunnelStartup(ConnectionStep.RAW)
        assertFalse(startup.timedOut(60_000))
        startup.requested(60_000)
        // Repeat the observed failure for two minutes of simulated time.
        for (elapsed in 0L..120_000L step 1_000L) {
            if (elapsed % 3_000L == 0L) startup.requested(60_000L + elapsed)
            assertFalse(startup.ready(27, true))
            assertTrue(startup.timedOut(60_000L + elapsed) == (elapsed >= 25_000L))
        }
        assertFalse(TunnelStartup(ConnectionStep.RAW).timedOut(180_000))
    }
}
