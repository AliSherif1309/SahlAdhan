package com.sahl.adhan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.Duration
import java.time.ZonedDateTime
import java.util.Locale

/**
 * Persistent "next prayer" banner: an emerald-and-gold card.
 * Battery: no service, no timers. Android draws the live timer; the app redraws the card
 * only at prayer times, 30 min after a prayer, and at midnight (the existing refresh alarm).
 */
object Banner {
    private const val ID = 600
    private const val CHANNEL = "banner_v2"
    private const val OLD_CHANNEL = "banner"
    private const val GOLD = 0xFFF5C84C.toInt()
    private const val DARK = 0xFF0A231D.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    private fun ensureChannel(nm: NotificationManager, c: Context) {
        try { nm.deleteNotificationChannel(OLD_CHANNEL) } catch (_: Exception) {}
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, c.getString(R.string.banner), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    fun update(ctx: Context) {
        try { updateFancy(ctx) } catch (e: Exception) { updatePlain(ctx) }
    }

    /** Fallback: simple banner (used if the custom card ever fails) */
    private fun updatePlain(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val prefs = Prefs(ctx)
        Widgets.arabicNumerals = prefs.useArabicNumerals
        if (!prefs.showBanner || !nm.areNotificationsEnabled()) { nm.cancel(ID); return }
        val c = ctx.localized()
        ensureChannel(nm, c)
        val s = prefs.show()
        val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(ID, SahlNotif.apply(ctx, Notification.Builder(ctx, CHANNEL))
            .setContentTitle(Names.row(c, s.row, s.time.toLocalDate()) + "  " + Widgets.fmt(s.time))
            .setWhen(s.time.toInstant().toEpochMilli()).setShowWhen(true).setUsesChronometer(true)
            .setChronometerCountDown(!s.since).setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open).build())
    }

    private const val DIM_NAME = 0x73FFFFFF.toInt()
    private const val DIM_TIME = 0x80FFFFFF.toInt()
    private const val SOFT_WHITE = 0xF2FFFFFF.toInt()
    private const val MUTED_EDGE = 0xB3FFFFFF.toInt()

    internal fun prayerProgressPercent(nowMs: Long, startMs: Long, endMs: Long): Int {
        if (endMs <= startMs) return 0
        if (nowMs >= endMs) return 100
        if (nowMs <= startMs) return 2
        return (((nowMs - startMs) * 100L) / (endMs - startMs)).toInt().coerceIn(2, 98)
    }

    internal fun formatCountdown(
        target: ZonedDateTime,
        now: ZonedDateTime,
        since: Boolean,
        useArabicIndic: Boolean,
        isArabicLocale: Boolean = useArabicIndic,
    ): String {
        val totalSec = if (since) {
            Duration.between(target, now).seconds.coerceAtLeast(0L)
        } else {
            Duration.between(now, target).seconds.coerceAtLeast(0L)
        }
        val totalMin = (totalSec + 30L) / 60L
        val h = totalMin / 60L
        val m = totalMin % 60L
        val raw = when {
            totalMin <= 0L -> if (isArabicLocale) "< 1 د" else "< 1m"
            h > 0L && m > 0L -> if (isArabicLocale) "$h س $m د" else "${h}h ${m}m"
            h > 0L -> if (isArabicLocale) "$h س" else "${h}h"
            else -> if (isArabicLocale) "$m د" else "${m}m"
        }
        return NumeralFormatter.formatDigits(raw, useArabicIndic)
    }

