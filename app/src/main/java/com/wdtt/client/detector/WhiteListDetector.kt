package com.wdtt.client.detector

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.wdtt.client.ConnectionProfile
import com.wdtt.client.SettingsStore
import com.wdtt.client.TunnelManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import okhttp3.*
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

data class ProbeResult(
    val url: String,
    val title: String,
    val isSuccess: Boolean,
    val httpCode: Int = 0,
    val latencyMs: Long = 0L,
    val error: String? = null
)

data class DetectionReport(
    val state: WhiteListDetector.NetworkState,
    val externalProbes: List<ProbeResult>,
    val whitelistProbes: List<ProbeResult>,
    val durationMs: Long,
    val timestamp: Long = System.currentTimeMillis(),
    val viaVpn: Boolean = false
)

/**
 * Автономный детектор Белых Списков (БС) оператора для Moschata VPN.
 * Проверяет доступность независимых внешних сервисов против социально значимых ресурсов РФ.
 */
class WhiteListDetector(
    private val probeTimeoutMs: Long = 2000L
) {

    enum class NetworkState {
        /** Сеть чистая: внешний интернет доступен без ограничений БС */
        FULL_INTERNET,

        /** Активен Белый Список: внешний интернет заблокирован оператором, но сервисы из БС РФ доступны */
        WHITELIST_ONLY,

        /** Интернета нет совсем: ни внешние, ни российские сервисы не отвечают */
        NO_INTERNET
    }

    companion object {
        val DEFAULT_EXTERNAL_PROBES = listOf(
            "https://www.google.com/generate_204",
            "https://1.1.1.1",
            "https://github.com/favicon.ico",
            "https://gitlab.com/favicon.ico",
            "https://en.wikipedia.org/favicon.ico",
            "https://stackoverflow.com/favicon.ico",
            "https://python.org/favicon.ico",
            "https://www.mozilla.org/favicon.ico",
            "https://2ip.io/favicon.ico"
        )

        val DEFAULT_WHITELIST_PROBES = listOf(
            "https://gosuslugi.ru/favicon.ico",
            "https://vk.ru/favicon.ico",
            "https://yandex.ru/favicon.ico",
            "https://dzen.ru/favicon.ico",
            "https://ok.ru/favicon.ico",
            "https://mail.ru/favicon.ico",
            "https://ozon.ru/favicon.ico",
            "https://wildberries.ru/favicon.ico",
            "https://avito.ru/favicon.ico",
            "https://2gis.ru/favicon.ico",
            "https://rutube.ru/favicon.ico",
            "https://alfabank.ru/favicon.ico",
            "https://vtb.ru/favicon.ico",
            "https://tinkoff.ru/favicon.ico",
            "https://sberbank.ru/favicon.ico",
            "https://rzd.ru/favicon.ico",
            "https://cdek.ru/favicon.ico",
            "https://hh.ru/favicon.ico"
        )

        fun resolveProbeTitle(url: String): String {
            val host = url.removePrefix("https://").removePrefix("http://").substringBefore("/")
            return when {
                host.contains("gosuslugi") -> "Госуслуги"
                host.contains("vk.ru") || host.contains("vk.com") -> "ВКонтакте"
                host.contains("yandex") -> "Яндекс"
                host.contains("dzen") -> "Дзен"
                host.contains("ok.ru") -> "Одноклассники"
                host.contains("mail.ru") -> "Mail.ru"
                host.contains("ozon") -> "Ozon"
                host.contains("wildberries") -> "Wildberries"
                host.contains("avito") -> "Авито"
                host.contains("2gis") -> "2ГИС"
                host.contains("rutube") -> "Rutube"
                host.contains("alfabank") -> "Альфа-Банк"
                host.contains("vtb") -> "ВТБ"
                host.contains("tinkoff") -> "Т-Банк"
                host.contains("sberbank") -> "Сбербанк"
                host.contains("rzd") -> "РЖД"
                host.contains("cdek") -> "СДЭК"
                host.contains("hh.ru") -> "HeadHunter"
                host.contains("google") -> "Google"
                host == "1.1.1.1" -> "Cloudflare 1.1.1.1"
                host.contains("github") -> "GitHub"
                host.contains("gitlab") -> "GitLab"
                host.contains("wikipedia") -> "Wikipedia"
                host.contains("stackoverflow") -> "Stack Overflow"
                host.contains("python") -> "Python.org"
                host.contains("mozilla") -> "Mozilla"
                host.contains("2ip") -> "2IP"
                else -> host
            }
        }
    }

    private val client: OkHttpClient by lazy {
        val trustAllManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustAllManager), SecureRandom())
        }

        OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAllManager)
            .hostnameVerifier { _, _ -> true }
            .followRedirects(false)
            .followSslRedirects(false)
            .cache(null)
            .connectTimeout(probeTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(probeTimeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(probeTimeoutMs + 300L, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * Быстрая классификация состояния сети за 150-2000 мс.
     */
    suspend fun detect(
        externalUrls: List<String> = DEFAULT_EXTERNAL_PROBES,
        whitelistUrls: List<String> = DEFAULT_WHITELIST_PROBES
    ): NetworkState = coroutineScope {
        val externalSuccessDeferred = CompletableDeferred<Boolean>()
        val whitelistSuccessDeferred = CompletableDeferred<Boolean>()

        var pendingExternal = externalUrls.size
        var pendingWhitelist = whitelistUrls.size

        externalUrls.forEach { url ->
            launch(Dispatchers.IO) {
                val ok = executeProbe(url).isSuccess
                if (ok) {
                    externalSuccessDeferred.complete(true)
                } else {
                    synchronized(externalSuccessDeferred) {
                        pendingExternal--
                        if (pendingExternal <= 0) {
                            externalSuccessDeferred.complete(false)
                        }
                    }
                }
            }
        }

        whitelistUrls.forEach { url ->
            launch(Dispatchers.IO) {
                val ok = executeProbe(url).isSuccess
                if (ok) {
                    whitelistSuccessDeferred.complete(true)
                } else {
                    synchronized(whitelistSuccessDeferred) {
                        pendingWhitelist--
                        if (pendingWhitelist <= 0) {
                            whitelistSuccessDeferred.complete(false)
                        }
                    }
                }
            }
        }

        val hasExternal = externalSuccessDeferred.await()
        if (hasExternal) {
            coroutineContext.cancelChildren()
            return@coroutineScope NetworkState.FULL_INTERNET
        }

        val hasWhitelist = whitelistSuccessDeferred.await()
        coroutineContext.cancelChildren()

        if (hasWhitelist) {
            NetworkState.WHITELIST_ONLY
        } else {
            NetworkState.NO_INTERNET
        }
    }

    /**
     * Детальный замер всех зондов с возвратом отчета.
     */
    suspend fun detectDetailed(
        externalUrls: List<String> = DEFAULT_EXTERNAL_PROBES,
        whitelistUrls: List<String> = DEFAULT_WHITELIST_PROBES
    ): DetectionReport = coroutineScope {
        val startTime = System.currentTimeMillis()

        val externalDeferred = externalUrls.map { url ->
            async(Dispatchers.IO) { executeProbe(url) }
        }
        val whitelistDeferred = whitelistUrls.map { url ->
            async(Dispatchers.IO) { executeProbe(url) }
        }

        val externalResults = externalDeferred.awaitAll()
        val whitelistResults = whitelistDeferred.awaitAll()

        val hasExternal = externalResults.any { it.isSuccess }
        val hasWhitelist = whitelistResults.any { it.isSuccess }

        val state = when {
            hasExternal -> NetworkState.FULL_INTERNET
            hasWhitelist -> NetworkState.WHITELIST_ONLY
            else -> NetworkState.NO_INTERNET
        }

        val duration = System.currentTimeMillis() - startTime
        DetectionReport(
            state = state,
            externalProbes = externalResults,
            whitelistProbes = whitelistResults,
            durationMs = duration
        )
    }

    private suspend fun executeProbe(url: String): ProbeResult = suspendCancellableCoroutine { continuation ->
        val startNs = System.nanoTime()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Cache-Control", "no-store")
            .header("User-Agent", "Mozilla/5.0 (Android; Mobile; rv:120.0)")
            .build()

        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val latency = (System.nanoTime() - startNs) / 1_000_000L
                if (continuation.isActive) {
                    continuation.resume(
                        ProbeResult(url = url, title = resolveProbeTitle(url), isSuccess = false, httpCode = 0, latencyMs = latency, error = e.message),
                        onCancellation = null
                    )
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val latency = (System.nanoTime() - startNs) / 1_000_000L
                val code = response.code
                response.close()
                val isReachable = code in 100..499
                if (continuation.isActive) {
                    continuation.resume(
                        ProbeResult(url = url, title = resolveProbeTitle(url), isSuccess = isReachable, httpCode = code, latencyMs = latency),
                        onCancellation = null
                    )
                }
            }
        })
    }

    fun shutdown() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
    }
}

