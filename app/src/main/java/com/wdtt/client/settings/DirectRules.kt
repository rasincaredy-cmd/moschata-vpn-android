package com.wdtt.client

import kotlinx.coroutines.flow.MutableStateFlow

data class ServicePreset(val name: String, val sites: List<String>, val apps: List<String>, val category: String) {
    // The first host is a persisted identifier. Keep it stable across updates.
    val key = "group/" + sites.first()

    fun matches(query: String, labels: Map<String, String> = emptyMap()): Boolean {
        val term = query.trim().lowercase().replace('ё', 'е')
        fun String.hit() = lowercase().replace('ё', 'е').contains(term)
        return term.isEmpty() || name.hit() || category.hit() ||
            sites.any { it.hit() } || apps.any { it.hit() || labels[it]?.hit() == true }
    }
}

private fun service(name: String, sites: String, apps: String, category: String) =
    ServicePreset(name, sites.split(" "), apps.split(" "), category)

// App IDs checked against RuStore and Google Play. Sources and limits in docs/android-presets.md.
// ru.pyaterochka.app.browser is the retailer's shopping app, not a general browser.
val russianServices = listOf(
    service("MAX (Макс)", "max.ru web.max.ru", "ru.oneme.app", "Общение и связь"),
    service("ВКонтакте", "vk.ru vk.com m.vk.com api.vk.com vkvideo.ru", "com.vkontakte.android com.vk.calls com.vk.vkvideo", "Общение и связь"),
    service("Одноклассники", "ok.ru m.ok.ru", "ru.ok.android", "Общение и связь"),
    service("Почта Mail", "mail.ru e.mail.ru", "ru.mail.mailapp", "Общение и связь"),
    service("МТС", "mts.ru login.mts.ru mymts.ru", "ru.mts.mymts", "Общение и связь"),
    service("МегаФон", "megafon.ru lk.megafon.ru", "ru.megafon.mlk", "Общение и связь"),
    service("Билайн", "beeline.ru my.beeline.ru", "ru.beeline.services", "Общение и связь"),
    service("T2 (Tele2)", "t2.ru tele2.ru", "ru.tele2.mytele2", "Общение и связь"),
    service("Ростелеком", "rt.ru lk.rt.ru", "com.dartit.RTcabinet", "Общение и связь"),
    service("Yota", "yota.ru", "ru.yota.android", "Общение и связь"),
    service("Мотив", "motivtelecom.ru", "ru.filit.motiv.app", "Общение и связь"),
    service("ВТБ Мобайл", "vtbmobile.ru", "ru.vtbmobile.app", "Общение и связь"),
    service("Дом.ру", "dom.ru", "com.ertelecom.agent", "Общение и связь"),

    service("Госуслуги", "gosuslugi.ru www.gosuslugi.ru esia.gosuslugi.ru", "ru.rostel ru.gosuslugi.auto ru.gosuslugi.goskey", "Госуслуги и регионы"),
    service("Госуслуги Дом · ГИС ЖКХ", "dom.gosuslugi.ru", "ru.sigma.gisgkh", "Госуслуги и регионы"),
    service("Моя школа", "myschool.edu.ru", "ru.gosuslugi.school", "Госуслуги и регионы"),
    service("ФНС · Налоги ФЛ", "www.nalog.gov.ru lkfl2.nalog.ru", "ru.fns.lkfl", "Госуслуги и регионы"),
    service("Мой налог", "npd.nalog.ru lknpd.nalog.ru", "com.gnivts.selfemployed", "Госуслуги и регионы"),
    service("Моя Москва", "mos.ru www.mos.ru", "ru.mos.app", "Госуслуги и регионы"),
    service("ЕМИАС", "emias.info", "com.programmisty.emiasapp", "Госуслуги и регионы"),
    service("Дневник МЭШ", "school.mos.ru", "ru.mes.dnevnik", "Госуслуги и регионы"),
    service("Подмосковье · Добродел", "uslugi.mosreg.ru dobrodel.mosreg.ru", "ru.mosreg.uslugi.mobile.beta", "Госуслуги и регионы"),
    service("Санкт-Петербург · Госуслуги", "gu.spb.ru zdrav.spb.ru gorod.gov.spb.ru", "com.fls.gosuslugispb ru.spb.iac.ourspb", "Госуслуги и регионы"),
    service("Петербургское образование", "petersburgedu.ru", "ru.spb.iac.dnevnikspb_new", "Госуслуги и регионы"),
    service("Услуги Татарстана", "uslugi.tatarstan.ru", "ru.tatarstan", "Госуслуги и регионы"),
    service("Пермский край · ЭПОС", "epos.permkrai.ru", "ru.permkrai.school", "Госуслуги и регионы"),
    service("К врачу", "k-vrachu.ru", "ru.swan.kvrachu", "Госуслуги и регионы"),
    service("Пермский транспорт", "gortransperm.ru www.gortransperm.ru", "com.permtransapp", "Госуслуги и регионы"),
    service("Пермский край · Управляем вместе", "vmeste.permkrai.ru", "com.mirs.managetogether", "Госуслуги и регионы"),
    service("Дневник.ру", "dnevnik.ru", "ru.dnevnik.app", "Госуслуги и регионы"),

    service("СберБанк", "sberbank.ru www.sberbank.ru online.sberbank.ru", "ru.sberbankmobile", "Банки и платежи"),
    service("Т-Банк", "tinkoff.ru tbank.ru www.tbank.ru", "com.idamob.tinkoff.android", "Банки и платежи"),
    service("Альфа-Банк", "alfabank.ru web.alfabank.ru", "ru.alfabank.mobile.android", "Банки и платежи"),
    service("ВТБ", "vtb.ru www.vtb.ru online.vtb.ru", "ru.vtb24.mobilebanking.android", "Банки и платежи"),
    service("Газпромбанк", "gazprombank.ru www.gazprombank.ru online.gpb.ru", "ru.gazprombank.android.mobilebank.app", "Банки и платежи"),
    service("Россельхозбанк", "rshb.ru www.rshb.ru", "ru.rshb.dbo", "Банки и платежи"),
    service("ПСБ", "psbank.ru www.psbank.ru ib.psbank.ru", "logo.com.mbanking", "Банки и платежи"),
    service("ОТП Банк", "www.otpbank.ru online.otpbank.ru", "ru.otpbank.mobile", "Банки и платежи"),
    service("МТС Банк · МТС Деньги", "mtsbank.ru www.mtsbank.ru", "ru.lewis.dbo", "Банки и платежи"),
    service("Мир и СБП", "www.nspk.ru sbp.nspk.ru pay.mironline.ru", "ru.nspk.mirpay ru.nspk.sbpay", "Банки и платежи"),

    service("Яндекс", "yandex.ru ya.ru passport.yandex.ru maps.yandex.ru music.yandex.ru go.yandex taxi.yandex.ru mail.yandex.ru eda.yandex.ru lavka.yandex.ru travel.yandex.ru rasp.yandex.ru pay.yandex.ru disk.yandex.ru market.yandex.ru weather.yandex.ru pro.yandex telemost.yandex.ru books.yandex.ru", "ru.yandex.yandexmaps ru.yandex.taxi ru.yandex.music ru.yandex.yandexnavi ru.yandex.mail ru.foodfox.client com.yandex.lavka ru.yandex.travel ru.yandex.rasp com.yandex.bank ru.yandex.disk ru.beru.android ru.yandex.weatherplugin ru.yandex.taximeter ru.yandex.telemost ru.plus.bookmate", "Карты, транспорт и поездки"),
    service("2ГИС", "2gis.ru", "ru.dublgis.dgismobile", "Карты, транспорт и поездки"),
    service("РЖД", "rzd.ru www.rzd.ru ticket.rzd.ru", "ru.rzd.pass", "Карты, транспорт и поездки"),
    service("Московский транспорт", "transport.mos.ru mosmetro.ru www.mosmetro.ru", "ru.mosgorpass ru.mosmetro.metro", "Карты, транспорт и поездки"),
    service("Такси Максим", "taximaxim.ru moskva.taximaxim.ru", "com.taxsee.taxsee com.maxim.internal", "Карты, транспорт и поездки"),
    service("Туту", "tutu.ru www.tutu.ru", "ru.tutu.tutu_emp", "Карты, транспорт и поездки"),
    service("Аэрофлот", "www.aeroflot.ru", "ru.aeroflot", "Карты, транспорт и поездки"),
    service("Победа", "pobeda.aero www.pobeda.aero", "aero.pobeda.twa", "Карты, транспорт и поездки"),
    service("S7 Airlines", "www.s7.ru", "ru.s7.android ru.s7.travel", "Карты, транспорт и поездки"),
    service("Аэроэкспресс", "aeroexpress.ru", "ru.lynx.aero", "Карты, транспорт и поездки"),
    service("Ситидрайв", "citydrive.ru", "youdrive.today", "Карты, транспорт и поездки"),
    service("Делимобиль", "delimobil.ru", "com.carshering", "Карты, транспорт и поездки"),
    service("BelkaCar", "belkacar.ru", "ru.belkacar.belkacar", "Карты, транспорт и поездки"),
    service("Авто.ру", "auto.ru", "ru.auto.ara", "Карты, транспорт и поездки"),

    service("Ozon", "ozon.ru www.ozon.ru", "ru.ozon.app.android", "Покупки и доставка"),
    service("Wildberries", "wildberries.ru www.wildberries.ru", "com.wildberries.ru", "Покупки и доставка"),
    service("Авито", "avito.ru www.avito.ru", "com.avito.android", "Покупки и доставка"),
    service("RuStore", "www.rustore.ru", "ru.vk.store", "Покупки и доставка"),
    service("Мегамаркет", "megamarket.ru", "ru.megamarket.marketplace", "Покупки и доставка"),
    service("Циан", "www.cian.ru", "ru.cian.main", "Покупки и доставка"),
    service("Детский мир", "www.detmir.ru", "ru.detmir.dmbonus", "Покупки и доставка"),
    service("Пятёрочка", "5ka.ru", "ru.pyaterochka.app.browser", "Покупки и доставка"),
    service("Магнит", "magnit.ru", "ru.tander.magnit ru.magnit.express.android", "Покупки и доставка"),
    service("Лента", "lenta.com", "com.icemobile.lenta.prod", "Покупки и доставка"),
    service("Перекрёсток", "www.perekrestok.ru", "ru.perekrestok.app", "Покупки и доставка"),
    service("ВкусВилл", "vkusvill.ru", "ru.vkusvill", "Покупки и доставка"),
    service("Едадил", "edadeal.ru", "com.edadeal.android", "Покупки и доставка"),
    service("METRO", "online.metro-cc.ru", "www.metro.com", "Покупки и доставка"),
    service("Ашан", "www.auchan.ru", "ru.myauchan.droid", "Покупки и доставка"),
    service("Дикси", "dixy.ru", "com.ru.dixy", "Покупки и доставка"),
    service("Чижик", "chizhik.club", "club.chizhik", "Покупки и доставка"),
    service("О’КЕЙ", "www.okeydostavka.ru", "ru.reksoft.okey", "Покупки и доставка"),
    service("Самокат", "samokat.ru", "ru.sbcs.store", "Покупки и доставка"),
    service("Купер", "kuper.ru", "ru.instamart", "Покупки и доставка"),
    service("Додо Пицца", "dodopizza.ru", "ru.dodopizza.app", "Покупки и доставка"),
    service("Бургер Кинг", "burgerkingrus.ru", "ru.burgerking", "Покупки и доставка"),
    service("Вкусно — и точка", "vkusnoitochka.ru", "com.apegroup.mcdonaldsrussia", "Покупки и доставка"),
    service("СДЭК", "cdek.ru www.cdek.ru", "com.logistic.sdek", "Покупки и доставка"),
    service("Почта России", "pochta.ru www.pochta.ru", "com.octopod.russianpost.client.android", "Покупки и доставка"),
    service("Деловые Линии", "www.dellin.ru", "ru.dellin.cabinet ru.dellin.b2c", "Покупки и доставка"),
    service("Достависта", "dostavista.ru", "com.sebbia.delivery.client", "Покупки и доставка"),

    service("Кинопоиск", "www.kinopoisk.ru", "ru.kinopoisk", "Видео, новости и работа"),
    service("Иви", "www.ivi.ru", "ru.ivi.client", "Видео, новости и работа"),
    service("Okko", "okko.tv", "ru.more.play", "Видео, новости и работа"),
    service("Wink", "wink.ru", "ru.rt.video.app.mobile", "Видео, новости и работа"),
    service("КИОН", "kion.ru", "ru.mts.mtstv", "Видео, новости и работа"),
    service("PREMIER", "premier.one", "gpm.tnt_premier", "Видео, новости и работа"),
    service("Rutube", "rutube.ru", "ru.rutube.app", "Видео, новости и работа"),
    service("Смотрим", "smotrim.ru", "com.vgtrk.smotrim", "Видео, новости и работа"),
    service("Первый канал", "1tv.ru www.1tv.ru", "com.ipspirates.ort", "Видео, новости и работа"),
    service("Gismeteo · Гисметео", "gismeteo.ru www.gismeteo.ru", "ru.gismeteo.gismeteo", "Видео, новости и работа"),
    service("НТВ", "www.ntv.ru", "ru.ntv.client", "Видео, новости и работа"),
    service("РБК", "www.rbc.ru", "ru.rbc.news.starter", "Видео, новости и работа"),
    service("РИА Новости", "ria.ru", "ru.ria.ria", "Видео, новости и работа"),
    service("Лента.ру", "lenta.ru", "ru.rambler.lenta", "Видео, новости и работа"),
    service("Дзен", "dzen.ru", "ru.zen.android", "Видео, новости и работа"),
    service("HeadHunter", "hh.ru", "ru.hh.android", "Видео, новости и работа"),
)

internal val presetDomains = russianServices.flatMap { it.sites }.toSet()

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
