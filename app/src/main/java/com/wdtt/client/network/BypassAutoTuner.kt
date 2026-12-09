package com.wdtt.client

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class AutoTuneCandidate(
    val id: String,
    val title: String,
    val subtitle: String,
    val connectionMode: String,
    val noDtls: Boolean,
    val turnTransport: String,
    val obfsMode: String,
    val goDnsPreset: String
)

enum class AutoTuneStepStatus {
    PENDING,
    CHECKING,
    SUCCESS,
    FAILED
}

data class AutoTuneStepResult(
    val candidate: AutoTuneCandidate,
    val status: AutoTuneStepStatus = AutoTuneStepStatus.PENDING,
    val rttMs: Long? = null,
    val message: String = ""
)

data class AutoTuneState(
    val running: Boolean = false,
    val finished: Boolean = false,
    val steps: List<AutoTuneStepResult> = emptyList(),
    val best: AutoTuneStepResult? = null,
    val error: String? = null
)

object BypassAutoTuner {
    private const val PROBE_TIMEOUT_MS = 18_000L

    private val _state = MutableStateFlow(AutoTuneState())
    val state: StateFlow<AutoTuneState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    fun defaultCandidates(): List<AutoTuneCandidate> = listOf(
        AutoTuneCandidate(
            id = "raw_udp_unified_yandex",
            title = "Raw IP · UDP · Микс",
            subtitle = "Порт 56003 · голос + видео · Yandex DNS",
            connectionMode = SettingsStore.CONNECTION_MODE_RAWTUN,
            noDtls = false,
            turnTransport = SettingsStore.TURN_TRANSPORT_UDP,
            obfsMode = "unified",
            goDnsPreset = "yandex"
        ),
        AutoTuneCandidate(
            id = "wg_udp_unified_yandex",
            title = "WireGuard · UDP · Микс",
            subtitle = "Порт 56000 · DTLS · голос + видео · Yandex DNS",
            connectionMode = SettingsStore.CONNECTION_MODE_VPN,
            noDtls = false,
            turnTransport = SettingsStore.TURN_TRANSPORT_UDP,
            obfsMode = "unified",
            goDnsPreset = "yandex"
        ),
        AutoTuneCandidate(
            id = "raw_tcp_unified_yandex",
            title = "Raw IP · TCP 443 · Микс",
            subtitle = "Порт 56003 · TURN TCP · голос + видео · Yandex DNS",
            connectionMode = SettingsStore.CONNECTION_MODE_RAWTUN,
            noDtls = false,
            turnTransport = SettingsStore.TURN_TRANSPORT_TCP,
            obfsMode = "unified",
            goDnsPreset = "yandex"
        ),
        AutoTuneCandidate(
            id = "wg_tcp_unified_yandex",
            title = "WireGuard · TCP 443 · Микс",
            subtitle = "Порт 56000 · TURN TCP · голос + видео · Yandex DNS",
            connectionMode = SettingsStore.CONNECTION_MODE_VPN,
            noDtls = false,
            turnTransport = SettingsStore.TURN_TRANSPORT_TCP,
            obfsMode = "unified",
            goDnsPreset = "yandex"
        ),
        AutoTuneCandidate(
            id = "direct_tcp_unified_yandex",
            title = "Без DTLS · TCP 443 · Микс",
            subtitle = "Порт 56002 · прямой RTP · Yandex DNS",
            connectionMode = SettingsStore.CONNECTION_MODE_VPN,
            noDtls = true,
            turnTransport = SettingsStore.TURN_TRANSPORT_TCP,
            obfsMode = "unified",
            goDnsPreset = "yandex"
        ),
        AutoTuneCandidate(
            id = "raw_tcp_audio_operator",
            title = "Raw IP · TCP 443 · Аудио",
            subtitle = "Порт 56003 · Opus · DNS оператора",
            connectionMode = SettingsStore.CONNECTION_MODE_RAWTUN,
            noDtls = false,
            turnTransport = SettingsStore.TURN_TRANSPORT_TCP,
            obfsMode = "audio",
            goDnsPreset = "operator"
        ),
        AutoTuneCandidate(
            id = "wg_tcp_audio_dohyandex",
            title = "WireGuard · TCP 443 · Аудио",
            subtitle = "Порт 56000 · Opus · DoH Yandex",
            connectionMode = SettingsStore.CONNECTION_MODE_VPN,
            noDtls = false,
            turnTransport = SettingsStore.TURN_TRANSPORT_TCP,
            obfsMode = "audio",
            goDnsPreset = "doh-yandex"
        )
    )

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        val cur = _state.value
        if (cur.running) {
            _state.value = cur.copy(
                running = false,
                finished = true,
                steps = cur.steps.map {
                    if (it.status == AutoTuneStepStatus.CHECKING) {
                        it.copy(status = AutoTuneStepStatus.FAILED, message = "Остановлено")
                    } else it
                }
            )
        }
    }

    suspend fun run(context: Context, profile: ConnectionProfile, hashes: String) {
        activeJob?.cancel()
        val candidates = defaultCandidates()
        val initialSteps = candidates.map { AutoTuneStepResult(it) }
        _state.value = AutoTuneState(running = true, finished = false, steps = initialSteps)

        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        activeJob = job

        try {
            val store = SettingsStore(context)
            val teams = store.vkTeamsCreds.first()
            val vkAuthMode = store.vkAuthMode.first()
            val turnHosts = store.turnHosts.first().trim()
            val manualPorts = store.manualPortsEnabled.first()
            val dtlsPort = if (manualPorts) store.serverDtlsPort.first() else 56000
            val directPort = if (manualPorts) store.serverDirectPort.first() else 56002
            val rawPort = if (manualPorts) store.serverRawPort.first() else 56003
            val hashList = if (teams) {
                listOf(SettingsStore.TEAMS_LINK_PLACEHOLDER)
            } else {
                hashes.split(Regex("[,\\s\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
            }
            if (profile.peer.isBlank() || profile.password.isBlank() || hashList.isEmpty()) {
                _state.value = AutoTuneState(
                    running = false,
                    finished = true,
                    steps = initialSteps,
                    error = "Недостаточно данных профиля для проверки"
                )
                return
            }
            val binary = File(context.applicationInfo.nativeLibraryDir, "libclient.so")
            if (!binary.exists()) {
                _state.value = AutoTuneState(
                    running = false,
                    finished = true,
                    steps = initialSteps,
                    error = "Движок подключения не найден"
                )
                return
            }

            val androidId = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID
            ) ?: "unknown"
            val networkDns = NetworkDns.current(context)
            val profileDtlsPort = PeerAddress.port(profile.peer) ?: dtlsPort
            val credsFilePath = if (!teams) {
                val credsByHash = runCatching {
                    VkAuthWebViewManager.authenticateAll(context, hashList)
                }.getOrElse { err ->
                    _state.value = AutoTuneState(
                        running = false,
                        finished = true,
                        steps = initialSteps,
                        error = err.message ?: "Ошибка авторизации VK"
                    )
                    return
                }
                VkAuthWebViewManager.writeCredsFile(context, credsByHash).absolutePath
            } else {
                null
            }

            for (idx in candidates.indices) {
                val cand = candidates[idx]
                updateStep(idx) { it.copy(status = AutoTuneStepStatus.CHECKING, message = "Проверка…") }

                val result = probeCandidate(
                    context = context,
                    binaryPath = binary.absolutePath,
                    profile = profile,
                    cand = cand,
                    teams = teams,
                    vkAuthMode = vkAuthMode,
                    credsFilePath = credsFilePath,
                    hashList = hashList,
                    androidId = androidId,
                    turnHosts = turnHosts,
                    networkDns = networkDns,
                    dtlsPort = profileDtlsPort,
                    directPort = directPort,
                    rawPort = rawPort
                )
                updateStep(idx) { result }
            }
        } catch (_: CancellationException) {
            // Остановлено пользователем — сохраняем уже найденные шаги
        } finally {
            val cur = _state.value
            val winner = cur.steps
                .filter { it.status == AutoTuneStepStatus.SUCCESS }
                .minByOrNull { it.rttMs ?: Long.MAX_VALUE }
            _state.value = cur.copy(
                running = false,
                finished = true,
                best = winner
            )
            if (activeJob === job) {
                activeJob = null
            }
        }
    }

    private fun updateStep(index: Int, transform: (AutoTuneStepResult) -> AutoTuneStepResult) {
        val cur = _state.value
        val updated = cur.steps.mapIndexed { i, s -> if (i == index) transform(s) else s }
        val bestSoFar = updated
            .filter { it.status == AutoTuneStepStatus.SUCCESS }
            .minByOrNull { it.rttMs ?: Long.MAX_VALUE }
        _state.value = cur.copy(steps = updated, best = bestSoFar)
    }

    private suspend fun probeCandidate(
        context: Context,
        binaryPath: String,
        profile: ConnectionProfile,
        cand: AutoTuneCandidate,
        teams: Boolean,
        vkAuthMode: String,
        credsFilePath: String?,
        hashList: List<String>,
        androidId: String,
        turnHosts: String,
        networkDns: List<String>,
        dtlsPort: Int,
        directPort: Int,
        rawPort: Int
    ): AutoTuneStepResult = withContext(Dispatchers.IO) {
        val isRaw = cand.connectionMode == SettingsStore.CONNECTION_MODE_RAWTUN
        val noDtls = !isRaw && cand.noDtls
        val peer = when {
            isRaw -> PeerAddress.withPort(profile.peer, rawPort)
            noDtls -> PeerAddress.withPort(profile.peer, directPort)
            else -> PeerAddress.ensurePort(profile.peer, dtlsPort)
        }
        val cmd = buildList {
            add(binaryPath)
            add("-diag")
            if (teams) {
                addAll(listOf("-vk-auth", "teams", "-teams-cache", SettingsStore.teamsCacheFile(context).absolutePath))
            } else {
                addAll(listOf("-vk-auth", "account"))
                if (!credsFilePath.isNullOrBlank()) {
                    addAll(listOf("-vk-creds-file", credsFilePath))
                }
            }
            addAll(listOf("-peer", peer))
            addAll(listOf("-vk", hashList.take(SettingsStore.MAX_VK_HASHES).joinToString(",")))
            addAll(listOf("-password", profile.password))
            addAll(listOf("-device-id", androidId))
            addAll(listOf("-mode", if (isRaw) "rawtun" else "vpn"))
            if (noDtls) add("-notls")
            addAll(listOf("-obfs", cand.obfsMode))
            addAll(listOf("-turn-transport", cand.turnTransport))
            if (turnHosts.isNotEmpty()) addAll(listOf("-turn", turnHosts))
            addAll(listOf("-go-dns", cand.goDnsPreset))
            if (networkDns.isNotEmpty()) {
                addAll(listOf("-dns-fallback", networkDns.joinToString(",")))
            }
            addAll(listOf("-diag-ports", "dtls=$dtlsPort,direct=$directPort,raw=$rawPort"))
            profile.diagKey.takeIf { it.isNotBlank() }?.let { addAll(listOf("-diag-key", it)) }
        }

        val process = runCatching {
            ProcessBuilder(cmd)
                .directory(context.filesDir)
                .redirectErrorStream(true)
                .apply { environment()["LD_LIBRARY_PATH"] = context.applicationInfo.nativeLibraryDir }
                .start()
        }.getOrElse {
            return@withContext AutoTuneStepResult(cand, AutoTuneStepStatus.FAILED, message = it.message ?: "Ошибка запуска")
        }

        var diagState = DiagnosticsState(requested = true)
        try {
            coroutineScope {
                val killer = launch {
                    delay(PROBE_TIMEOUT_MS)
                    process.destroyForcibly()
                }
                process.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        val trimmed = line.trim()
                        if (!trimmed.startsWith(ConnectionDiagnostics.LINE_PREFIX)) continue
                        ConnectionDiagnostics.apply(diagState, trimmed)?.let { diagState = it }
                    }
                }
                killer.cancel()
            }
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }

        val verdict = diagState.verdict
        val rtt = verdict?.facts?.get("rtt_ms")?.toLongOrNull()
        return@withContext if (verdict != null && verdict.severity != DiagSeverity.ERROR && rtt != null) {
            AutoTuneStepResult(
                candidate = cand,
                status = AutoTuneStepStatus.SUCCESS,
                rttMs = rtt,
                message = "Работает · ${rtt} мс"
            )
        } else {
            val reason = verdict?.title?.takeIf { it.isNotBlank() } ?: "Таймаут / нет ответа"
            AutoTuneStepResult(
                candidate = cand,
                status = AutoTuneStepStatus.FAILED,
                message = reason
            )
        }
    }

    suspend fun applyCandidate(
        context: Context,
        settingsStore: SettingsStore,
        profilesStore: ProfilesStore,
        profile: ConnectionProfile,
        candidate: AutoTuneCandidate
    ) {
        settingsStore.saveConnectionMode(candidate.connectionMode)
        settingsStore.saveNoDtlsEnabled(candidate.noDtls)
        settingsStore.saveTurnTransport(candidate.turnTransport)
        settingsStore.saveObfsMode(candidate.obfsMode)
        settingsStore.saveGoDns(candidate.goDnsPreset)
        profilesStore.applyProfile(context, profile.id)
    }
}
