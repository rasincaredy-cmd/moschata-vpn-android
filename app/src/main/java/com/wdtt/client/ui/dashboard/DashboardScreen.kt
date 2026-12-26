package com.wdtt.client.ui.dashboard

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wdtt.client.*
import com.wdtt.client.detector.WhiteListDetectorManager
import com.wdtt.client.ui.ExceptionsTab
import com.wdtt.client.ui.LogsTab
import com.wdtt.client.ui.detector.WhiteListDetailsSheet
import com.wdtt.client.ui.detector.WhiteListTestCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class DashboardVpnMode {
    REGULAR,
    BYPASS,
    YANDEX
}

private val LEADING_PROFILE_EMOJIS = setOf("⚡", "📄", "🛡", "🛡️", "🌐", "💻")

internal fun cleanProfileDisplayName(name: String, fallback: String): String {
    var result = name.trim()
    while (result.isNotEmpty()) {
        val prev = result
        // Убираем ведущие маркеры режима (⚡, 📄, 🛡️, 💻, 🌐)
        for (marker in LEADING_PROFILE_EMOJIS) {
            if (result.startsWith(marker)) {
                result = result.removePrefix(marker).trimStart()
            }
        }
        // Убираем ведущие эмодзи-флаги (пара Regional Indicator Symbols: 2 суррогатные пары = 4 Char)
        if (result.length >= 4 &&
            Character.isHighSurrogate(result[0]) && Character.isLowSurrogate(result[1]) &&
            Character.isHighSurrogate(result[2]) && Character.isLowSurrogate(result[3])
        ) {
            val cp1 = Character.codePointAt(result, 0)
            val cp2 = Character.codePointAt(result, 2)
            if (cp1 in 0x1F1E6..0x1F1FF && cp2 in 0x1F1E6..0x1F1FF) {
                result = result.substring(4).trimStart()
            }
        }
        // Убираем вариационные селекторы на всякий случай
        result = result.trimStart('\uFE0F', ' ')
        if (result == prev) break
    }
    return result.ifBlank { fallback }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    settingsStore: SettingsStore,
    onToggleConnection: () -> Unit,
    onScanQr: () -> Unit,
    onShowUpdateDialog: (AppReleaseInfo) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profilesStore = remember { ProfilesStore(context) }

    val tunnelRunning by TunnelManager.running.collectAsStateWithLifecycle()
    val tunnelConnecting by TunnelManager.isConnecting.collectAsStateWithLifecycle()
    val tunnelReconnecting by TunnelManager.isReconnecting.collectAsStateWithLifecycle()
    val tunnelStats by TunnelManager.stats.collectAsStateWithLifecycle()
    val lastFatalError by TunnelManager.lastFatalError.collectAsStateWithLifecycle()

    val currentProfileName by settingsStore.currentProfileName.collectAsStateWithLifecycle(initialValue = "")
    val currentPeer by settingsStore.peer.collectAsStateWithLifecycle(initialValue = "")
    val currentHashes by settingsStore.vkHashes.collectAsStateWithLifecycle(initialValue = "")
    val currentProfileId by settingsStore.currentProfileId.collectAsStateWithLifecycle(initialValue = "")
    val activeProtocolType by settingsStore.activeProtocolType.collectAsStateWithLifecycle(initialValue = ConnectionProfile.PROTOCOL_QWDTT)
    val yandexDocsEnabled by settingsStore.yandexDocsEnabled.collectAsStateWithLifecycle(initialValue = false)

    // Настройки обхода для контекстной панели прямо на главном экране
    val connectionMode by settingsStore.connectionMode.collectAsStateWithLifecycle(initialValue = SettingsStore.CONNECTION_MODE_VPN)
    val workersPerHash by settingsStore.workersPerHash.collectAsStateWithLifecycle(initialValue = 9)
    val turnTransport by settingsStore.turnTransport.collectAsStateWithLifecycle(initialValue = SettingsStore.TURN_TRANSPORT_UDP)
    val vkTeamsCreds by settingsStore.vkTeamsCreds.collectAsStateWithLifecycle(initialValue = true)
    val obfsMode by settingsStore.obfsMode.collectAsStateWithLifecycle(initialValue = "unified")
    val accountPerHash by settingsStore.vkAccountWorkersPerHash.collectAsStateWithLifecycle(
        initialValue = SettingsStore.VK_ACCOUNT_DEFAULT_WORKERS_PER_HASH
    )
    var vkAuthBusy by remember { mutableStateOf(false) }
    var vkLoggedIn by remember { mutableStateOf(VkAuthWebViewManager.hasVkSessionCookie()) }
    var vkAccount by remember { mutableStateOf<VkAccount?>(null) }
    var bypassSettingsExpanded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(vkLoggedIn, vkTeamsCreds) {
        vkAccount = if (!vkTeamsCreds && vkLoggedIn) VkAccountInfo.current(context) else null
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vkLoggedIn = VkAuthWebViewManager.hasVkSessionCookie()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val profiles by profilesStore.profiles.collectAsStateWithLifecycle(initialValue = emptyList())
    val subscriptions by profilesStore.subscriptions.collectAsStateWithLifecycle(initialValue = emptyList())
    val bypassDisclaimerDismissed by settingsStore.bypassDisclaimerDismissed.collectAsStateWithLifecycle(initialValue = false)
    val activeProfile = remember(profiles, currentProfileId) { profiles.find { it.id == currentProfileId } }

    val wgProfiles = remember(profiles) {
        profiles.filter { it.isWireGuard }.sortedBy { it.isPcDevice }
    }
    val bypassProfiles = remember(profiles) {
        profiles.filter { !it.isWireGuard && !it.isYandexDocs }.sortedBy { it.isPcDevice }
    }
    val yandexProfiles = remember(profiles) {
        profiles.filter { it.isYandexDocs }.sortedBy { it.isPcDevice }
    }

    val selectedMode = remember(activeProfile, activeProtocolType, currentPeer, currentHashes, wgProfiles, bypassProfiles) {
        when {
            activeProfile?.isWireGuard == true || activeProtocolType == ConnectionProfile.PROTOCOL_WIREGUARD ->
                DashboardVpnMode.REGULAR
            activeProfile?.isYandexDocs == true || activeProtocolType == ConnectionProfile.PROTOCOL_YANDEX_DOCS ->
                DashboardVpnMode.YANDEX
            bypassProfiles.isNotEmpty() || currentHashes.isNotBlank() || currentPeer.contains(":5600") ->
                DashboardVpnMode.BYPASS
            wgProfiles.isNotEmpty() ->
                DashboardVpnMode.REGULAR
            else ->
                DashboardVpnMode.BYPASS
        }
    }

    val isRegularMode = selectedMode == DashboardVpnMode.REGULAR
    val isYandexMode = selectedMode == DashboardVpnMode.YANDEX
    val isBypassMode = selectedMode == DashboardVpnMode.BYPASS
    val hasActiveServer = activeProfile != null || currentProfileName.isNotBlank() || currentPeer.isNotBlank()

    var showProfilesSheet by rememberSaveable { mutableStateOf(false) }
    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var showWhiteListDetails by rememberSaveable { mutableStateOf(false) }
    var showBypassDisclaimerDialog by rememberSaveable { mutableStateOf(false) }
    var bypassDisclaimerSeenThisSession by rememberSaveable { mutableStateOf(false) }
    var pendingBypassConnect by rememberSaveable { mutableStateOf(false) }
    var unbindTargetProfile by remember { mutableStateOf<ConnectionProfile?>(null) }
    var unbindBusy by remember { mutableStateOf(false) }
    var dismissedError by remember(lastFatalError) { mutableStateOf(false) }

    // Полноэкранные вложенные просмотры
    var currentOverlayScreen by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = currentOverlayScreen != null) {
        currentOverlayScreen = null
    }

    // Таймер сессии
    LaunchedEffect(tunnelRunning, tunnelConnecting) {
        if (!tunnelRunning && !tunnelConnecting) {
            WhiteListDetectorManager.runCheckIfUnchecked(context)
        }
    }
    val started by TunnelManager.attemptSince.collectAsStateWithLifecycle()
    val connected by TunnelManager.connectedSinceMs.collectAsStateWithLifecycle()
    val stage by TunnelManager.stage.collectAsStateWithLifecycle()
    val proxy by TunnelManager.socksOnly.collectAsStateWithLifecycle()
    val rules by settingsStore.directRules.collectAsStateWithLifecycle(initialValue = null)
    val applied by AppliedRules.current.collectAsStateWithLifecycle()
    val busy = tunnelConnecting || tunnelReconnecting
    val online = tunnelRunning && !busy
    val welcome = !hasActiveServer && profiles.isEmpty() && !online && !busy
    val error = lastFatalError?.takeUnless { online || busy || dismissedError || welcome }
    var formattedDuration by remember { mutableStateOf("00:00") }
    LaunchedEffect(busy, started, online, connected) {
        while (busy || online) {
            val age = if (busy) android.os.SystemClock.elapsedRealtime() - started
                else System.currentTimeMillis() - connected
            val sec = (age / 1000).coerceAtLeast(0)
            formattedDuration = if (sec >= 3600) "%d:%02d:%02d".format(sec/3600, sec/60%60, sec%60)
                else "%02d:%02d".format(sec/60, sec%60)
            delay(1000)
        }
    }

    val hashCount = remember(currentHashes) {
        val count = currentHashes.split(Regex("[,\\s\\n]+")).filter { it.isNotBlank() }.size
        count.coerceIn(1, SettingsStore.MAX_VK_HASHES)
    }

    fun applyModeSwitch(targetMode: DashboardVpnMode, alsoStart: Boolean = false) {
        val candidates = if (targetMode == DashboardVpnMode.REGULAR) wgProfiles else bypassProfiles
        val chosen = candidates.firstOrNull()
        if (chosen == null) {
            if (targetMode == selectedMode && hasActiveServer && alsoStart) onToggleConnection()
            else showProfilesSheet = true
            return
        }
        val wasRunning = tunnelRunning || tunnelConnecting
        scope.launch {
            if (wasRunning) {
                TunnelControl.stop(context.applicationContext)
                val stopped = kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                    while (TunnelManager.running.value || TunnelManager.isConnecting.value) delay(50)
                    true
                }
                if (stopped != true) {
                    Toast.makeText(context, "VPN ещё отключается. Повторите выбор режима.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
            }
            TunnelManager.lastFatalError.value = null
            if (selectedMode != targetMode || activeProfile == null) profilesStore.applyProfile(context, chosen.id)
            if ((wasRunning || alsoStart) && !TunnelManager.running.value && !TunnelManager.isConnecting.value) {
                onToggleConnection()
                if (wasRunning) {
                    Toast.makeText(
                        context,
                        "Переподключение: ${if (targetMode == DashboardVpnMode.REGULAR) "Обычный VPN" else "Обход БС"}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    fun switchMode(targetMode: DashboardVpnMode) {
        if (targetMode == selectedMode && activeProfile != null) return
        if (targetMode == DashboardVpnMode.YANDEX) {
            Toast.makeText(
                context,
                "Обход через Яндекс.Документы (OpenFlux) находится в разработке",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val candidates = if (targetMode == DashboardVpnMode.REGULAR) wgProfiles else bypassProfiles
        if (candidates.isEmpty()) {
            val msg = if (targetMode == DashboardVpnMode.REGULAR) {
                "В вашей подписке нет профиля Обычного VPN"
            } else {
                "В вашей подписке нет профиля Обхода БС"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            showProfilesSheet = true
            return
        }
        if (targetMode == DashboardVpnMode.BYPASS && !bypassDisclaimerDismissed && !bypassDisclaimerSeenThisSession) {
            pendingBypassConnect = false
            showBypassDisclaimerDialog = true
            return
        }
        applyModeSwitch(targetMode)
    }

    if (currentOverlayScreen == "exceptions") {
        Scaffold(
            bottomBar = {
                HomeNavigation(1, { currentOverlayScreen = null }, {},
                    { currentOverlayScreen = null; showProfilesSheet = true },
                    { currentOverlayScreen = null; showSettingsSheet = true })
            },
            topBar = {
                TopAppBar(
                    title = { Text("Без VPN") },
                    navigationIcon = {
                        IconButton(onClick = { currentOverlayScreen = null }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                        }
                    }
                )
            }
        ) { padding ->
            Box(modifier = Modifier.padding(padding)) {
                ExceptionsTab()
            }
        }
        return
    }

    if (currentOverlayScreen == "logs") {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Журнал работы") },
                    navigationIcon = {
                        IconButton(onClick = { currentOverlayScreen = null }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                        }
                    }
                )
            }
        ) { padding ->
            Box(modifier = Modifier.padding(padding)) {
                LogsTab()
            }
        }
        return
    }

    if (currentOverlayScreen == "autotune") {
        val targetBypass = remember(activeProfile, bypassProfiles) {
            if (activeProfile != null && !activeProfile.isWireGuard && !activeProfile.isYandexDocs) activeProfile
            else bypassProfiles.firstOrNull()
        }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Автоподбор БС") },
                    navigationIcon = {
                        IconButton(onClick = {
                            BypassAutoTuner.stop()
                            currentOverlayScreen = null
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                        }
                    }
                )
            }
        ) { padding ->
            Box(modifier = Modifier.padding(padding)) {
                AutoTuneScreen(
                    settingsStore = settingsStore,
                    profilesStore = profilesStore,
                    bypassProfile = targetBypass,
                    currentHashes = currentHashes,
                    tunnelActive = tunnelRunning || tunnelConnecting,
                    onApplyAndConnect = {
                        currentOverlayScreen = null
                        dismissedError = true
                        TunnelManager.lastFatalError.value = null
                        if (!tunnelRunning && !tunnelConnecting) {
                            onToggleConnection()
                        }
                    }
                )
            }
        }
        return
    }


    fun toggle() {
        if (!online && !busy && !hasActiveServer) {
            showProfilesSheet = true
        } else if (!online && !busy && isBypassMode && !bypassDisclaimerDismissed && !bypassDisclaimerSeenThisSession) {
            pendingBypassConnect = true
            showBypassDisclaimerDialog = true
        } else {
            onToggleConnection()
        }
    }

    val tryBypass = error != null && isRegularMode && bypassProfiles.isNotEmpty() &&
        error.contains("AmneziaWG", true)
    val mode = when {
        isRegularMode -> "Обычный VPN · AmneziaWG"
        isYandexMode -> "Яндекс.Документы"
        vkTeamsCreds -> "Обход через VK Teams"
        else -> "Обход через аккаунт VK"
    }
    Scaffold(bottomBar = {
        HomeNavigation(when {
            showSettingsSheet -> 3
            showProfilesSheet -> 2
            else -> 0
        }, {}, { currentOverlayScreen = "exceptions" }, { showProfilesSheet = true }, { showSettingsSheet = true })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 580.dp).fillMaxWidth()) {
                Brand()
                ConnectionHeader(
                    online = online && !proxy,
                    title = when {
                        welcome -> "Добро пожаловать"
                        busy -> if (tunnelReconnecting) "Восстанавливаем связь" else "Подключение"
                        online && proxy -> "Прокси включён"
                        online -> "VPN включён"
                        error != null -> connectionFailure(error, isRegularMode, stage)
                        else -> "VPN выключен"
                    },
                    detail = when {
                        welcome -> "Добавьте подписку для этого устройства"
                        busy -> stage.description
                        online && proxy -> "Только SOCKS5, без VPN"
                        online -> mode
                        error != null -> "Соединение без VPN"
                        isBypassMode && connectionMode == SettingsStore.CONNECTION_MODE_SOCKS -> "Режим SOCKS5 без VPN"
                        else -> "Соединение без VPN"
                    },
                    duration = formattedDuration.takeIf { busy },
                    action = when {
                        welcome -> null
                        busy -> "Отменить"
                        online -> "Отключить"
                        tryBypass -> "Попробовать обход"
                        error != null -> "Повторить"
                        !hasActiveServer -> "Выбрать профиль"
                        else -> "Подключить"
                    },
                    onAction = {
                        if (tryBypass) {
                            if (!bypassDisclaimerDismissed && !bypassDisclaimerSeenThisSession) {
                                pendingBypassConnect = true
                                showBypassDisclaimerDialog = true
                            } else applyModeSwitch(DashboardVpnMode.BYPASS, alsoStart = true)
                        } else toggle()
                    }
                )
                Column(Modifier.padding(horizontal = 20.dp)) {
                    if (welcome) {
                        Welcome(profilesStore, onScanQr)
                    } else {
                        if (online) SessionStats(tunnelStats, formattedDuration)
                        if (error != null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                if (tryBypass) TextButton(onClick = ::toggle) { Text("Повторить") }
                                TextButton(onClick = { currentOverlayScreen = "logs" }) { Text("Журнал") }
                                TextButton(onClick = { dismissedError = true }) { Text("Скрыть") }
                            }
                            if (error.contains("привязан", true) && activeProfile != null && activeProfile.password.isNotBlank()) {
                                TextButton(onClick = { unbindTargetProfile = activeProfile }, enabled = !unbindBusy) {
                                    Text("Привязать к этому телефону")
                                }
                            }
                            val errText = error
                            if (errText.contains("анонимный", true) || errText.contains("аккаунт VK", true)) {
                                Button(
                                    onClick = {
                                        if (vkAuthBusy) return@Button
                                        scope.launch {
                                            vkAuthBusy = true
                                            try {
                                                val res = VkAccountSetup.enableAndLogin(context)
                                                vkLoggedIn = VkAuthWebViewManager.hasVkSessionCookie()
                                                if (res.isSuccess) {
                                                    dismissedError = true
                                                    TunnelManager.lastFatalError.value = null
                                                    Toast.makeText(context, "Вход в VK выполнен, подключаюсь", Toast.LENGTH_SHORT).show()
                                                    onToggleConnection()
                                                } else {
                                                    Toast.makeText(context, "VK: ${res.exceptionOrNull()?.message ?: "ошибка входа"}", Toast.LENGTH_LONG).show()
                                                }
                                            } finally {
                                                vkAuthBusy = false
                                            }
                                        }
                                    },
                                    enabled = !vkAuthBusy,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text(if (vkAuthBusy) "Ожидание…" else "Войти в VK", fontSize = 12.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        Text("Режим подключения", fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        Spacer(Modifier.height(10.dp))
                        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
                            Column {
                                ModeRow("Обычный VPN", "Напрямую через AmneziaWG", Icons.Outlined.Language, isRegularMode) {
                                    switchMode(DashboardVpnMode.REGULAR)
                                }
                                HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outlineVariant)
                                ModeRow("Обход", if (vkTeamsCreds) "Через VK Teams при ограничениях" else "Через аккаунт VK",
                                    Icons.AutoMirrored.Outlined.CallSplit, isBypassMode) { switchMode(DashboardVpnMode.BYPASS) }
                                if (isYandexMode || yandexProfiles.isNotEmpty() || yandexDocsEnabled) {
                                    Text("Яндекс.Документы в разработке", Modifier.padding(16.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val direct = rules
                    if (direct != null) {
                        val active = if (online) applied else null
                        val summary = when {
                            online && proxy -> "В режиме SOCKS5 правила VPN не действуют"
                            active != null && active.rules != direct -> "Переподключитесь для применения изменений"
                            !direct.hasExceptions -> "Исключения выключены"
                            direct.whitelist -> "Через VPN идут только выбранные приложения. Остальные видят IP провайдера"
                            active != null && (active.routes.truncated || active.routes.unresolved.isNotEmpty()) ->
                                "Часть правил не применена. При прямом доступе виден IP провайдера"
                            direct.usePresets && direct.groups.isNotEmpty() ->
                                "Российские сервисы из списка увидят IP провайдера"
                            else -> "Выбранные сервисы увидят IP провайдера"
                        }
                        SummaryRow("Сайты и приложения без VPN", summary, Icons.Outlined.Widgets) {
                            currentOverlayScreen = "exceptions"
                        }
                    }
                    if (!welcome && isBypassMode) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(Modifier.padding(vertical = 10.dp)) {
                            val protoSummary = if (connectionMode == SettingsStore.CONNECTION_MODE_RAWTUN) "Raw IP" else "WG"
                            val transportSummary = if (turnTransport == SettingsStore.TURN_TRANSPORT_TCP) "TCP 443" else "UDP"
                            val vkAccountMode = !vkTeamsCreds
                            val obfsShort = when (obfsMode) {
                                "video" -> "Видео"
                                "unified" -> "Микс"
                                else -> "Аудио"
                            }
                            val totalAccountWorkers = SettingsStore.accountWorkers(hashCount, accountPerHash)
                            val teamsWorkersCount = SettingsStore.teamsWorkers(workersPerHash)
                            val bypassSummary = if (vkTeamsCreds) {
                                "VK Teams · $teamsWorkersCount потоков · $obfsShort · $protoSummary ($transportSummary)"
                            } else {
                                "Аккаунт VK · ${accountPerHash}×$hashCount ($totalAccountWorkers потоков) · $obfsShort · $protoSummary ($transportSummary)"
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { bypassSettingsExpanded = !bypassSettingsExpanded }
                                    .heightIn(min = 48.dp)
                                    .padding(vertical = 4.dp, horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Настройки обхода",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = bypassSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = if (bypassSettingsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = if (bypassSettingsExpanded) "Свернуть настройки" else "Развернуть настройки",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            AnimatedVisibility(visible = bypassSettingsExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    // Способ получения TURN-кредов: VK Teams (без входа) или Аккаунт VK
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "Способ подключения",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            FilterChip(
                                                selected = vkTeamsCreds,
                                                enabled = !tunnelRunning && !vkAuthBusy,
                                                onClick = { scope.launch { settingsStore.saveVkTeamsCreds(true) } },
                                                label = { Text("VK Teams (без входа)") }
                                            )
                                            FilterChip(
                                                selected = !vkTeamsCreds,
                                                enabled = !tunnelRunning && !vkAuthBusy,
                                                onClick = {
                                                    scope.launch {
                                                        settingsStore.saveVkTeamsCreds(false)
                                                        settingsStore.saveVkAuthMode("account")
                                                    }
                                                },
                                                label = { Text("Аккаунт VK") }
                                            )
                                        }
                                        Text(
                                            text = if (vkTeamsCreds) {
                                                "Ничего настраивать не нужно: ни ссылок на звонки, ни входа в VK."
                                            } else {
                                                "Запасной способ через аккаунт VK (лучше использовать дополнительный аккаунт)."
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    // Вход в аккаунт VK (только если выбран запасной режим «Аккаунт VK»)
                                    AnimatedVisibility(visible = !vkTeamsCreds) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        vkAuthBusy = true
                                                        try {
                                                            val result = VkAuthWebViewManager.loginOnly(context)
                                                            result.onSuccess {
                                                                vkLoggedIn = true
                                                                vkAccount = VkAccountInfo.current(context)
                                                                Toast.makeText(context, "Вход в VK выполнен", Toast.LENGTH_SHORT).show()
                                                            }.onFailure {
                                                                vkLoggedIn = VkAuthWebViewManager.hasVkSessionCookie()
                                                                Toast.makeText(context, "VK: ${it.message ?: "ошибка входа"}", Toast.LENGTH_LONG).show()
                                                            }
                                                        } finally {
                                                            vkAuthBusy = false
                                                        }
                                                    }
                                                },
                                                enabled = !tunnelRunning && !vkAuthBusy,
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text(
                                                    when {
                                                        vkAuthBusy -> "Ожидание входа VK..."
                                                        vkLoggedIn && vkAccount != null -> "${vkAccount!!.name} ✓ (сменить)"
                                                        vkLoggedIn -> "Аккаунт VK ✓ (сменить)"
                                                        else -> "Войти в VK"
                                                    },
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (vkLoggedIn) {
                                                TextButton(
                                                    onClick = {
                                                        VkAuthWebViewManager.clearVkAuthCookies()
                                                        VkCallLiveness.resetToken()
                                                        vkLoggedIn = false
                                                        vkAccount = null
                                                        Toast.makeText(context, "Сессия VK очищена", Toast.LENGTH_SHORT).show()
                                                    },
                                                    enabled = !tunnelRunning && !vkAuthBusy
                                                ) {
                                                    Text("Выйти", fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }

                                    // Маскировка трафика (Аудио / Видео / Микс голос+видео)
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "Маскировка",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            listOf("audio" to "Аудио", "video" to "Видео", "unified" to "Микс").forEach { (mode, label) ->
                                                FilterChip(
                                                    selected = obfsMode == mode,
                                                    enabled = !tunnelRunning,
                                                    onClick = { scope.launch { settingsStore.saveObfsMode(mode) } },
                                                    label = { Text(label, maxLines = 1) },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                        Text(
                                            text = when (obfsMode) {
                                                "video" -> "Трафик выглядит как видеозвонок VK (H.264)."
                                                "unified" -> "Как настоящий звонок: мелкие пакеты идут голосом, крупные — видео."
                                                else -> "Трафик выглядит как голосовой звонок VK (OPUS)."
                                            } + if (tunnelRunning) " Сменить можно после отключения." else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    // Мощность потоков — ползунком как в оригинале
                                    if (vkAccountMode) {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Потоков на ссылку",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = "$accountPerHash · всего $totalAccountWorkers",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.clearAndSetSemantics { }
                                                )
                                            }
                                            CompactSteppedSlider(
                                                value = accountPerHash.toFloat(),
                                                onValueChange = { raw ->
                                                    val value = raw.roundToInt()
                                                        .coerceIn(1, SettingsStore.VK_ACCOUNT_MAX_WORKERS_PER_HASH)
                                                    if (value != accountPerHash) {
                                                        scope.launch { settingsStore.saveVkAccountWorkersPerHash(value) }
                                                    }
                                                },
                                                valueRange = 1f..SettingsStore.VK_ACCOUNT_MAX_WORKERS_PER_HASH.toFloat(),
                                                stepSize = 1f,
                                                enabled = !tunnelRunning,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            val overDefault = accountPerHash > SettingsStore.VK_ACCOUNT_DEFAULT_WORKERS_PER_HASH
                                            Text(
                                                text = if (overDefault) {
                                                    "Без запаса: лимит VK — 10 на ссылку, рекомендуем ${SettingsStore.VK_ACCOUNT_DEFAULT_WORKERS_PER_HASH}"
                                                } else {
                                                    "Квота VK — 10 на ссылку (рекомендуем ${SettingsStore.VK_ACCOUNT_DEFAULT_WORKERS_PER_HASH})"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (overDefault) MaterialTheme.colorScheme.tertiary
                                                else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else {
                                        val maxWorkers = SettingsStore.maxWorkers(
                                            accountMode = false,
                                            hashCount = hashCount,
                                            teams = vkTeamsCreds
                                        ).toFloat()
                                        val step = SettingsStore.WORKERS_PER_VK_GROUP.toFloat()
                                        val clampedWorkers = (
                                            ((workersPerHash.toFloat().coerceIn(step, maxWorkers) / step).roundToInt()) *
                                                SettingsStore.WORKERS_PER_VK_GROUP
                                            ).coerceIn(SettingsStore.WORKERS_PER_VK_GROUP, maxWorkers.toInt())

                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Мощность потоков",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = "$clampedWorkers потоков",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.clearAndSetSemantics { }
                                                )
                                            }
                                            CompactSteppedSlider(
                                                value = clampedWorkers.toFloat(),
                                                onValueChange = { raw ->
                                                    val snapped = ((raw / step).roundToInt() * SettingsStore.WORKERS_PER_VK_GROUP)
                                                        .coerceIn(SettingsStore.WORKERS_PER_VK_GROUP, maxWorkers.toInt())
                                                    if (snapped != workersPerHash) {
                                                        scope.launch { settingsStore.saveWorkersPerHash(snapped) }
                                                    }
                                                },
                                                valueRange = step..maxWorkers,
                                                stepSize = step,
                                                enabled = !tunnelRunning,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            if (vkTeamsCreds) {
                                                Text(
                                                    text = "Звонков будет создано: ${clampedWorkers / SettingsStore.WORKERS_PER_VK_GROUP}. Рекомендуем 18–36 потоков.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }

                                    // Протокол и транспорт обхода
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "Режим обхода и транспорт",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            FilterChip(
                                                selected = connectionMode == SettingsStore.CONNECTION_MODE_VPN,
                                                onClick = { scope.launch { settingsStore.saveConnectionMode(SettingsStore.CONNECTION_MODE_VPN) } },
                                                label = { Text("WireGuard (56000)") }
                                            )
                                            FilterChip(
                                                selected = connectionMode == SettingsStore.CONNECTION_MODE_RAWTUN,
                                                onClick = { scope.launch { settingsStore.saveConnectionMode(SettingsStore.CONNECTION_MODE_RAWTUN) } },
                                                label = { Text("Raw IP (56003)") }
                                            )
                                            FilterChip(
                                                selected = turnTransport == SettingsStore.TURN_TRANSPORT_TCP,
                                                onClick = {
                                                    val next = if (turnTransport == SettingsStore.TURN_TRANSPORT_TCP) {
                                                        SettingsStore.TURN_TRANSPORT_UDP
                                                    } else {
                                                        SettingsStore.TURN_TRANSPORT_TCP
                                                    }
                                                    scope.launch { settingsStore.saveTurnTransport(next) }
                                                },
                                                label = {
                                                    Text(if (turnTransport == SettingsStore.TURN_TRANSPORT_TCP) "TURN: TCP 443" else "TURN: UDP")
                                                }
                                            )
                                        }

                                        OutlinedButton(
                                            onClick = { currentOverlayScreen = "autotune" },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Icon(Icons.Filled.Tune, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Автоподбор настроек под оператора", fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    WhiteListTestCard(
                        onOpenDetails = { showWhiteListDetails = true },
                        onSwitchToBypassMode = { switchMode(DashboardVpnMode.BYPASS) }
                    )
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }

    // ═══ Bottom Sheets ═══
    if (showProfilesSheet) {
        ProfilesBottomSheet(
            profilesStore = profilesStore,
            settingsStore = settingsStore,
            onDismiss = { showProfilesSheet = false },
            onScanQr = onScanQr
        )
    }

    if (showSettingsSheet) {
        SettingsSheet(
            settingsStore = settingsStore,
            onDismiss = { showSettingsSheet = false },
            onOpenExceptions = {
                showSettingsSheet = false
                currentOverlayScreen = "exceptions"
            },
            onOpenLogs = {
                showSettingsSheet = false
                currentOverlayScreen = "logs"
            },
            onShowUpdateDialog = { release ->
                showSettingsSheet = false
                onShowUpdateDialog(release)
            }
        )
    }

    if (showWhiteListDetails) {
        WhiteListDetailsSheet(
            onDismiss = { showWhiteListDetails = false }
        )
    }

    if (showBypassDisclaimerDialog) {
        AlertDialog(
            onDismissRequest = { showBypassDisclaimerDialog = false },
            title = { Text("Как работает обход", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Обход подключается через VK. Попробуйте его, если оператор ограничивает доступ к сайтам или обычный VPN не отвечает.\n\n" +
                    "В обычной сети рекомендуем «Обычный VPN» — он быстрее и экономичнее для батареи."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBypassDisclaimerDialog = false
                        bypassDisclaimerSeenThisSession = true
                        val startAfter = pendingBypassConnect
                        pendingBypassConnect = false
                        scope.launch {
                            settingsStore.saveBypassDisclaimerDismissed(true)
                        }
                        applyModeSwitch(DashboardVpnMode.BYPASS, alsoStart = startAfter)
                    }
                ) {
                    Text("Не показывать")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (wgProfiles.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                showBypassDisclaimerDialog = false
                                pendingBypassConnect = false
                            }
                        ) {
                            Text("Отмена")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            showBypassDisclaimerDialog = false
                            bypassDisclaimerSeenThisSession = true
                            val startAfter = pendingBypassConnect
                            pendingBypassConnect = false
                            applyModeSwitch(DashboardVpnMode.BYPASS, alsoStart = startAfter)
                        }
                    ) {
                        Text("Понятно")
                    }
                }
            }
        )
    }

    if (unbindTargetProfile != null) {
        val target = unbindTargetProfile!!
        AlertDialog(
            onDismissRequest = { if (!unbindBusy) unbindTargetProfile = null },
            title = { Text("Сменить устройство?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Сбросить привязку профиля и подключить VPN на этом телефоне? На другом устройстве этот профиль может перестать работать."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (unbindBusy) return@Button
                        scope.launch {
                            unbindBusy = true
                            val subUrl = subscriptions.find { it.groupId == target.groupId }?.url
                            val res = ProfileUnbindHelper.unbindProfile(context, target, subscriptionUrl = subUrl)
                            unbindBusy = false
                            unbindTargetProfile = null
                            if (res.isSuccess) {
                                if (settingsStore.currentProfileId.first() == target.id &&
                                    !TunnelManager.running.value && !TunnelManager.isConnecting.value) {
                                    TunnelManager.lastFatalError.value = null
                                    onToggleConnection()
                                }
                            } else {
                                Toast.makeText(context, "Ошибка отвязки: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    enabled = !unbindBusy
                ) {
                    Text(if (unbindBusy) "Сброс…" else "Подключить")
                }
            },
            dismissButton = {
                TextButton(onClick = { unbindTargetProfile = null }, enabled = !unbindBusy) {
                    Text("Отмена")
                }
            }
        )
    }
}


@Composable
private fun CompactSteppedSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    stepSize: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    fun snap(raw: Float): Float {
        val min = valueRange.start
        val max = valueRange.endInclusive
        val snapped = (((raw - min) / stepSize).roundToInt() * stepSize) + min
        return snapped.coerceIn(min, max)
    }

    val steps = (((valueRange.endInclusive - valueRange.start) / stepSize).roundToInt() - 1).coerceAtLeast(0)
    val clampedValue = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val valueLabel = clampedValue.toInt().toString()

    Slider(
        value = clampedValue,
        onValueChange = { onValueChange(snap(it)) },
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        modifier = modifier.semantics {
            contentDescription = "Количество потоков"
            stateDescription = "$valueLabel, от ${valueRange.start.toInt()} до ${valueRange.endInclusive.toInt()}"
        }
    )
}