data class BypassGateResult(
    val allowed: Boolean,
    val state: WhiteListDetector.NetworkState? = null,
    val message: String? = null
)

/**
 * Глобальный синглтон-менеджер тестирования Белого Списка для Compose UI.
 */
object WhiteListDetectorManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val detector = WhiteListDetector(probeTimeoutMs = 1800L)
    private const val AUTO_CHECK_COOLDOWN_MS = 5 * 60 * 1000L

    private val _report = MutableStateFlow<DetectionReport?>(null)
    val report = _report.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking = _isChecking.asStateFlow()

    @Volatile
    private var networkCallbackRegistered = false

    @Volatile
    private var lastObservedTransportKey: String? = null

    @Volatile
    private var lastAutoCheckAtMs: Long = 0L

    private fun transportKey(caps: NetworkCapabilities?): String {
        if (caps == null) return "unknown"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
            else -> "other"
        }
    }

    fun ensureNetworkTracked(context: Context) {
        if (networkCallbackRegistered) return
        synchronized(this) {
            if (networkCallbackRegistered) return
            val cm = runCatching {
                context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            }.getOrNull() ?: return
            lastObservedTransportKey = runCatching {
                cm.activeNetwork?.let { net ->
                    val caps = cm.getNetworkCapabilities(net)
                    if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transportKey(caps) else null
                }
            }.getOrNull()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (TunnelManager.running.value || TunnelManager.isConnecting.value) return
                    val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                    if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                    val key = transportKey(caps)
                    val changed = lastObservedTransportKey != null && lastObservedTransportKey != key
                    lastObservedTransportKey = key
                    // Сбрасываем старый отчёт только при реальной смене типа сети (Wi-Fi ↔ сотовая),
                    // а не при каждом кратковременном моргании связи.
                    if (changed) {
                        _report.value = null
                        lastAutoCheckAtMs = 0L
                    }
                }
            }
            if (runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess) {
                networkCallbackRegistered = true
            }
        }
    }

    fun isFreeInternetDetected(currentReport: DetectionReport? = _report.value): Boolean {
        return currentReport != null &&
            !currentReport.viaVpn &&
            currentReport.state == WhiteListDetector.NetworkState.FULL_INTERNET
    }

    fun isBypassBlockedByFreeInternet(
        currentReport: DetectionReport? = _report.value,
        devAllowBypassOnFreeNet: Boolean = false
    ): Boolean {
        // Пользователь может вручную использовать Обход БС в любой момент
        // (например, при блокировке IP обычного VPN). Жёсткий запрет снят.
        return false
    }

    fun invalidateIfStaleForSuspectedBypass() {
        val current = _report.value
        if (current != null && !current.viaVpn && current.state == WhiteListDetector.NetworkState.FULL_INTERNET) {
            _report.value = null
        }
    }

    fun runCheckIfUnchecked(context: Context) {
        ensureNetworkTracked(context)
        val now = System.currentTimeMillis()
        if (_report.value == null &&
            !_isChecking.value &&
            !TunnelManager.running.value &&
            !TunnelManager.isConnecting.value &&
            (now - lastAutoCheckAtMs) >= AUTO_CHECK_COOLDOWN_MS
        ) {
            lastAutoCheckAtMs = now
            runCheck(viaVpn = false)
        }
    }

    fun runCheck(viaVpn: Boolean = TunnelManager.running.value) {
        if (_isChecking.value) return
        scope.launch {
            executeDetailedCheck(viaVpn)
        }
    }

    /**
     * Проверяет готовность запуска Обхода БС (без блокировки по состоянию сети).
     */
    suspend fun verifyCanStartBypass(context: Context): BypassGateResult {
        ensureNetworkTracked(context)
        return BypassGateResult(allowed = true, state = _report.value?.state)
    }

    suspend fun canStartSavedTunnel(context: Context): BypassGateResult {
        val store = SettingsStore(context.applicationContext)
        val activeProto = store.activeProtocolType.first()
        if (activeProto == ConnectionProfile.PROTOCOL_YANDEX_DOCS) {
            return BypassGateResult(
                allowed = false,
                message = "Режим Яндекс.Документы (OpenFlux) в разработке. Выберите Обычный VPN или Обход БС."
            )
        }
        return BypassGateResult(allowed = true, state = _report.value?.state)
    }

    internal fun evaluateGate(
        report: DetectionReport,
        devAllowBypassOnFreeNet: Boolean = false
    ): BypassGateResult {
        return BypassGateResult(allowed = true, state = report.state)
    }

    private suspend fun executeDetailedCheck(viaVpn: Boolean): DetectionReport {
        _isChecking.value = true
        return try {
            val rep = detector.detectDetailed().copy(viaVpn = viaVpn)
            _report.value = rep
            rep
        } catch (_: Exception) {
            val fallback = DetectionReport(
                state = WhiteListDetector.NetworkState.NO_INTERNET,
                externalProbes = emptyList(),
                whitelistProbes = emptyList(),
                durationMs = 0L,
                viaVpn = viaVpn
            )
            _report.value = fallback
            fallback
        } finally {
            _isChecking.value = false
        }
    }
}
