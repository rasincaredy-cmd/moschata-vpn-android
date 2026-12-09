package com.wdtt.client.ui.dashboard

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wdtt.client.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun AutoTuneScreen(
    settingsStore: SettingsStore,
    profilesStore: ProfilesStore,
    bypassProfile: ConnectionProfile?,
    currentHashes: String,
    tunnelActive: Boolean,
    onApplyAndConnect: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by BypassAutoTuner.state.collectAsStateWithLifecycle()

    val steps = if (state.steps.isNotEmpty()) {
        state.steps
    } else {
        remember { BypassAutoTuner.defaultCandidates().map { AutoTuneStepResult(it) } }
    }

    val doneCount = steps.count { it.status == AutoTuneStepStatus.SUCCESS || it.status == AutoTuneStepStatus.FAILED }

    fun applyAndConnect(candidate: AutoTuneCandidate) {
        val target = bypassProfile ?: return
        BypassAutoTuner.stop()
        scope.launch {
            BypassAutoTuner.applyCandidate(
                context,
                settingsStore,
                profilesStore,
                target,
                candidate
            )
            Toast.makeText(
                context,
                "Применено: ${candidate.title}",
                Toast.LENGTH_SHORT
            ).show()
            onApplyAndConnect()
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Автоподбор под оператора",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Проверит режимы (Raw IP / WireGuard / без DTLS), транспорт (UDP / TCP 443), маскировку и DNS через реальное подключение.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (bypassProfile == null) {
                        Text(
                            text = "В подписке не найден профиль Обхода БС.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        Text(
                            text = "Профиль: ${cleanProfileDisplayName(bypassProfile.name, "Обход БС")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (state.running) {
                        LinearProgressIndicator(
                            progress = { (doneCount.toFloat() / steps.size.coerceAtLeast(1)).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.running) {
                            OutlinedButton(
                                onClick = { BypassAutoTuner.stop() },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Filled.Stop, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Остановить ($doneCount/${steps.size})")
                            }
                        } else {
                            Button(
                                onClick = {
                                    val target = bypassProfile ?: return@Button
                                    scope.launch {
                                        if (tunnelActive) {
                                            TunnelControl.stop(context.applicationContext)
                                            delay(450)
                                        }
                                        BypassAutoTuner.run(context, target, currentHashes)
                                    }
                                },
                                enabled = bypassProfile != null,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (tunnelActive) "Отключить и запустить автоподбор"
                                    else "Запустить автоподбор"
                                )
                            }
                        }
                    }

                    state.error?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        state.best?.let { winner ->
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFF1B5E20).copy(alpha = 0.22f),
                    border = BorderStroke(1.dp, Color(0xFF4CAF50).copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Лучшая рабочая связка",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF81C784),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${winner.candidate.title} · ${winner.rttMs ?: "?"} мс",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = winner.candidate.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { applyAndConnect(winner.candidate) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Применить и подключиться")
                        }
                    }
                }
            }
        }

        items(steps, key = { it.candidate.id }) { step ->
            val canApply = step.status == AutoTuneStepStatus.SUCCESS && bypassProfile != null
            val isBest = state.best?.candidate?.id == step.candidate.id
            val borderColor = when {
                isBest && canApply -> Color(0xFF4CAF50).copy(alpha = 0.8f)
                step.status == AutoTuneStepStatus.SUCCESS -> Color(0xFF4CAF50).copy(alpha = 0.5f)
                step.status == AutoTuneStepStatus.CHECKING -> MaterialTheme.colorScheme.primary
                step.status == AutoTuneStepStatus.FAILED -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (canApply) {
                            Modifier.clickable { applyAndConnect(step.candidate) }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (step.status) {
                        AutoTuneStepStatus.PENDING -> {
                            Box(modifier = Modifier.size(20.dp))
                        }
                        AutoTuneStepStatus.CHECKING -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        }
                        AutoTuneStepStatus.SUCCESS -> {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF4CAF50),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        AutoTuneStepStatus.FAILED -> {
                            Icon(
                                Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = step.candidate.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = step.candidate.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (step.message.isNotBlank()) {
                            Text(
                                text = step.message,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 11.sp,
                                color = when (step.status) {
                                    AutoTuneStepStatus.SUCCESS -> Color(0xFF81C784)
                                    AutoTuneStepStatus.CHECKING -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    if (canApply) {
                        OutlinedButton(
                            onClick = { applyAndConnect(step.candidate) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Выбрать", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
