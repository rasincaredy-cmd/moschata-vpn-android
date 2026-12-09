package com.wdtt.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamsAndAutoTuneTest {
    @Test
    fun teamsWorkersClampedAndMultipleOfNine() {
        assertEquals(9, SettingsStore.teamsWorkers(1))
        assertEquals(9, SettingsStore.teamsWorkers(14))
        assertEquals(18, SettingsStore.teamsWorkers(18))
        assertEquals(54, SettingsStore.teamsWorkers(81))
        assertEquals(54, SettingsStore.maxWorkers(accountMode = false, hashCount = 1, teams = true))
    }

    @Test
    fun unifiedObfsNormalizedCorrectly() {
        assertEquals("unified", SettingsStore.normalizeObfsMode("unified"))
        assertEquals("video", SettingsStore.normalizeObfsMode("VIDEO"))
        assertEquals("audio", SettingsStore.normalizeObfsMode(null))
        assertTrue(SettingsStore.obfsModeDisplay("unified").contains("OPUS + H.264"))
    }

    @Test
    fun autoTunerCoversRawWgDirectTcpUdp() {
        val candidates = BypassAutoTuner.defaultCandidates()
        assertTrue(candidates.size >= 5)
        assertTrue(candidates.any { it.connectionMode == SettingsStore.CONNECTION_MODE_RAWTUN && it.turnTransport == "udp" })
        assertTrue(candidates.any { it.connectionMode == SettingsStore.CONNECTION_MODE_RAWTUN && it.turnTransport == "tcp" })
        assertTrue(candidates.any { it.connectionMode == SettingsStore.CONNECTION_MODE_VPN && it.turnTransport == "tcp" })
        assertTrue(candidates.any { it.noDtls && it.turnTransport == "tcp" })
    }

    @Test
    fun vkTeamsSkipsInteractiveVkAccountLogin() {
        assertFalse(TunnelManager.requiresVkAccountLogin("teams"))
        assertFalse(TunnelManager.requiresVkAccountLogin("TEAMS"))
        assertFalse(TunnelManager.requiresVkAccountLogin("anonymous"))
        assertFalse(TunnelManager.requiresVkAccountLogin(null))
        assertTrue(TunnelManager.requiresVkAccountLogin("account"))
        assertTrue(TunnelManager.requiresVkAccountLogin("Account"))
    }
}
