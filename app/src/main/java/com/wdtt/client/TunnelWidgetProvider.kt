package com.wdtt.client

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.widget.RemoteViews
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TunnelWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        syncFromStoreAsync(context.applicationContext)
        updateAllWidgets(context, TunnelManager.running.value, TunnelManager.stats.value)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        when (intent.action) {
            ACTION_TOGGLE -> handleToggle(context)
            ACTION_MODE_BYPASS -> handleModeSelect(context, regular = false)
            ACTION_MODE_VPN -> handleModeSelect(context, regular = true)
        }
    }

    private fun handleToggle(context: Context) {
        if (TunnelManager.running.value || TunnelManager.isConnecting.value) {
            TunnelControl.stop(context)
        } else {
            startSavedTunnel(context.applicationContext)
        }
    }

    private fun handleModeSelect(context: Context, regular: Boolean) {
        val appCtx = context.applicationContext
        TunnelManager.scope.launch {
            val profilesStore = ProfilesStore(appCtx)
            val all = profilesStore.profiles.first()
            val candidates = if (regular) {
                all.filter { it.isWireGuard }.sortedBy { it.isPcDevice }
            } else {
                all.filter { !it.isWireGuard && !it.isYandexDocs }.sortedBy { it.isPcDevice }
            }
            val chosen = candidates.firstOrNull()
            if (chosen == null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        appCtx,
                        if (regular) "Нет профиля для Обычного VPN" else "Нет профиля для Обхода БС",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                return@launch
            }

            val wasRunning = TunnelManager.running.value || TunnelManager.isConnecting.value
            if (wasRunning) {
                TunnelControl.stop(appCtx)
                delay(450)
            }
            profilesStore.applyProfile(appCtx, chosen.id)

            if (wasRunning) {
                startSavedTunnel(appCtx)
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        appCtx,
                        if (regular) "Режим: Обычный VPN" else "Режим: Обход БС",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } else {
                updateAllWidgets(appCtx, false, null)
            }
        }
    }

    private fun startSavedTunnel(appCtx: Context) {
        TunnelManager.scope.launch {
            val gate = com.wdtt.client.detector.WhiteListDetectorManager.canStartSavedTunnel(appCtx)
            if (!gate.allowed) {
                val msg = gate.message ?: "Интернет свободен — Обход БС отключён."
                TunnelManager.lastFatalError.value = msg
                withContext(Dispatchers.Main) {
                    Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show()
                }
                return@launch
            }
            val needsVpnPermission = runCatching { VpnService.prepare(appCtx) != null }
                .getOrDefault(true)
            val mode = SettingsStore(appCtx).connectionMode.first()
            withContext(Dispatchers.Main) {
                if (needsVpnPermission && mode != SettingsStore.CONNECTION_MODE_SOCKS) {
                    Toast.makeText(
                        appCtx,
                        "Разрешите Moschata VPN создать VPN-подключение",
                        Toast.LENGTH_LONG,
                    ).show()
                    openVpnPermissionActivity(appCtx)
                } else {
                    TunnelControl.startFromSavedSettings(appCtx)
                }
            }
        }
    }

    companion object {
        const val ACTION_TOGGLE = "${BuildConfig.APPLICATION_ID}.ACTION_TOGGLE"
        const val ACTION_MODE_BYPASS = "${BuildConfig.APPLICATION_ID}.ACTION_MODE_BYPASS"
        const val ACTION_MODE_VPN = "${BuildConfig.APPLICATION_ID}.ACTION_MODE_VPN"

        private const val WIDGET_PREFS = "moschata_widget_state"
        private const val KEY_PROTOCOL = "active_protocol"
        private const val KEY_PROFILE_NAME = "profile_name"

        fun syncSelection(context: Context, protocolType: String, profileName: String) {
            context.applicationContext
                .getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PROTOCOL, protocolType)
                .putString(KEY_PROFILE_NAME, profileName)
                .apply()
            updateAllWidgets(context.applicationContext, TunnelManager.running.value, TunnelManager.stats.value)
        }

        private fun syncFromStoreAsync(appCtx: Context) {
            val prefs = appCtx.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            if (prefs.contains(KEY_PROTOCOL)) return
            TunnelManager.scope.launch {
                runCatching {
                    val settings = SettingsStore(appCtx)
                    val proto = settings.activeProtocolType.first()
                    val name = settings.currentProfileName.first()
                    syncSelection(appCtx, proto, name)
                }
            }
        }

        private fun currentSelection(context: Context): Pair<Boolean, String> {
            val prefs = context.applicationContext.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            val proto = prefs.getString(KEY_PROTOCOL, ConnectionProfile.PROTOCOL_QWDTT) ?: ConnectionProfile.PROTOCOL_QWDTT
            val name = prefs.getString(KEY_PROFILE_NAME, "") ?: ""
            return (proto == ConnectionProfile.PROTOCOL_WIREGUARD) to name
        }

        fun updateWidgetState(context: Context, running: Boolean, statsText: String?) {
            updateAllWidgets(context, running, statsText)
        }

        fun updateAllWidgets(context: Context, running: Boolean, statsText: String?) {
            val appCtx = context.applicationContext
            val appWidgetManager = AppWidgetManager.getInstance(appCtx)
            val (isRegular, profileName) = currentSelection(appCtx)
            val modeLabel = if (isRegular) "Обычный VPN" else "Обход БС"

            // Larger 4x1 / 2x1+ widgets with mode switcher
            val largeIds = appWidgetManager.getAppWidgetIds(ComponentName(appCtx, TunnelWidgetProvider::class.java))
            for (widgetId in largeIds) {
                val views = RemoteViews(appCtx.packageName, R.layout.tunnel_widget)
                if (running) {
                    views.setImageViewResource(R.id.widget_status_dot, R.drawable.widget_dot_green)
                    views.setTextViewText(R.id.widget_status_title, "Активен · $modeLabel")
                    views.setTextViewText(R.id.widget_stats_text, statsText ?: profileName.ifBlank { "Туннель запущен" })
                    views.setImageViewResource(R.id.widget_toggle_button, android.R.drawable.ic_media_pause)
                    views.setInt(R.id.widget_toggle_button, "setColorFilter", Color.parseColor("#FF5252"))
                } else {
                    views.setImageViewResource(R.id.widget_status_dot, R.drawable.widget_dot_gray)
                    views.setTextViewText(R.id.widget_status_title, "Отключен · $modeLabel")
                    views.setTextViewText(
                        R.id.widget_stats_text,
                        profileName.ifBlank { "Нажмите для подключения" },
                    )
                    views.setImageViewResource(R.id.widget_toggle_button, android.R.drawable.ic_media_play)
                    views.setInt(R.id.widget_toggle_button, "setColorFilter", Color.parseColor("#3DDC84"))
                }

                views.setInt(
                    R.id.widget_mode_bypass,
                    "setBackgroundResource",
                    if (!isRegular) R.drawable.widget_mode_pill_selected else R.drawable.widget_mode_pill_idle,
                )
                views.setTextColor(
                    R.id.widget_mode_bypass,
                    Color.parseColor(if (!isRegular) "#FFFFFF" else "#99FFFFFF"),
                )
                views.setInt(
                    R.id.widget_mode_vpn,
                    "setBackgroundResource",
                    if (isRegular) R.drawable.widget_mode_pill_selected else R.drawable.widget_mode_pill_idle,
                )
                views.setTextColor(
                    R.id.widget_mode_vpn,
                    Color.parseColor(if (isRegular) "#FFFFFF" else "#99FFFFFF"),
                )

                bindLargeWidgetClicks(appCtx, views)
                appWidgetManager.updateAppWidget(widgetId, views)
            }

            // Compact 1x1 widgets
            val compactIds = appWidgetManager.getAppWidgetIds(
                ComponentName(appCtx, TunnelCompactWidgetProvider::class.java)
            )
            for (widgetId in compactIds) {
                val views = RemoteViews(appCtx.packageName, R.layout.tunnel_widget_compact)
                views.setTextViewText(R.id.widget_compact_mode, if (isRegular) "VPN" else "БС")
                if (running) {
                    views.setImageViewResource(R.id.widget_compact_dot, R.drawable.widget_dot_green)
                    views.setImageViewResource(R.id.widget_compact_toggle, android.R.drawable.ic_media_pause)
                    views.setInt(R.id.widget_compact_toggle, "setColorFilter", Color.parseColor("#FF5252"))
                    views.setTextViewText(R.id.widget_compact_status, "Вкл")
                    views.setTextColor(R.id.widget_compact_status, Color.parseColor("#3DDC84"))
                } else {
                    views.setImageViewResource(R.id.widget_compact_dot, R.drawable.widget_dot_gray)
                    views.setImageViewResource(R.id.widget_compact_toggle, android.R.drawable.ic_media_play)
                    views.setInt(R.id.widget_compact_toggle, "setColorFilter", Color.parseColor("#3DDC84"))
                    views.setTextViewText(R.id.widget_compact_status, "Откл.")
                    views.setTextColor(R.id.widget_compact_status, Color.parseColor("#99FFFFFF"))
                }
                bindCompactWidgetClicks(appCtx, views)
                appWidgetManager.updateAppWidget(widgetId, views)
            }
        }

        private fun broadcastPendingIntent(context: Context, requestCode: Int, actionName: String): PendingIntent {
            val intent = Intent(context, TunnelWidgetProvider::class.java).apply {
                action = actionName
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun bindLargeWidgetClicks(context: Context, views: RemoteViews) {
            views.setOnClickPendingIntent(
                R.id.widget_toggle_button,
                broadcastPendingIntent(context, 0, ACTION_TOGGLE),
            )
            views.setOnClickPendingIntent(
                R.id.widget_mode_bypass,
                broadcastPendingIntent(context, 2, ACTION_MODE_BYPASS),
            )
            views.setOnClickPendingIntent(
                R.id.widget_mode_vpn,
                broadcastPendingIntent(context, 3, ACTION_MODE_VPN),
            )

            val openIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                1,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent)
        }

        private fun bindCompactWidgetClicks(context: Context, views: RemoteViews) {
            val pi = broadcastPendingIntent(context, 4, ACTION_TOGGLE)
            views.setOnClickPendingIntent(R.id.widget_compact_root, pi)
            views.setOnClickPendingIntent(R.id.widget_compact_toggle, pi)
        }

        private fun openVpnPermissionActivity(context: Context) {
            openActivity(
                context,
                Intent(context, VpnPermissionActivity::class.java),
                201,
            )
        }

        private fun openActivity(context: Context, intent: Intent, requestCode: Int) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching {
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    requestCode,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                pendingIntent.send()
            }
        }
    }
}
