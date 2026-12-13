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

    @Test
    fun diagnosticReportMasksServerIps() {
        val state = DiagnosticsState(
            runId = 1L,
            mode = "raw",
            startedAtMs = 1_700_000_000_000L,
            finishedAtMs = 1_700_000_001_000L,
            steps = listOf(
                DiagStep("server", "Ответ сервера", DiagStepState.FAIL, "Нет ответа от 201.58.186.66:56003")
            ),
            verdict = DiagVerdict(
                code = "no_reply",
                severity = DiagSeverity.ERROR,
                title = "Сервер не отвечает",
                text = "Узел 201.58.186.66 недоступен",
                actions = emptyList(),
                facts = mapOf("server" to "201.58.186.66:56003", "turn" to "195.211.10.5:3478")
            )
        )
        val report = ConnectionDiagnostics.reportText(state)
        assertFalse(report.contains("201.58.186.66"))
        assertFalse(report.contains("195.211.10.5"))
        assertTrue(report.contains("201.***.***.66:56003"))
        assertTrue(report.contains("195.***.***.5:3478"))
    }
}
