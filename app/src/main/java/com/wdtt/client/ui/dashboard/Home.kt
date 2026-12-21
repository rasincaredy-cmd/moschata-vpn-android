package com.wdtt.client.ui.dashboard

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.wdtt.client.ProfilesStore
import kotlinx.coroutines.launch

@Composable
internal fun HomeNavigation(
    current: Int,
    home: () -> Unit,
    rules: () -> Unit,
    subscription: () -> Unit,
    settings: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val entries = listOf(
        Triple("Главная", Icons.Outlined.Language, home),
        Triple("Без VPN", Icons.Outlined.Widgets, rules),
        Triple("Подписка", Icons.Outlined.Description, subscription),
        Triple("Настройки", Icons.Outlined.Settings, settings)
    )
    Surface(color = colors.surface) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 6.dp)) {
            entries.forEachIndexed { index, (title, icon, action) ->
                val selected = index == current
                val ink = if (selected) colors.primary else colors.onSurfaceVariant
                Column(
                    Modifier.weight(1f).selectable(selected, role = Role.Tab, onClick = action).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(shape = RoundedCornerShape(12.dp),
                        color = if (selected) colors.primary.copy(.09f) else Color.Transparent) {
                        Icon(icon, null, Modifier.padding(horizontal = 16.dp, vertical = 5.dp).size(22.dp), tint = ink)
                    }
                    Text(title, color = ink, fontSize = 11.sp, lineHeight = 18.sp)
                }
            }
        }
    }
}

@Composable
internal fun Brand() {
    val context = LocalContext.current
    val logo = remember(context) { context.applicationInfo.loadIcon(context.packageManager).toBitmap(128,128).asImageBitmap() }
    Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(logo, null, Modifier.size(36.dp).clip(CircleShape))
        Spacer(Modifier.width(10.dp))
        Text("Moschata", fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = (-.6).sp)
    }
}

@Composable
internal fun ConnectionHeader(
    online: Boolean,
    title: String,
    detail: String,
    duration: String?,
    action: String?,
    onAction: () -> Unit
) {
    Box(Modifier.fillMaxWidth().heightIn(min = 192.dp)) {
        Landscape(online, Modifier.matchParentSize())
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.61f).padding(start = 20.dp, top = 20.dp, bottom = 22.dp)) {
            Text(title, fontSize = 26.sp, lineHeight = 31.sp, letterSpacing = (-.9).sp,
                fontWeight = FontWeight.SemiBold, color = Color.White)
            Spacer(Modifier.height(6.dp))
            Text(detail, fontSize = 14.sp, lineHeight = 20.sp, color = Color(0xffe6e5ec))
            if (duration != null) {
                Text(duration, Modifier.padding(top = 6.dp), color = Color.White, fontWeight = FontWeight.Medium,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
            }
        }
    }
    if (action != null) {
        val button = Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 52.dp)
        val shape = RoundedCornerShape(15.dp)
        if (online) {
            OutlinedButton(onClick = onAction, modifier = button, shape = shape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground)) {
                Text(action, fontSize = 16.sp)
            }
        } else {
            Button(onClick = onAction, modifier = button, shape = shape) { Text(action, fontSize = 16.sp) }
        }
    }
}

@Composable
internal fun ModeRow(title: String, description: String, icon: ImageVector, selected: Boolean, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = click)
        .padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (selected) colors.primary else colors.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(description, color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
        }
        RadioButton(selected, onClick = null)
    }
}

@Composable
internal fun SummaryRow(title: String, description: String, icon: ImageVector, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = click)
        .padding(vertical = 12.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = colors.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(description, color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = colors.onSurfaceVariant)
    }
}

@Composable
internal fun SessionStats(stats: String, duration: String) {
    val speeds = remember(stats) { Regex("""[↓↑]\s*([\d.,]+)""").findAll(stats).map { it.groupValues[1] }.toList() }
    Row(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        listOf("Загрузка", "Отдача", "В сети").forEachIndexed { index, title ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                Text(if (index == 2) duration else speeds.getOrNull(index)?.let { "$it МБ/с" } ?: "—",
                    fontSize = 14.sp, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
            }
        }
    }
}

@Composable
internal fun Welcome(store: ProfilesStore, scan: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    OutlinedTextField(link, { link = it; failed = false }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("Ссылка на подписку") }, shape = RoundedCornerShape(14.dp),
        trailingIcon = { IconButton(onClick = scan) { Icon(Icons.Outlined.QrCodeScanner, "Сканировать QR-код") } })
    if (failed) Text("Не удалось добавить подписку. Проверьте ссылку и сеть.", color = MaterialTheme.colorScheme.error)
    Spacer(Modifier.height(12.dp))
    Button(onClick = {
        busy = true
        scope.launch {
            failed = store.addSubscription(link.trim()).isFailure
            busy = false
        }
    }, enabled = !busy && link.isNotBlank(), shape = RoundedCornerShape(14.dp),
       modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(if (busy) "Проверяем ссылку…" else "Добавить подписку")
    }
    TextButton(onClick = {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/MoschataVPN_bot"))) }
            .onFailure { Toast.makeText(context, "Откройте @MoschataVPN_bot в Telegram", Toast.LENGTH_LONG).show() }
    }, modifier = Modifier.fillMaxWidth()) { Text("Получить ссылку в Telegram") }
}
