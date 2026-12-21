package com.wdtt.client

import kotlinx.coroutines.flow.MutableStateFlow

data class ServicePreset(val name: String, val sites: List<String>, val apps: List<String>) {
    val key = "group/" + sites.first()
}

private fun service(name: String, sites: String, apps: String) =
    ServicePreset(name, sites.split(" "), apps.split(" "))

// Exact package IDs only. Never match vendors by prefix or exempt a web browser.
val russianServices = listOf(
    service("Госуслуги", "gosuslugi.ru www.gosuslugi.ru esia.gosuslugi.ru", "ru.rostel"),
    service("ВКонтакте", "vk.ru vk.com m.vk.com api.vk.com", "com.vkontakte.android com.vk.calls"),
    service("Яндекс", "yandex.ru ya.ru passport.yandex.ru maps.yandex.ru music.yandex.ru", "ru.yandex.yandexmaps ru.yandex.taxi ru.yandex.music"),
    service("Дзен", "dzen.ru", "ru.zen.android"),
    service("Одноклассники", "ok.ru m.ok.ru", "ru.ok.android"),
    service("Почта Mail", "mail.ru e.mail.ru", "ru.mail.mailapp"),
    service("Ozon", "ozon.ru www.ozon.ru", "ru.ozon.app.android"),
    service("Wildberries", "wildberries.ru www.wildberries.ru", "com.wildberries.ru"),
    service("Авито", "avito.ru www.avito.ru", "com.avito.android"),
    service("2ГИС", "2gis.ru", "ru.dublgis.dgismobile"),
    service("Rutube", "rutube.ru", "ru.rutube.app"),
    service("Альфа-Банк", "alfabank.ru web.alfabank.ru", "ru.alfabank.mobile.android"),
    service("ВТБ", "vtb.ru www.vtb.ru online.vtb.ru", "ru.vtb24.mobilebanking.android"),
    service("Т-Банк", "tinkoff.ru tbank.ru www.tbank.ru", "com.idamob.tinkoff.android"),
    service("СберБанк", "sberbank.ru www.sberbank.ru online.sberbank.ru", "ru.sberbankmobile"),
    service("РЖД", "rzd.ru www.rzd.ru ticket.rzd.ru", "ru.rzd.pass"),
    service("СДЭК", "cdek.ru www.cdek.ru", "com.logistic.sdek"),
    service("HeadHunter", "hh.ru", "ru.hh.android"),
)

private val presetDomains = russianServices.flatMap { it.sites }.toSet()

// Public preset names can use Android's resolver on restricted networks.
// Never forward custom names or override a private DNS selection this way.
internal fun useSystemPresetDns(goDnsArg: String, host: String) =
    goDnsArg == "yandex" && host in presetDomains

data class DirectRules(
    val enabled: Boolean = true,
    val presets: Boolean = true,
    val disabled: Set<String> = emptySet(),
    val manualSites: List<String> = emptyList(),
    val manualApps: Set<String> = emptySet(),
    val onlySelected: Boolean = false,
) {
    val usePresets = enabled && presets && !onlySelected
    val groups = if (usePresets) russianServices.filter { it.key !in disabled } else emptyList()
    val presetApps = groups.flatMap { it.apps }.filter { "app/$it" !in disabled }.toSet()
    val apps = if (enabled) manualApps + presetApps else emptySet()
    val whitelist = enabled && onlySelected
    val sites = if (enabled) (manualSites + groups.flatMap { it.sites }
        .filter { "site/$it" !in disabled }).distinct() else emptyList()
    val raw = sites.joinToString("\n")
    val hasExceptions = sites.isNotEmpty() || apps.isNotEmpty() || whitelist
}

// Publish only after Android has actually accepted the interface.
data class AppliedRules(
    val rules: DirectRules,
    val packages: Set<String>,
    val routes: BypassRoutes.BuildResult
) {
    companion object {
        val current = MutableStateFlow<AppliedRules?>(null)
    }
}
