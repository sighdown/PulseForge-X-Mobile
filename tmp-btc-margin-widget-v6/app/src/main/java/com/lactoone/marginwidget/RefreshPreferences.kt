package com.lactoone.marginwidget

import android.content.Context

internal object RefreshPreferences {
    private const val FILE = "widget_settings"
    const val INTERVAL_KEY = "refresh_interval_seconds"
    const val DEFAULT_SECONDS = 30
    val intervals = listOf(5, 10, DEFAULT_SECONDS, 60, 300)

    fun preferences(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun seconds(context: Context): Int =
        preferences(context).getInt(INTERVAL_KEY, DEFAULT_SECONDS)
            .takeIf { it in intervals } ?: DEFAULT_SECONDS

    fun label(seconds: Int): String = if (seconds < 60) "${seconds}초" else "${seconds / 60}분"
}
