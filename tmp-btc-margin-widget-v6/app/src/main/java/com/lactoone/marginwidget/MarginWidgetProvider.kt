package com.lactoone.marginwidget

import android.app.PendingIntent
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.math.RoundingMode

class MarginWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
        RealtimeUpdateService.start(context)
    }

    override fun onDisabled(context: Context) {
        RealtimeUpdateService.stop(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> RealtimeUpdateService.start(context, RealtimeUpdateService.ACTION_REFRESH_NOW)
            Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_BOOT_COMPLETED -> {
                if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) cancelLegacyJobs(context)
                if (hasWidgets(context)) RealtimeUpdateService.start(context)
            }
        }
    }

    private fun cancelLegacyJobs(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        jobs.allPendingJobs.filter {
            it.service.className == "androidx.work.impl.background.systemjob.SystemJobService"
        }.forEach { jobs.cancel(it.id) }
    }

    companion object {
        const val ACTION_REFRESH = "com.lactoone.marginwidget.REFRESH"
        private var lastPriceText = "—"
        private var lastBalanceText = "—"

        fun hasWidgets(context: Context): Boolean = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, MarginWidgetProvider::class.java)).isNotEmpty()

        fun render(context: Context, price: String?, balance: String?) {
            if (price != null) lastPriceText = price
            if (balance != null) lastBalanceText = balance
            val component = ComponentName(context, MarginWidgetProvider::class.java)
            AppWidgetManager.getInstance(context).updateAppWidget(component, views(context))
        }

        private fun views(context: Context): RemoteViews {
            val intent = Intent(context, MarginWidgetProvider::class.java).setAction(ACTION_REFRESH)
            val pending = PendingIntent.getBroadcast(context, 1, intent, PendingIntent.FLAG_IMMUTABLE)
            return RemoteViews(context.packageName, R.layout.widget_margin).apply {
                setTextViewText(R.id.price_text, lastPriceText)
                setTextViewText(R.id.balance_text, lastBalanceText)
                setOnClickPendingIntent(R.id.widget_root, pending)
            }
        }

        fun formatWhole(value: Double): String {
            val rounded = value.toBigDecimal().setScale(0, RoundingMode.HALF_UP).toLong()
            return String.format("%,d", rounded)
        }
    }
}
