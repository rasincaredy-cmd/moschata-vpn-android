package com.wdtt.client

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

class TunnelCompactWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        TunnelWidgetProvider.updateAllWidgets(context, TunnelManager.running.value, TunnelManager.stats.value)
    }
}
