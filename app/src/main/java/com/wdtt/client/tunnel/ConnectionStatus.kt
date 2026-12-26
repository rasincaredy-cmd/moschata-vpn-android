package com.wdtt.client

enum class ConnectionStage(val description: String) {
    PREPARE("Готовим подключение"),
    DNS("Проверяем DNS"),
    VK("Ждём ответ VK"),
    TEAMS("Ждём ответ VK Teams"),
    RELAY("Подключаемся через VK"),
    SERVER("Ждём ответ сервера"),
    CONFIG("Получаем настройки VPN"),
    ROUTES("Настраиваем VPN на телефоне"),
    VERIFY("Проверяем соединение"),
    NETWORK("Ждём сеть");

    fun after(line: String): ConnectionStage {
        if (this >= CONFIG) return this
        return when {
            "[VK Teams] Регистрирую" in line -> TEAMS
            "[VK Teams] Креды получены" in line || "[TURN]" in line -> RELAY
            "[DTLS] Рукопожатие" in line || "[READY]" in line -> SERVER
            "[CONFIG]" in line -> CONFIG
            else -> this
        }
    }
}

fun connectionFailure(message: String, regular: Boolean, stage: ConnectionStage): String = when {
    message.contains("привязан", true) || message.contains("device mismatch", true) ->
        "Подписка привязана к другому устройству"
    message.contains("IP Mismatch", true) -> "Адрес сети изменился. Подключитесь снова"
    message.contains("истёк", true) || message.contains("истекла", true) -> "Проверьте срок подписки"
    message.contains("анонимн", true) -> "Для обхода нужен VK Teams или вход в VK"
    message.contains("парол", true) -> "Проверьте данные подписки"
    message.contains("DNS", true) -> "DNS не отвечает. Проверьте сеть"
    message.contains("разрешен", true) || message.contains("permission", true) ->
        "Разрешите VPN в настройках Android"
    message.contains("Flood", true) -> "VK ограничил вход. Повторите позже"
    message.contains("приложени", true) -> "Выберите приложения для VPN"
    message.contains("AmneziaWG", true) -> "Обычный VPN не отвечает"
    stage == ConnectionStage.ROUTES -> "Android не смог запустить VPN"
    stage == ConnectionStage.VERIFY -> "Связь через VPN не подтверждена"
    stage == ConnectionStage.CONFIG -> "Сервер не прислал настройки VPN"
    stage == ConnectionStage.TEAMS -> "VK Teams не ответил"
    stage == ConnectionStage.VK -> "Не удалось войти в VK"
    regular -> "Не удалось подключить обычный VPN"
    else -> "Не удалось подключить обход"
}
