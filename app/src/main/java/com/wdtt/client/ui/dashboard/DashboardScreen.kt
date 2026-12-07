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
    val captchaMode by settingsStore.captchaMode.collectAsStateWithLifecycle(initialValue = "auto")
    val captchaSolveMethod by settingsStore.captchaSolveMethod.collectAsStateWithLifecycle(initialValue = "auto")
    val vkTeamsCreds by settingsStore.vkTeamsCreds.collectAsStateWithLifecycle(initialValue = true)
    val obfsMode by settingsStore.obfsMode.collectAsStateWithLifecycle(initialValue = "unified")
    val vkAuthMode by settingsStore.vkAuthMode.collectAsStateWithLifecycle(initialValue = "anonymous")
    val accountPerHash by settingsStore.vkAccountWorkersPerHash.collectAsStateWithLifecycle(
        initialValue = SettingsStore.VK_ACCOUNT_DEFAULT_WORKERS_PER_HASH
    )
    var vkAuthBusy by remember { mutableStateOf(false) }
    var vkLoggedIn by remember { mutableStateOf(VkAuthWebViewManager.hasVkSessionCookie()) }
    var vkAccount by remember { mutableStateOf<VkAccount?>(null) }
    val turnTransportDefault by settingsStore.turnTransport.collectAsStateWithLifecycle(initialValue = SettingsStore.TURN_TRANSPORT_UDP)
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
    val developerModeEnabled by settingsStore.developerModeEnabled.collectAsStateWithLifecycle(initialValue = false)
    val bypassDisclaimerDismissed by settingsStore.bypassDisclaimerDismissed.collectAsStateWithLifecycle(initialValue = false)
    val whitelistReport by WhiteListDetectorManager.report.collectAsStateWithLifecycle()
    val whitelistChecking by WhiteListDetectorManager.isChecking.collectAsStateWithLifecycle()
    val isFreeInternet = WhiteListDetectorManager.isFreeInternetDetected(whitelistReport)
    val isBypassBlockedByFreeInternet = false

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

    val visualState = when {
        tunnelConnecting || tunnelReconnecting -> ConnectionVisualState.CONNECTING
        tunnelRunning && isBypassMode -> ConnectionVisualState.CONNECTED_BYPASS
        tunnelRunning -> ConnectionVisualState.CONNECTED_WIREGUARD
        else -> ConnectionVisualState.IDLE
    }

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
    var sessionSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(tunnelRunning, tunnelConnecting) {
        if (!tunnelRunning && !tunnelConnecting) {
            WhiteListDetectorManager.runCheckIfUnchecked(context)
        }
    }
    LaunchedEffect(tunnelRunning) {
        if (tunnelRunning) {
            val start = System.currentTimeMillis()
            while (tunnelRunning) {
                sessionSeconds = (System.currentTimeMillis() - start) / 1000L
                delay(1000)
            }
        } else {
            sessionSeconds = 0L
        }
    }

    val formattedDuration = remember(sessionSeconds) {
        val hours = sessionSeconds / 3600
        val mins = (sessionSeconds % 3600) / 60
        val secs = sessionSeconds % 60
        if (hours > 0) String.format("%02d:%02d:%02d", hours, mins, secs)
        else String.format("%02d:%02d", mins, secs)
    }

    val hashCount = remember(currentHashes) {
        val count = currentHashes.split(Regex("[,\\s\\n]+")).filter { it.isNotBlank() }.size
        count.coerceIn(1, SettingsStore.MAX_VK_HASHES)
    }

    fun applyModeSwitch(targetMode: DashboardVpnMode, alsoStart: Boolean = false) {
        val candidates = if (targetMode == DashboardVpnMode.REGULAR) wgProfiles else bypassProfiles
        val chosen = candidates.firstOrNull() ?: return
        val wasRunning = tunnelRunning || tunnelConnecting
        scope.launch {
            if (wasRunning) {
                TunnelControl.stop(context.applicationContext)
                delay(450)
            }
            profilesStore.applyProfile(context, chosen.id)
            if (wasRunning || alsoStart) {
                TunnelControl.startFromSavedSettings(context.applicationContext)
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
            topBar = {
                TopAppBar(
                    title = { Text("Исключения приложений") },
                    navigationIcon = {
                        IconButton(onClick = { currentOverlayScreen = null }) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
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
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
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
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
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
                        if (!tunnelRunning && !tunnelConnecting) {
                            onToggleConnection()
                        }
                    }
                )
            }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("🦫", fontSize = 24.sp)
                        Text(
                            text = "Moschata VPN",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showProfilesSheet = true }) {
                        Icon(
                            Icons.Filled.Dns,
                            contentDescription = "Серверы и подписки",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { showSettingsSheet = true }) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = "Настройки",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ═══ 1. Статус и Hero-кнопка (фиксированная высота зоны статуса — интерфейс не прыгает!) ═══
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Верхний блок статуса в пустом месте НАД кнопкой (фиксированная высота 62.dp)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(62.dp)
                ) {
                    Text(
                        text = when (visualState) {
                            ConnectionVisualState.IDLE -> "Готов к подключению"
                            ConnectionVisualState.CONNECTING -> "Установка соединения…"
                            ConnectionVisualState.CONNECTED_WIREGUARD -> "Защищено • Обычный VPN"
                            ConnectionVisualState.CONNECTED_BYPASS -> "Защищено • Обход БС"
                            ConnectionVisualState.DISCONNECTING -> "Отключение…"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = when (visualState) {
                            ConnectionVisualState.CONNECTED_WIREGUARD -> Color(0xFF00E676)
                            ConnectionVisualState.CONNECTED_BYPASS -> Color(0xFF9D4EDD)
                            ConnectionVisualState.CONNECTING -> Color(0xFFFFA726)
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.height(28.dp)
                    ) {
                        when {
                            tunnelRunning -> {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                ) {
                                    Text(
                                        text = "Сессия: $formattedDuration",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                val speedBadge = remember(tunnelStats) {
                                    tunnelStats.split("|")
                                        .map { it.trim() }
                                        .firstOrNull { it.startsWith("↓") || it.startsWith("Трафик:") }
                                        .orEmpty()
                                }
                                if (speedBadge.isNotBlank()) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    ) {
                                        Text(
                                            text = speedBadge,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                            tunnelConnecting -> {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFFFFA726).copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = tunnelStats.takeIf {
                                            it.isNotBlank() && !it.startsWith("RAW", ignoreCase = true)
                                        } ?: "Ожидание ответа сервера…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFFFB74D),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            else -> {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                ) {
                                    val modeHint = when {
                                        !hasActiveServer -> "Подписка не подключена"
                                        selectedMode == DashboardVpnMode.BYPASS -> "Обход БС • VK TURN"
                                        else -> "Обычный VPN • AmneziaWG"
                                    }
                                    Text(
                                        text = modeHint,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                HeroConnectButton(
                    visualState = visualState,
                    onClick = {
                        if (!hasActiveServer && !tunnelRunning && !tunnelConnecting) {
                            Toast.makeText(context, "Сначала добавьте подписку", Toast.LENGTH_SHORT).show()
                            showProfilesSheet = true
                        } else if (
                            !tunnelRunning &&
                            !tunnelConnecting &&
                            selectedMode == DashboardVpnMode.BYPASS &&
                            !bypassDisclaimerDismissed &&
                            !bypassDisclaimerSeenThisSession
                        ) {
                            pendingBypassConnect = true
                            showBypassDisclaimerDialog = true
                        } else {
                            onToggleConnection()
                        }
                    }
                )
            }

            // ═══ 1b. Встроенный баннер ошибки подключения ═══
            AnimatedVisibility(visible = lastFatalError != null && !dismissedError) {
                val errText = lastFatalError.orEmpty()
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = errText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            IconButton(
                                onClick = { dismissedError = true },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Скрыть",
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            if (errText.contains("пароль", true) || errText.contains("mismatch", true)) {
                                OutlinedButton(
                                    onClick = {
                                        val target = activeProfile ?: return@OutlinedButton
                                        if (unbindBusy) return@OutlinedButton
                                        scope.launch {
                                            unbindBusy = true
                                            val subUrl = subscriptions.find { it.groupId == target.groupId }?.url
                                            val res = ProfileUnbindHelper.unbindProfile(context, target, subscriptionUrl = subUrl)
                                            unbindBusy = false
                                            if (res.isSuccess) {
                                                dismissedError = true
                                                Toast.makeText(context, "Устройство отвязано! Нажмите Подключить.", Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, "Ошибка отвязки: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text(if (unbindBusy) "Сброс..." else "Отвязать устройство", fontSize = 12.sp)
                                }
                            }
                            if (errText.contains("AmneziaWG", true) && bypassProfiles.isNotEmpty() && !isBypassBlockedByFreeInternet) {
                                Button(
                                    onClick = {
                                        dismissedError = true
                                        switchMode(DashboardVpnMode.BYPASS)
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text("Переключить на Обход БС", fontSize = 12.sp)
                                }
                            }
                            if ((errText.contains("Обход БС", true) || errText.contains("свободен", true)) && wgProfiles.isNotEmpty()) {
                                Button(
                                    onClick = {
                                        dismissedError = true
                                        switchMode(DashboardVpnMode.REGULAR)
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text("Обычный VPN", fontSize = 12.sp)
                                }
                            }
                            if (errText.contains("Белый Список", true) || errText.contains("свободен", true)) {
                                OutlinedButton(
                                    onClick = { WhiteListDetectorManager.runCheck(viaVpn = false) },
                                    enabled = !whitelistChecking,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text("Тест БС", fontSize = 12.sp)
                                }
                            }
                            if (isBypassMode && bypassProfiles.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { currentOverlayScreen = "autotune" },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text("Автоподбор", fontSize = 12.sp)
                                }
                            }
                            TextButton(
                                onClick = { currentOverlayScreen = "logs" },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text("Открыть логи", fontSize = 12.sp, color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }
            }

            if (profiles.isEmpty()) {
                // Приветственная карточка для нового пользователя без подписки
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Подключите подписку из бота",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Добавьте ссылку подписки из @MoschataVPN_bot, чтобы появились Обычный VPN (AmneziaWG) и Обход Белых Списков.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Button(
                            onClick = { showProfilesSheet = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Добавить подписку")
                        }
                    }
                }
            } else {
                // ═══ 2. Выбор режима подключения прямо под кнопкой ═══
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Режим работы",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModeSelectorTile(
                            modifier = Modifier.weight(1f),
                            emoji = "🛡️",
                            title = "Обычный VPN",
                            subtitle = if (wgProfiles.isNotEmpty()) "AmneziaWG" else "Недоступен",
                            selected = selectedMode == DashboardVpnMode.REGULAR,
                            available = wgProfiles.isNotEmpty(),
                            accentColor = Color(0xFF00E676),
                            onClick = { switchMode(DashboardVpnMode.REGULAR) }
                        )

                        ModeSelectorTile(
                            modifier = Modifier.weight(1f),
                            emoji = "⚡",
                            title = "Обход БС",
                            subtitle = when {
                                bypassProfiles.isEmpty() -> "Недоступен"
                                else -> "VK TURN"
                            },
                            selected = selectedMode == DashboardVpnMode.BYPASS,
                            available = bypassProfiles.isNotEmpty(),
                            accentColor = Color(0xFF9D4EDD),
                            onClick = { switchMode(DashboardVpnMode.BYPASS) }
                        )

                        if (yandexProfiles.isNotEmpty() || yandexDocsEnabled) {
                            ModeSelectorTile(
                                modifier = Modifier.weight(1f),
                                emoji = "📄",
                                title = "Яндекс БС",
                                subtitle = "Скоро",
                                selected = selectedMode == DashboardVpnMode.YANDEX,
                                available = false,
                                accentColor = Color(0xFFFFB74D),
                                onClick = { switchMode(DashboardVpnMode.YANDEX) }
                            )
                        }
                    }
                }

                // ═══ 3. Контекстные настройки выбранного режима ═══
                AnimatedContent(
                    targetState = selectedMode,
                    label = "ModeSettingsTransition"
                ) { mode ->
                    when (mode) {
                        DashboardVpnMode.REGULAR -> {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { showProfilesSheet = true }
                                            .padding(4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("🇳🇱", fontSize = 22.sp)
                                            Column {
                                                Text(
                                                    text = cleanProfileDisplayName(
                                                        activeProfile?.name ?: currentProfileName,
                                                        "Сервер AmneziaWG"
                                                    ),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "Быстрый прямой туннель с обфускацией",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFF00E676)
                                                )
                                            }
                                        }
                                        Icon(
                                            Icons.Filled.KeyboardArrowRight,
                                            contentDescription = "Выбрать сервер",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { currentOverlayScreen = "exceptions" }
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                Icons.Filled.CallSplit,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = "Раздельное туннелирование (Банки / РФ)",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                        Icon(
                                            Icons.Filled.ChevronRight,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        DashboardVpnMode.BYPASS, DashboardVpnMode.YANDEX -> {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                border = BorderStroke(1.dp, Color(0xFF9D4EDD).copy(alpha = 0.28f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (isFreeInternet && wgProfiles.isNotEmpty()) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "💡 Сеть свободна — для скорости подойдёт Обычный VPN",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                TextButton(
                                                    onClick = { switchMode(DashboardVpnMode.REGULAR) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                    modifier = Modifier.height(28.dp)
                                                ) {
                                                    Text("Обычный", fontSize = 11.sp)
                                                }
                                            }
                                        }
                                    }

                                    // Сервер и кнопка отвязки
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { showProfilesSheet = true }
                                                .padding(vertical = 2.dp)
                                        ) {
                                            Text(if (activeProfile?.isPcDevice == true) "💻" else "⚡", fontSize = 20.sp)
                                            Column {
                                                Text(
                                                    text = cleanProfileDisplayName(
                                                        activeProfile?.name ?: currentProfileName,
                                                        "Профиль Обхода БС"
                                                    ),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "Нажмите для смены профиля/устройства",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }

                                        if (activeProfile != null && activeProfile.password.isNotBlank()) {
                                            IconButton(
                                                onClick = {
                                                    if (!unbindBusy) unbindTargetProfile = activeProfile
                                                },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                if (unbindBusy) {
                                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                                } else {
                                                    Icon(
                                                        Icons.Filled.LinkOff,
                                                        contentDescription = "Отвязать устройство",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                                    // Компактный аккордеон тонких настроек обхода БС
                                    val isManualCaptcha = captchaMode == "wv" && captchaSolveMethod == "manual"
                                    val isRjsCaptcha = captchaMode == "rjs"
                                    val captchaSummary = when {
                                        isManualCaptcha -> "Ручная"
                                        isRjsCaptcha -> "Без окна"
                                        else -> "Авто"
                                    }
                                    val protoSummary = if (connectionMode == SettingsStore.CONNECTION_MODE_RAWTUN) "Raw IP" else "WG"
                                    val transportSummary = if (turnTransportDefault == SettingsStore.TURN_TRANSPORT_TCP) "TCP 443" else "UDP"
                                    val vkAccountMode = !vkTeamsCreds && !vkAuthMode.equals("anonymous", ignoreCase = true)
                                    val obfsShort = when (obfsMode) {
                                        "video" -> "Видео"
                                        "unified" -> "Микс"
                                        else -> "Аудио"
                                    }
                                    val totalAccountWorkers = SettingsStore.accountWorkers(hashCount, accountPerHash)
                                    val teamsWorkersCount = SettingsStore.teamsWorkers(workersPerHash)
                                    val bypassSummary = when {
                                        vkTeamsCreds -> "VK Teams · $teamsWorkersCount потоков · $obfsShort · $protoSummary ($transportSummary)"
                                        vkAccountMode -> "Аккаунт VK · ${accountPerHash}×$hashCount ($totalAccountWorkers потоков) · $obfsShort · $protoSummary ($transportSummary)"
                                        else -> "Анонимно · $captchaSummary · $workersPerHash потоков · $obfsShort · $protoSummary ($transportSummary)"
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { bypassSettingsExpanded = !bypassSettingsExpanded }
                                            .padding(vertical = 4.dp, horizontal = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Настройки обхода",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = bypassSummary,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFFCE93D8)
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
                                            // Способ получения TURN-кредов: VK Teams (без входа) или Ссылки VK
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
                                                        enabled = !tunnelRunning,
                                                        onClick = { scope.launch { settingsStore.saveVkTeamsCreds(true) } },
                                                        label = { Text("VK Teams (без входа)") }
                                                    )
                                                    FilterChip(
                                                        selected = !vkTeamsCreds,
                                                        enabled = !tunnelRunning,
                                                        onClick = { scope.launch { settingsStore.saveVkTeamsCreds(false) } },
                                                        label = { Text("Ссылки VK") }
                                                    )
                                                }
                                                Text(
                                                    text = if (vkTeamsCreds) {
                                                        "Ничего настраивать не нужно: ни ссылок на звонки, ни входа в VK."
                                                    } else {
                                                        "Запасной способ через ссылки на звонки VK (анонимно или с аккаунтом)."
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }

                                            // Авторизация VK (только если выбран запасной режим «Ссылки VK»)
                                            AnimatedVisibility(visible = !vkTeamsCreds) {
                                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(
                                                        text = "Авторизация VK",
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
                                                            selected = !vkAccountMode,
                                                            enabled = !tunnelRunning && !vkAuthBusy,
                                                            onClick = { scope.launch { settingsStore.saveVkAuthMode("anonymous") } },
                                                            label = { Text("Анонимно") }
                                                        )
                                                        FilterChip(
                                                            selected = vkAccountMode,
                                                            enabled = !tunnelRunning && !vkAuthBusy,
                                                            onClick = { scope.launch { settingsStore.saveVkAuthMode("account") } },
                                                            label = { Text("Через аккаунт VK") }
                                                        )
                                                    }
                                                    if (vkAccountMode) {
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
                                                }
                                            }

                                            // Прохождение капчи VK (только для «Ссылки VK» в анонимном режиме)
                                            AnimatedVisibility(visible = !vkTeamsCreds && !vkAccountMode) {
                                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(
                                                        text = "Капча VK",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    FlowRow(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        val isAuto = !isManualCaptcha && !isRjsCaptcha

                                                        FilterChip(
                                                            selected = isAuto,
                                                            onClick = {
                                                                scope.launch {
                                                                    settingsStore.saveCaptchaMode("auto")
                                                                    settingsStore.saveCaptchaSolveMethod("auto")
                                                                }
                                                            },
                                                            label = { Text("Авто") }
                                                        )
                                                        FilterChip(
                                                            selected = isManualCaptcha,
                                                            onClick = {
                                                                scope.launch {
                                                                    settingsStore.saveCaptchaMode("wv")
                                                                    settingsStore.saveCaptchaSolveMethod("manual")
                                                                }
                                                            },
                                                            label = { Text("Вручную (окно)") }
                                                        )
                                                        FilterChip(
                                                            selected = isRjsCaptcha,
                                                            onClick = {
                                                                scope.launch {
                                                                    settingsStore.saveCaptchaMode("rjs")
                                                                }
                                                            },
                                                            label = { Text("Без окна (Go)") }
                                                        )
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
                                                            color = Color(0xFF9D4EDD),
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
                                                            color = Color(0xFF9D4EDD),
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
                        }
                    }
                }
            }

            // ═══ 4. Виджет Детектора Белого Списка ═══
            WhiteListTestCard(
                onOpenDetails = { showWhiteListDetails = true },
                onSwitchToBypassMode = { switchMode(DashboardVpnMode.BYPASS) }
            )

            Spacer(modifier = Modifier.height(12.dp))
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
            title = { Text("⚡ Что такое Обход БС", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Этот режим работает через звонки VK и спасает в ситуациях, когда мобильный оператор включает жёсткие ограничения (белые списки) или обычный VPN не подключается.\n\n" +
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
            title = { Text("Отвязать устройство?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Сбросить привязку устройства для профиля «${cleanProfileDisplayName(target.name, "Обход БС")}»?\n\n" +
                    "Сервер очистит запомненный идентификатор устройства (Device ID)."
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
                                Toast.makeText(context, "Устройство отвязано от сервера!", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Ошибка отвязки: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    enabled = !unbindBusy
                ) {
                    Text(if (unbindBusy) "Сброс…" else "Отвязать")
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
private fun ModeSelectorTile(
    modifier: Modifier = Modifier,
    emoji: String,
    title: String,
    subtitle: String,
    selected: Boolean,
    available: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = when {
            selected -> accentColor.copy(alpha = 0.18f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = when {
                selected -> accentColor
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            }
        ),
        modifier = modifier
            .alpha(if (available) 1f else 0.52f)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(emoji, fontSize = 20.sp)
            Text(
                text = title,
                fontSize = 12.5.sp,
                letterSpacing = (-0.2).sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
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
