package com.lactoone.marginwidget

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class RealtimeUpdateService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val client = BinanceClient { power.isInteractive }
    private val tick = Runnable { refresh() }
    private val preferences by lazy { RefreshPreferences.preferences(this) }
    private val intervalListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == RefreshPreferences.INTERVAL_KEY) {
            notifications.notify(NOTIFICATION_ID, buildNotification())
            schedule()
        }
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> pause()
                Intent.ACTION_SCREEN_ON -> resume()
            }
        }
    }
    private var screenActive = false
    private var stopped = false
    private var inFlight = false
    private var refreshPending = false
    private var screenSession = 0L
    private var lastStartedAt = 0L
    private var rateLimitedUntil = 0L
    private val priceRetry = RetryDelay()
    private val balanceRetry = RetryDelay()

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "BTC / Margin 실시간 위젯", NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        startForeground(NOTIFICATION_ID, buildNotification())
        preferences.registerOnSharedPreferenceChangeListener(intervalListener)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION") registerReceiver(screenReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CREDENTIALS_CHANGED) {
            balanceRetry.reset()
            // Cancel an old credentials request before reading the new settings.
            pause()
        }
        if (!power.isInteractive) {
            pause()
        } else if (!screenActive) {
            resume()
        } else if (intent?.action == ACTION_REFRESH_NOW) {
            refresh(manual = true)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        pause()
        unregisterReceiver(screenReceiver)
        preferences.unregisterOnSharedPreferenceChangeListener(intervalListener)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun pause() {
        screenActive = false
        refreshPending = false
        handler.removeCallbacks(tick)
        client.pause()
    }

    private fun resume() {
        if (screenActive || !power.isInteractive) return
        screenActive = true
        screenSession = client.newSession()
        if (inFlight) {
            refreshPending = true
        } else {
            refresh(manual = true)
        }
    }

    private fun refresh(manual: Boolean = false) {
        if (!screenActive || stopped || !power.isInteractive || inFlight) return
        handler.removeCallbacks(tick)
        val now = SystemClock.elapsedRealtime()
        if (now < rateLimitedUntil) {
            schedule()
            return
        }
        val updatePrice = manual || priceRetry.ready(now)
        val updateBalance = manual || balanceRetry.ready(now)
        if (!updatePrice && !updateBalance) {
            schedule()
            return
        }
        lastStartedAt = now
        val session = screenSession
        inFlight = true
        executor.execute {
            val price = if (updatePrice) runCatching {
                MarginWidgetProvider.formatWhole(client.fetchBtcPrice(session))
            } else null
            val balance = if (updateBalance && price?.exceptionOrNull() !is BinanceClient.RateLimitedException) {
                runCatching {
                    val credentials = SecureStore.load(this)
                    if (credentials == null) "—" else {
                        MarginWidgetProvider.formatWhole(
                            client.fetchMarginBalance(session, credentials.first, credentials.second)
                        )
                    }
                }
            } else null
            handler.post { finishRefresh(session, price, balance) }
        }
    }

    private fun finishRefresh(session: Long, price: Result<String>?, balance: Result<String>?) {
        inFlight = false
        if (stopped) return
        val now = SystemClock.elapsedRealtime()
        val limit = (price?.exceptionOrNull() as? BinanceClient.RateLimitedException)
            ?: (balance?.exceptionOrNull() as? BinanceClient.RateLimitedException)
        if (limit != null) {
            rateLimitedUntil = maxOf(rateLimitedUntil, now + limit.delayMs.coerceAtMost(Long.MAX_VALUE - now))
        }
        if (!screenActive || !power.isInteractive) return
        if (session == screenSession) {
            priceRetry.record(price, now)
            balanceRetry.record(balance, now)
            val priceText = price?.getOrNull()
            val balanceText = balance?.getOrNull()
            if (priceText != null || balanceText != null) {
                MarginWidgetProvider.render(this, priceText, balanceText)
            }
        }
        if (refreshPending) {
            refreshPending = false
            refresh(manual = true)
        } else {
            schedule()
        }
    }

    private fun schedule() {
        handler.removeCallbacks(tick)
        if (!screenActive || stopped || !power.isInteractive || inFlight) return
        val now = SystemClock.elapsedRealtime()
        val interval = RefreshPreferences.seconds(this) * 1000L
        val next = maxOf(lastStartedAt + interval, rateLimitedUntil, minOf(priceRetry.until, balanceRetry.until))
        handler.postDelayed(tick, (next - now).coerceIn(0L, MAX_TIMER_MS))
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
        .setContentTitle("BTC / Margin 위젯")
        .setContentText("화면 켜짐: ${RefreshPreferences.label(RefreshPreferences.seconds(this))}마다 · 화면 꺼짐: 중지")
        .setContentIntent(PendingIntent.getActivity(
            this, 0, Intent(this, SettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        ))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    private class RetryDelay {
        var until = 0L
            private set
        private var failures = 0

        fun ready(now: Long): Boolean = now >= until

        fun record(result: Result<String>?, now: Long) {
            if (result == null) return
            if (result.isSuccess) {
                reset()
            } else if (result.exceptionOrNull() !is BinanceClient.RateLimitedException) {
                until = now + (5_000L shl failures).coerceAtMost(120_000L)
                failures = (failures + 1).coerceAtMost(5)
            }
        }

        fun reset() {
            until = 0L
            failures = 0
        }
    }

    companion object {
        const val ACTION_REFRESH_NOW = "com.lactoone.marginwidget.SERVICE_REFRESH_NOW"
        const val ACTION_CREDENTIALS_CHANGED = "com.lactoone.marginwidget.CREDENTIALS_CHANGED"
        private const val CHANNEL_ID = "btc_margin_realtime"
        private const val NOTIFICATION_ID = 1059
        private const val MAX_TIMER_MS = 24 * 60 * 60 * 1000L

        fun start(context: Context, action: String? = null): Boolean = runCatching {
            val intent = Intent(context, RealtimeUpdateService::class.java).setAction(action)
            ContextCompat.startForegroundService(context, intent)
        }.getOrNull() != null

        fun stop(context: Context) {
            context.stopService(Intent(context, RealtimeUpdateService::class.java))
        }
    }
}
