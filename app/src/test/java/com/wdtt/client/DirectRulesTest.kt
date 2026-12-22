package com.wdtt.client

import com.wdtt.client.detector.WhiteListDetector
import org.junit.Assert.*
import org.junit.Test

class DirectRulesTest {
    @Test fun everyProbeHasAnEditableServiceWithoutBrowsers() {
        val defaults = DirectRules()
        val hosts = WhiteListDetector.DEFAULT_WHITELIST_PROBES.map { java.net.URI(it).host }
        assertTrue(defaults.groups.map { it.sites.first() }.containsAll(hosts))
        assertEquals(97, defaults.groups.size)
        assertEquals(167, defaults.sites.size)
        assertEquals(123, defaults.apps.size)
        assertEquals(defaults.groups.size, defaults.groups.distinctBy { it.key }.size)
        assertEquals(defaults.sites.size, defaults.groups.sumOf { it.sites.size })
        assertTrue(defaults.groups.all { it.apps.isNotEmpty() })
        assertTrue(defaults.sites.all { BypassRoutes.validRule(it) && '*' !in it })
        assertTrue(defaults.apps.all { it.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")) })
        assertTrue(defaults.apps.minus("ru.pyaterochka.app.browser").none { Regex("browser|chrome|firefox|opera|edge|webview").containsMatchIn(it) })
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

    @Test fun updatedCatalogKeepsExistingOptOutsAndCustomRules() {
        val rules = DirectRules(disabled = setOf("group/yandex.ru","app/com.vkontakte.android","site/ok.ru",
            "group/max.ru","site/login.mts.ru"), manualSites = listOf("private.example.org"), manualApps = setOf("com.test.app"))
        assertTrue("com.test.app" in rules.apps && "private.example.org" in rules.sites)
        assertTrue("com.vkontakte.android" !in rules.apps && "com.vk.calls" in rules.apps)
        assertTrue("ru.oneme.app" !in rules.apps && "web.max.ru" !in rules.sites)
        assertTrue("ok.ru" !in rules.sites && "m.ok.ru" in rules.sites)
        assertTrue("ru.mts.mymts" in rules.apps && "login.mts.ru" !in rules.sites)
        assertTrue("ru.yandex.taxi" !in rules.apps && "ru.yandex.yandexnavi" !in rules.apps)
        assertTrue("ru.beru.android" !in rules.apps && "market.yandex.ru" !in rules.sites)
        assertEquals(rules.manualApps, rules.copy(presets = false).apps)
        assertEquals(rules.manualSites, rules.copy(onlySelected = true).sites)
        assertFalse(rules.copy(enabled = false).hasExceptions)
    }

    @Test fun searchByNameDomainPackageAndInstalledLabel() {
        fun find(query: String) = russianServices.filter { it.matches(query) }.map { it.key }
        assertEquals(listOf("group/max.ru", "group/taximaxim.ru"), find(" МАКС "))
        assertEquals(find("Пятёрочка"),find("пятерочка"))
        assertTrue(find("пятерочка").isNotEmpty())
        assertEquals(listOf("group/max.ru"),find("ru.oneme.app"))
        assertEquals(listOf("group/mts.ru"),find("login.mts.ru"))
        assertTrue(russianServices.first { it.key == "group/yandex.ru" }
            .matches("навигатор",mapOf("ru.yandex.yandexnavi" to "Яндекс Навигатор")))
    }

    @Test fun expandedRulesStayExactOnNewAndLegacyAndroid() {
        val rules = DirectRules(manualSites = listOf("192.0.2.0/28"))
        val addresses = rules.sites.mapIndexed { i, host -> host to Ipv4Cidr(0x0b000001L + i * 82717L, 32) }.toMap()
        for (compact in listOf(false,true)) {
            val result = BypassRoutes.buildRoutes(rules.raw,compact) { setOf(addresses.getValue(it)) }
            assertFalse(result.truncated)
            assertTrue(result.unresolved.isEmpty())
            assertEquals(rules.sites.size, result.excludedNetworks.size)
            val allowed = result.allowedIps.split(", ").map { BypassRoutes.parseCidr(it)!! }
            for (host in rules.sites.drop(1)) {
                val ip = addresses.getValue(host)
                assertTrue(ip in result.excludedNetworks)
                assertFalse(allowed.any { it.contains(ip) })
                assertTrue(allowed.any { it.contains(Ipv4Cidr(ip.network + 1, 32)) })
            }
        }
        val invalid = BypassRoutes.buildRoutes("0.0.0.0/0",true) { emptySet() }
        assertTrue(invalid.excludedNetworks.isEmpty())
    }

    @Test fun publicPresetsRejectLocalDnsWhileManualRulesStillWork() {
        val local = setOf("0.0.0.0", "127.0.0.1", "10.0.0.1", "192.168.1.1", "198.19.1.1", "100.64.0.1")
            .map { BypassRoutes.parseCidr(it)!! }.toSet()
        val public = BypassRoutes.parseCidr("93.184.216.34")!!
        val result = BypassRoutes.buildRoutes("max.ru\nvk.ru\n10.10.0.0/16", true) { host ->
            if (host == "max.ru") local else local + public
        }
        assertEquals(listOf("max.ru"), result.unresolved)
        assertEquals(listOf(public, BypassRoutes.parseCidr("10.10.0.0/16")), result.excludedNetworks)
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
            else setOf(BypassRoutes.parseCidr(if (it == "example.org") "192.0.2.2" else "93.184.216.34")!!)
        }
        assertEquals(listOf("missing.test"), result.unresolved)
        assertFalse(result.truncated)
        val prefixes = result.allowedIps.split(", ").map { BypassRoutes.parseCidr(it)!! }
        fun tunneled(ip: String) = prefixes.any { it.contains(BypassRoutes.parseCidr(ip)!!) }
        listOf("10.11.0.0","10.11.255.255","192.0.2.2","93.184.216.34").forEach { assertFalse(it,tunneled(it)) }
        listOf("10.10.255.255","10.12.0.0","192.0.2.1","192.0.2.3","1.1.1.1","93.184.216.35").forEach { assertTrue(it,tunneled(it)) }
        assertEquals("0.0.0.0/0", BypassRoutes.buildRoutes("missing.test") { emptySet() }.allowedIps)
    }

    @Test fun reportsPartialRulesWhenRouteBudgetRunsOut() {
        val result = BypassRoutes.buildRoutes("many.test") {
            (1..450).map { Ipv4Cidr((it.toLong() * 997_391L) and 0xffffffffL, 32) }.toSet()
        }
        assertTrue(result.truncated)
        assertEquals(listOf("many.test"), result.incomplete)
        assertTrue(result.allowedIps.split(", ").size <= BypassRoutes.MAX_ALLOWED_PREFIXES)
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
