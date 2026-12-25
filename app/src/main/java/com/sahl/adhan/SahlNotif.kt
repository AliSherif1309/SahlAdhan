package com.sahl.adhan

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.view.View
import android.widget.RemoteViews

internal object SahlNotif {
    const val EMERALD = 0xFF0B5D4B.toInt()
    const val AMBER = 0xFFF5C84C.toInt()

    data class AlertPresentation(
        val label: String,
        val countdown: String?,
        val prayerName: String,
        val subtitle: String,
        val fallbackTitle: String,
    )

    fun apply(@Suppress("UNUSED_PARAMETER") ctx: Context, b: Notification.Builder): Notification.Builder =
        b.setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(EMERALD)

    fun formatArabicMinutes(minutes: Int): String = when {
        minutes == 1 -> "1 دقيقة"
        minutes == 2 -> "دقيقتان"
        minutes in 3..10 -> "$minutes دقائق"
        else -> "$minutes دقيقة"
    }

    fun formatMinutes(c: Context, minutes: Int): String {
        val raw = if (Names.isArabic(c)) formatArabicMinutes(minutes) else "$minutes min"
        return NumeralFormatter.formatDigits(raw, Prefs(c).useArabicNumerals)
    }

    fun applyAmberCard(
        ctx: Context,
        b: Notification.Builder,
        p: AlertPresentation,
    ): Notification.Builder {
        b.setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(AMBER)
            .setContentTitle(p.fallbackTitle)
            .setContentText(p.subtitle)
        runCatching {
            val compact = buildAmberViews(ctx, R.layout.notif_alert_amber_compact, p)
            val expanded = buildAmberViews(ctx, R.layout.notif_alert_amber_expanded, p)
            b.setStyle(Notification.DecoratedCustomViewStyle())
                .setCustomContentView(compact)
                .setCustomBigContentView(expanded)
        }
        return b
    }

    private fun buildAmberViews(
        ctx: Context,
        layoutRes: Int,
        p: AlertPresentation,
    ): RemoteViews {
        val rv = RemoteViews(ctx.packageName, layoutRes)
        rv.setTextViewText(R.id.alert_label, p.label)
        if (!p.countdown.isNullOrBlank()) {
            rv.setViewVisibility(R.id.alert_countdown, View.VISIBLE)
            rv.setTextViewText(R.id.alert_countdown, p.countdown)
        } else {
            rv.setViewVisibility(R.id.alert_countdown, View.GONE)
        }
        rv.setTextViewText(R.id.alert_prayer, p.prayerName)
        rv.setTextViewText(R.id.alert_subtitle, p.subtitle)
        return rv
    }

    fun notifySafe(
        nm: NotificationManager,
        id: Int,
        decorated: () -> Notification,
        fallback: () -> Notification,
    ) {
        val posted = runCatching {
            nm.notify(id, decorated())
        }
        if (posted.isFailure) {
            runCatching { nm.notify(id, fallback()) }
        }
    }
}
