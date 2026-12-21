package com.wdtt.client

import com.wdtt.client.detector.WhiteListDetector
import org.junit.Assert.*
import org.junit.Test

class DirectRulesTest {
    @Test fun everyProbeHasAnEditableServiceWithoutBrowsers() {
        val defaults = DirectRules()
        val hosts = WhiteListDetector.DEFAULT_WHITELIST_PROBES.map { java.net.URI(it).host }
        assertEquals(hosts, defaults.groups.map { it.sites.first() })
        assertTrue(defaults.groups.all { it.apps.isNotEmpty() })
        assertTrue(defaults.sites.all { BypassRoutes.validRule(it) && '*' !in it })
        assertTrue(defaults.apps.none { Regex("browser|chrome|firefox|opera|edge|webview").containsMatchIn(it) })
        assertFalse("ru.yandex.searchplugin" in defaults.apps)
        assertTrue(defaults.apps.containsAll(listOf("com.vkontakte.android", "ru.rostel", "ru.yandex.taxi")))
        assertEquals(defaults.apps.size, defaults.groups.sumOf { it.apps.size })
    }

    @Test fun editsPreserveCustomEntriesAndWhitelist() {
        val manual = DirectRules(manualSites = listOf("example.org"), manualApps = setOf("org.example"))
        val edited = manual.copy(disabled = setOf("group/vk.ru", "app/ru.rostel", "site/ya.ru"))
        assertFalse("com.vkontakte.android" in edited.apps)
        assertFalse("vk.com" in edited.sites)
        assertFalse("ru.rostel" in edited.apps)
        assertFalse("ya.ru" in edited.sites)
        assertTrue("yandex.ru" in edited.sites)
        for (rules in listOf(edited.copy(presets = false), edited.copy(onlySelected = true))) {
            assertEquals(manual.manualApps, rules.apps)
            assertEquals(manual.manualSites, rules.sites)
            assertFalse(rules.copy(enabled = false).hasExceptions)
        }
        assertFalse(manual.copy(enabled = false).hasExceptions)
        assertTrue(manual.copy(onlySelected = true).whitelist)
    }

    @Test fun addressNormalization() {
        assertEquals("vk.ru", BypassRoutes.normalizeRuleInput("https://VK.RU:443/user?ref=abc"))
        assertEquals("10.11.0.0/16", BypassRoutes.normalizeRuleInput("10.11.0.0/16"))
        assertFalse(BypassRoutes.validRule("10.11.0.0/33"))
        assertFalse(BypassRoutes.validRule("0.0.0.0/0"))
        assertFalse(BypassRoutes.validRule("https://person@example.org"))
        assertFalse(BypassRoutes.validRule("*.ru"))
    }

    @Test fun onlyResolvedIpsAndExplicitSubnetsAreExcluded() {
        val rules = DirectRules(manualSites = listOf("example.org", "10.11.0.0/16", "missing.test"))
        val result = BypassRoutes.buildRoutes(rules.raw) {
            if (it == "missing.test") emptySet()
            else setOf(BypassRoutes.parseCidr(if (it == "example.org") "192.0.2.2" else "203.0.113.1")!!)
        }
        assertEquals(listOf("missing.test"), result.unresolved)
        assertFalse(result.truncated)
        val prefixes = result.allowedIps.split(", ").map { BypassRoutes.parseCidr(it)!! }
        fun tunneled(ip: String) = prefixes.any { it.contains(BypassRoutes.parseCidr(ip)!!) }
        listOf("10.11.0.0","10.11.255.255","192.0.2.2","203.0.113.1").forEach { assertFalse(it,tunneled(it)) }
        listOf("10.10.255.255","10.12.0.0","192.0.2.1","192.0.2.3","1.1.1.1","203.0.113.2").forEach { assertTrue(it,tunneled(it)) }
        assertEquals("0.0.0.0/0", BypassRoutes.buildRoutes("missing.test") { emptySet() }.allowedIps)
    }

    @Test fun reportsPartialRulesWhenRouteBudgetRunsOut() {
        val result = BypassRoutes.buildRoutes("many.test") {
            (1..450).map { Ipv4Cidr((it.toLong() * 997_391L) and 0xffffffffL, 32) }.toSet()
        }
        assertTrue(result.truncated)
        assertEquals(listOf("many.test"), result.incomplete)
        assertTrue(result.allowedIps.split(", ").size <= 2000)
    }

    @Test fun systemDnsOnlyForPublicPresetNamesWithDefaultDns() {
        assertTrue(useSystemPresetDns("yandex", "gosuslugi.ru"))
        assertFalse(useSystemPresetDns("yandex", "private.example.org"))
        assertFalse(useSystemPresetDns("yandex", "other.gosuslugi.ru"))
        for (dns in listOf("doh-yandex", "doh-google", "cloudflare", "custom:192.0.2.1", "doh:https://example.org")) {
            assertFalse(useSystemPresetDns(dns, "vk.ru"))
        }
    }

    @Test fun noFalseCompletionOrPrivateDetailsFromLogs() {
        val initial = ConnectionStage.PREPARE
        assertEquals(initial, initial.after("30 seconds"))
        val vk = initial.after("[STREAM 1] [VK Teams] Регистрирую гостя")
        assertEquals(ConnectionStage.TEAMS, vk)
        val relay = vk.after("[VK Teams] Креды получены")
        val server = relay.after("[DTLS] Рукопожатие")
        assertEquals(ConnectionStage.SERVER, server)
        val config = server.after("[CONFIG] Запрос настроек")
        assertEquals(ConnectionStage.CONFIG, config.after("[READY] Поток работает"))
        assertEquals("Сервер не прислал настройки VPN", connectionFailure("timeout test.invalid", false, config))
        assertEquals("Обычный VPN не отвечает", connectionFailure("AmneziaWG test.invalid", true, server))
    }
}