    private fun updateFancy(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val prefs = Prefs(ctx)
        val useArabic = prefs.useArabicNumerals
        Widgets.arabicNumerals = useArabic
        if (!prefs.showBanner || !nm.areNotificationsEnabled()) { nm.cancel(ID); return }
        val c = ctx.localized()
        ensureChannel(nm, c)
        val now = ZonedDateTime.now(prefs.zone)
        val today = now.toLocalDate()
        val s = prefs.show(now)
        val shownDate = s.time.toLocalDate()
        val ar = Names.isArabic(c)
        val baseName = Names.row(c, s.row, shownDate)
        val name = if (!s.since && shownDate.isAfter(today)) "$baseName (${c.getString(R.string.tomorrow)})" else baseName

        // Expanded strip always shows today's times, matching inside the app
        val todayTimes = prefs.times(today)
        val shownTimes = if (shownDate == today) todayTimes else prefs.times(shownDate)
        val includeSunrise = prefs.opt("sunrise")

        // Compute previous -> next prayer window for the timeline progress bar
        val (prevRow, prevTime, nextRow, nextTime) = if (s.since) {
            val (nr, nt) = prefs.nextRow(now)
            arrayOf(s.row, s.time, nr, nt)
        } else {
            val (pr, pt) = if (s.row == 0) {
                5 to prefs.times(shownDate.minusDays(1))[5]
            } else {
                val p = if (s.row == 2 && !includeSunrise) 0 else s.row - 1
                p to shownTimes[p]
            }
            arrayOf(pr, pt, s.row, s.time)
        }
        val prevRowIdx = prevRow as Int
        val prevZdt = prevTime as ZonedDateTime
        val nextRowIdx = nextRow as Int
        val nextZdt = nextTime as ZonedDateTime
        val progressPct = prayerProgressPercent(
            now.toInstant().toEpochMilli(),
            prevZdt.toInstant().toEpochMilli(),
            nextZdt.toInstant().toEpochMilli(),
        )
        val prevEdge = "${Names.row(c, prevRowIdx, prevZdt.toLocalDate())} ${Widgets.fmt(prevZdt)}"
        val nextEdge = "${Names.row(c, nextRowIdx, nextZdt.toLocalDate())} ${Widgets.fmt(nextZdt)}"

        val subShort = buildList {
            add(prefs.city.let { if (ar) it.ar else it.en })
            if (prefs.opt("b_hijri")) add(Widgets.hijri(c, today))
        }.joinToString("  ·  ")
        val sub = buildList {
            add(prefs.city.let { if (ar) it.ar else it.en })
            if (prefs.opt("b_hijri")) add(Widgets.hijri(c, today))
            if (prefs.opt("b_after")) {
                val nr = if (s.since) {
                    prefs.nextRow(now)
                } else {
                    var nextR = s.row + 1
                    if (nextR == 1 && !includeSunrise) nextR = 2
                    if (nextR <= 5) nextR to shownTimes[nextR] else 0 to prefs.times(shownDate.plusDays(1))[0]
                }
                add(c.getString(R.string.then) + " " + Names.row(c, nr.first, nr.second.toLocalDate()) + " " + Widgets.fmt(nr.second))
            }
        }.joinToString("  ·  ")

        val density = ctx.resources.displayMetrics.density
        val pillPadH = (10 * density).toInt()
        val pillPadV = (3 * density).toInt()
        val pillMinW = (56 * density).toInt()
        val countdownStr = formatCountdown(s.time, now, s.since, useArabic, ar)

        fun fill(v: RemoteViews, big: Boolean) {
            // Name pill on the reading side, crisp adhan time on the opposite side
            val label = c.getString(if (s.since) R.string.since_short else R.string.remaining_short)
            val time = Widgets.fmt(s.time, useArabic)
            val nameId = if (ar) R.id.b_right else R.id.b_left
            val timeId = if (ar) R.id.b_left else R.id.b_right

            v.setTextViewText(nameId, name)
            v.setInt(nameId, "setBackgroundResource", R.drawable.bg_banner_prayer_pill)
            v.setViewPadding(nameId, pillPadH, pillPadV, pillPadH, pillPadV)
            v.setInt(nameId, "setMinWidth", pillMinW)
            v.setTextColor(nameId, GOLD)

            v.setTextViewText(timeId, time)
            v.setInt(timeId, "setBackgroundResource", R.drawable.pill_none)
            v.setViewPadding(timeId, 0, 0, 0, 0)
            v.setInt(timeId, "setMinWidth", 0)
            v.setTextColor(timeId, SOFT_WHITE)

            v.setTextViewText(R.id.b_lab_r, if (ar) label else "")
            v.setTextViewText(R.id.b_lab_l, if (ar) "" else label)
            v.setViewVisibility(R.id.b_lab_r, if (ar) android.view.View.VISIBLE else android.view.View.GONE)
            v.setViewVisibility(R.id.b_lab_l, if (ar) android.view.View.GONE else android.view.View.VISIBLE)
            if (useArabic) {
                v.setViewVisibility(R.id.b_timer, android.view.View.GONE)
                v.setViewVisibility(R.id.b_timer_ar, android.view.View.VISIBLE)
                v.setTextViewText(R.id.b_timer_ar, countdownStr)
            } else {
                v.setViewVisibility(R.id.b_timer, android.view.View.VISIBLE)
                v.setViewVisibility(R.id.b_timer_ar, android.view.View.GONE)
                Widgets.countdown(v, R.id.b_timer, s.time, s.since)
            }

            val activeProg = if (ar) R.id.b_prog_rtl else R.id.b_prog_ltr
            val inactiveProg = if (ar) R.id.b_prog_ltr else R.id.b_prog_rtl
            v.setViewVisibility(activeProg, android.view.View.VISIBLE)
            v.setViewVisibility(inactiveProg, android.view.View.GONE)
            v.setProgressBar(activeProg, 100, progressPct, false)

            v.setTextViewText(R.id.b_sub, if (big) sub else subShort)
            if (!big) return

            v.setViewVisibility(R.id.b_edge_l, android.view.View.VISIBLE)
            v.setViewVisibility(R.id.b_edge_r, android.view.View.VISIBLE)
            v.setTextViewText(R.id.b_edge_l, if (ar) nextEdge else prevEdge)
            v.setTextColor(R.id.b_edge_l, if (ar) GOLD else MUTED_EDGE)
            v.setTextViewText(R.id.b_edge_r, if (ar) prevEdge else nextEdge)
            v.setTextColor(R.id.b_edge_r, if (ar) MUTED_EDGE else GOLD)

            val showStrip = prefs.opt("b_times")
            v.setViewVisibility(R.id.b_strip, if (showStrip) android.view.View.VISIBLE else android.view.View.GONE)
            if (!showStrip) return
            val labels = intArrayOf(R.string.fajr, R.string.sunrise, R.string.dhuhr, R.string.asr, R.string.maghrib, R.string.isha)
            val cells = intArrayOf(R.id.c0, R.id.c1, R.id.c2, R.id.c3, R.id.c4, R.id.c5)
            val ns = intArrayOf(R.id.cn0, R.id.cn1, R.id.cn2, R.id.cn3, R.id.cn4, R.id.cn5)
            val ts = intArrayOf(R.id.ct0, R.id.ct1, R.id.ct2, R.id.ct3, R.id.ct4, R.id.ct5)
            for (slot in 0..5) {
                val r = if (ar) 5 - slot else slot   // Arabic: Fajr on the right
                val hi = r == s.row && shownDate == today
                val passed = !hi && todayTimes[r].isBefore(now)
                v.setTextViewText(ns[slot], if (r == 2) Names.of(c, 1, today) else c.getString(labels[r]))
                v.setTextViewText(ts[slot], Widgets.fmt(todayTimes[r]))
                v.setInt(cells[slot], "setBackgroundResource", if (hi) R.drawable.bg_banner_cell_active else R.drawable.pill_none)
                v.setTextColor(ns[slot], when {
                    hi -> GOLD
                    passed -> DIM_NAME
                    else -> 0xD9FFFFFF.toInt()
                })
                v.setTextColor(ts[slot], when {
                    hi -> WHITE
                    passed -> DIM_TIME
                    else -> SOFT_WHITE
                })
            }
        }
        val small = RemoteViews(ctx.packageName, R.layout.notif_small).also { fill(it, false) }
        val big = RemoteViews(ctx.packageName, R.layout.notif_big).also { fill(it, true) }

        val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val qibla = PendingIntent.getActivity(ctx, 4, Qibla.intent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = SahlNotif.apply(ctx, Notification.Builder(ctx, CHANNEL))
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setContentTitle(name)
            .setContentText(subShort)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColor(GOLD)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(ctx, R.drawable.ic_mosque),
                    c.getString(R.string.times_btn),
                    open,
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(ctx, R.drawable.ic_qibla),
                    c.getString(R.string.qibla),
                    qibla,
                ).build(),
            )
            .build()
        nm.notify(ID, n)
    }
}
