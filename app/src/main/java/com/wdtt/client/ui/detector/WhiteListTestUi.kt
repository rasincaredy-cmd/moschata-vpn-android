package com.wdtt.client.ui.detector

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wdtt.client.TunnelManager
import com.wdtt.client.detector.DetectionReport
import com.wdtt.client.detector.ProbeResult
import com.wdtt.client.detector.WhiteListDetector
import com.wdtt.client.detector.WhiteListDetectorManager

@Composable
fun WhiteListTestCard(
    modifier: Modifier = Modifier,
    onOpenDetails: () -> Unit,
    onSwitchToBypassMode: (() -> Unit)? = null
) {
    val report by WhiteListDetectorManager.report.collectAsStateWithLifecycle()
    val isChecking by WhiteListDetectorManager.isChecking.collectAsStateWithLifecycle()
    val tunnelRunning by TunnelManager.running.collectAsStateWithLifecycle()

    val status = when {
        isChecking -> "Проверяем доступность сайтов…"
        report?.state == WhiteListDetector.NetworkState.FULL_INTERNET -> "Сайты доступны"
        report?.state == WhiteListDetector.NetworkState.WHITELIST_ONLY -> "Доступны только российские сервисы"
        report?.state == WhiteListDetector.NetworkState.NO_INTERNET -> "Нет ответа от сайтов"
        else -> "Проверить доступ к сайтам"
    }
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClick = onOpenDetails).padding(vertical = 8.dp, horizontal = 4.dp)) {
            Text("Проверка сети", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!isChecking && report?.state == WhiteListDetector.NetworkState.WHITELIST_ONLY &&
            !tunnelRunning && onSwitchToBypassMode != null) {
            TextButton(onClick = onSwitchToBypassMode) { Text("Обход") }
        }
        IconButton(onClick = { WhiteListDetectorManager.runCheck(viaVpn = tunnelRunning) }, enabled = !isChecking) {
            if (isChecking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(Icons.Filled.Refresh, "Повторить проверку", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhiteListDetailsSheet(
    onDismiss: () -> Unit
) {
    val report by WhiteListDetectorManager.report.collectAsStateWithLifecycle()
    val isChecking by WhiteListDetectorManager.isChecking.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Диагностика Белого Списка",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            if (report != null) {
                Text(
                    text = "Замер завершён за ${report!!.durationMs} мс",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Внешние зонды
                Text(
                    text = "Внешний интернет (Независимые хосты)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    report!!.externalProbes.forEach { probe ->
                        ProbeItemView(probe)
                    }
                }

                Spacer(Modifier.height(4.dp))

                // Реестр БС РФ
                Text(
                    text = "Белый Список РФ (Реестр)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    report!!.whitelistProbes.forEach { probe ->
                        ProbeItemView(probe)
                    }
                }

                Spacer(Modifier.height(8.dp))

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "💡 Как работает тест",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Во время ограничения связи («глушилок») операторы оставляют доступ только к социально значимым ресурсам РФ (VK, Yandex, Госуслуги), блокируя все внешние IP и протоколы VPN. Если внешние хосты не отвечают, а сервисы РФ доступны — это признак Белого Списка. Режим «Обход БС» использует звонки VK TURN для выхода в открытую сеть.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Text(
                    text = "Тест ещё не запускался. Нажмите «Запустить тест» для детальной проверки сети.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = { WhiteListDetectorManager.runCheck(viaVpn = TunnelManager.running.value) },
                enabled = !isChecking,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Идет проверка…")
                } else {
                    Text("Запустить повторный тест")
                }
            }
        }
    }
}

@Composable
private fun ProbeItemView(probe: ProbeResult) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${probe.title} (${probe.url.removePrefix("https://").removePrefix("http://").substringBefore("/")})",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (probe.isSuccess) "Ответ получен • ${probe.latencyMs} мс" else (probe.error ?: "Блокировка / таймаут"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (probe.isSuccess) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
            }

            Box(
                modifier = Modifier
                    .size(24.dp)
                    .background(
                        color = if (probe.isSuccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (probe.isSuccess) Icons.Default.Check else Icons.Default.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}
