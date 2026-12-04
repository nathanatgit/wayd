package com.nathanhanapps.wayd.feature.settings

import android.app.ActivityManager
import android.content.Context

/** Hides WAYD's task from Android's recent-apps list. The VPN and the Quick Settings tile keep running. */
object RecentTasks {
    private const val PREFS = "wayd_ui"
    private const val KEY = "hide_from_recents"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun set(context: Context, hide: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, hide).apply()
        apply(context, hide)
    }

    /** Call from each activity start so a newly created task picks up the saved choice. */
    fun apply(context: Context) = apply(context, enabled(context))

    private fun apply(context: Context, hide: Boolean) {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        manager.appTasks.forEach { it.setExcludeFromRecents(hide) }
    }
}
