package com.sahl.adhan

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Automatic Mosque / Prayer Quiet Mode using Android's standard Do Not Disturb API.
 * Saves the user's previous interruption filter and restores it when the prayer window ends.
 */
object PrayerQuietMode {
    private const val PREF_ACTIVE = "dnd_active"
    private const val PREF_PREV = "dnd_prev_filter"
    private const val PREF_END_MS = "dnd_end_ms"

    fun hasAccess(ctx: Context): Boolean =
        ctx.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

    fun openSettings(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {}
    }

    fun enterQuiet(ctx: Context, durationMin: Int) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.isNotificationPolicyAccessGranted) return
        val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        val endMs = System.currentTimeMillis() + durationMin.coerceAtLeast(1) * 60_000L
        val ed = p.edit().putLong(PREF_END_MS, endMs)
        if (!p.getBoolean(PREF_ACTIVE, false)) {
            ed.putInt(PREF_PREV, nm.currentInterruptionFilter)
                .putBoolean(PREF_ACTIVE, true)
        }
        ed.apply()
        try {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
        } catch (_: Exception) {}
        Scheduler.scheduleDndEnd(ctx, endMs)
    }

    fun exitQuiet(ctx: Context) {
        val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        if (!p.getBoolean(PREF_ACTIVE, false)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val prev = p.getInt(PREF_PREV, NotificationManager.INTERRUPTION_FILTER_ALL)
        p.edit().putBoolean(PREF_ACTIVE, false).remove(PREF_END_MS).apply()
        if (nm != null && nm.isNotificationPolicyAccessGranted) {
            try {
                nm.setInterruptionFilter(prev)
            } catch (_: Exception) {}
        }
    }

    /** Reconciles an active quiet window after reboot, clock shift, or timezone change. */
    fun reconcile(ctx: Context, nowMs: Long = System.currentTimeMillis()) {
        val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        if (!p.getBoolean(PREF_ACTIVE, false)) return
        val endMs = p.getLong(PREF_END_MS, 0L)
        if (endMs <= nowMs) {
            exitQuiet(ctx)
        } else {
            Scheduler.scheduleDndEnd(ctx, endMs)
        }
    }
}
