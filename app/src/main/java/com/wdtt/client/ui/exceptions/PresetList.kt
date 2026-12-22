package com.wdtt.client.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wdtt.client.*
import kotlinx.coroutines.launch

@Composable
internal fun PresetList(rules: DirectRules, apps: List<AppItem>, store: SettingsStore, current: AppliedRules?) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val installed = remember(apps) { apps.associateBy { it.packageName } }
    val labels = remember(installed) { installed.mapValues { it.value.name } }
    var query by rememberSaveable { mutableStateOf("") }
    val sections = remember(query, labels) {
        russianServices.filter { it.matches(query, labels) }.groupBy { it.category }
    }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    fun update(action: suspend () -> Unit) {
        scope.launch {
            action()
            TunnelManager.reloadWireGuard()
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Российские сервисы", fontWeight = FontWeight.SemiBold)
                    Text(if (rules.onlySelected) "В режиме «Только VPN» пресеты отключены"
                        else "Выбрано · " + rules.groups.size + " из " + russianServices.size,
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Switch(rules.usePresets, enabled = rules.enabled && !rules.onlySelected,
                    onCheckedChange = { update { store.enablePresets(it) } })
            }
            Text("У выбранных приложений весь трафик идёт напрямую. Для сайтов исключаются IPv4-адреса. Они могут меняться и совпадать у разных сайтов.",
                Modifier.padding(vertical = 8.dp), color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
            val snapshot = current?.rules ?: rules
            val packages = current?.packages ?: snapshot.apps.intersect(installed.keys)
            val routes = current?.routes
            val unresolved = routes?.unresolved.orEmpty()
            val incomplete = routes?.incomplete.orEmpty()
            if (incomplete.isNotEmpty() || unresolved.isNotEmpty()) {
                Text("Не все правила применены · " + (incomplete.size + unresolved.size),
                    color = colors.error, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { details = !details }) {
                Text(if (details) "Свернуть список" else if (current == null) "Все выбранные правила" else "Правила этого подключения")
                Icon(if (details) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
            }
            if (details) {
                if (incomplete.isNotEmpty()) {
                    Text("Исключены не полностью · " + incomplete.joinToString(),
                        color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
                if (unresolved.isNotEmpty()) {
                    Text("Без подходящего IPv4 · " + unresolved.joinToString(),
                        color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
                val sites = snapshot.sites - unresolved.toSet() - incomplete.toSet()
                Text(if (snapshot.whitelist) "Через VPN идут только эти приложения" else "Приложения без VPN",
                    fontWeight = FontWeight.Medium)
                Text(packages.sorted().joinToString("\n") { installed[it]?.name ?: it }.ifBlank { "Нет" },
                    style = MaterialTheme.typography.bodySmall)
                Text("Сайты и сети", Modifier.padding(top = 8.dp), fontWeight = FontWeight.Medium)
                Text(sites.joinToString(" · ").ifBlank { "Нет" }, style = MaterialTheme.typography.bodySmall)
                Text("Для работы туннеля сама Moschata всегда подключается напрямую.",
                    Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        item {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp),
                placeholder = { Text("Сервис, сайт или приложение", fontSize = 13.sp) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = if (query.isEmpty()) null else {
                    { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Очистить поиск") } }
                },
                shape = MaterialTheme.shapes.large
            )
            if (sections.isEmpty()) Text("Ничего не найдено. Свои правила можно добавить во вкладках «Сайты» и «Приложения».",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        sections.forEach { (category, services) ->
            item(key = category) {
                Text(category, Modifier.padding(top = 12.dp, bottom = 8.dp), color = colors.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
            items(services, key = { it.key }) { group ->
                val selected = group.key !in rules.disabled
                val open = expanded == group.key
                HorizontalDivider(color = colors.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable { expanded = if (open) null else group.key }
                        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            if (open) "Свернуть" else "Изменить", tint = colors.onSurfaceVariant)
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(group.name, fontWeight = FontWeight.Medium)
                            val sites = group.sites.count { "site/$it" !in rules.disabled }
                            val count = group.apps.count { "app/$it" !in rules.disabled && it in installed }
                            Text("Сайты · $sites   Приложения · $count", color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Switch(selected && rules.usePresets, enabled = rules.usePresets, onCheckedChange = { value ->
                        update { store.enablePresetEntry(group.key, value) }
                    })
                }
                if (open) {
                    group.sites.forEach { host ->
                        PresetEntry(host, "site/$host", rules, selected, host in rules.manualSites) { key, on ->
                            update { store.enablePresetEntry(key, on) }
                        }
                    }
                    group.apps.forEach { pkg ->
                        val label = installed[pkg]?.name ?: "Не установлено"
                        PresetEntry("$label\n$pkg", "app/$pkg", rules, selected, pkg in rules.manualApps && !rules.onlySelected) { key, on ->
                            update { store.enablePresetEntry(key, on) }
                        }
                    }
                }
            }
        }
        if (query.isBlank() && rules.disabled.isNotEmpty() && rules.usePresets) item {
            TextButton(onClick = { update { store.resetPresets() } }) { Text("Восстановить пресеты") }
        }
    }
}

@Composable
private fun PresetEntry(label: String, key: String, rules: DirectRules, selected: Boolean, manual: Boolean,
                        change: (String, Boolean) -> Unit) {
    val active = rules.usePresets && selected
    val checked = (active && key !in rules.disabled) || (rules.enabled && manual)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, enabled = active && !manual, role = Role.Checkbox, onValueChange = { change(key, it) })
        .padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (manual) "$label\nДобавлено вручную" else label, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 18.sp)
        Checkbox(checked, onCheckedChange = null, enabled = active && !manual)
    }
}
