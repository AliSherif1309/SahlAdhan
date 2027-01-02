package com.sahl.adhan

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import java.time.ZonedDateTime

/**
 * Schedules: one exact alarm per prayer (next occurrence), plus one refresh alarm at the
 * next boundary (next prayer or midnight) so widgets switch without polling.
 */
object Scheduler {
    const val EXTRA_PRAYER = "prayer"
    const val EXTRA_MODE = "mode"
    const val EXTRA_DND_MIN = "dnd_min"
    const val EXTRA_REMINDER_KIND = "rem_kind"
    const val ACTION_ALERT = "com.sahl.adhan.ALERT"
    const val ACTION_REFRESH = "com.sahl.adhan.REFRESH"
    const val ACTION_LOC_CHECK = "com.sahl.adhan.LOC_CHECK"
    const val ACTION_DND_START = "com.sahl.adhan.DND_START"
    const val ACTION_DND_END = "com.sahl.adhan.DND_END"
    const val ACTION_REMINDER = "com.sahl.adhan.REMINDER"
    private const val REQ_DND_START = 50
    private const val REQ_REFRESH = 100
    private const val REQ_LOC = 101
    private const val REQ_SUHOOR = 102
    private const val REQ_TAHAJJUD = 103
    private const val REQ_FAST = 104
    private const val REQ_DND_END = 106
    private const val REQ_ADHKAR_AM = 107
    private const val REQ_ADHKAR_PM = 108
    private const val REQ_TEST = 200

    fun canExact(ctx: Context): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java)
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    /** Picks the next upcoming Last-Third-of-the-Night alert, including after midnight before Fajr. */
    internal fun pickNextTahajjud(
        now: ZonedDateTime,
        yesterdayLastThird: ZonedDateTime,
        todayLastThird: ZonedDateTime,
        tomorrowLastThird: ZonedDateTime,
    ): ZonedDateTime = listOf(yesterdayLastThird, todayLastThird, tomorrowLastThird)
        .firstOrNull { it.isAfter(now) } ?: tomorrowLastThird

    private fun setAt(ctx: Context, millis: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (canExact(ctx)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
                return
            } catch (_: SecurityException) {}
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
    }

    private fun setAlarmClockAt(ctx: Context, millis: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (canExact(ctx)) {
            try {
                val showIntent = PendingIntent.getActivity(
                    ctx, 0, Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.setAlarmClock(AlarmManager.AlarmClockInfo(millis, showIntent), pi)
                return
            } catch (_: SecurityException) {}
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
    }

    private fun pi(ctx: Context, req: Int, intent: Intent) = PendingIntent.getBroadcast(
        ctx, req, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun scheduleAll(ctx: Context) {
        val prefs = Prefs(ctx)
        val now = ZonedDateTime.now(prefs.zone)
        val today = prefs.fard(now.toLocalDate())
        val tomorrow = prefs.fard(now.toLocalDate().plusDays(1))
        val am = ctx.getSystemService(AlarmManager::class.java)

        val sunToday = prefs.times(now.toLocalDate())[1]
        val sunTomorrow = prefs.times(now.toLocalDate().plusDays(1))[1]
        val first = prefs.firstAdhan(now).let { if (it.isAfter(now)) it else prefs.firstAdhan(now.plusDays(1)) }
        for (i in 0..6) {
            val intent = Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_ALERT)
                .putExtra(EXTRA_PRAYER, i).putExtra(EXTRA_MODE, prefs.alert(i))
            val p = pi(ctx, i, intent)
            if (prefs.alert(i) == ALERT_OFF) { am.cancel(p); continue }
            val t = if (i == 6) first else if (i == 5) (if (sunToday.isAfter(now)) sunToday else sunTomorrow)
                    else if (today[i].isAfter(now)) today[i] else tomorrow[i]
            if (i in 0..4) setAlarmClockAt(ctx, t.toInstant().toEpochMilli(), p)
            else setAt(ctx, t.toInstant().toEpochMilli(), p)
        }

        // Iqama alerts (optional): adhan time + minutes, played via AdhanService so stop methods work
        for (i in 0..4) {
            val p = pi(ctx, 20 + i, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_ALERT)
                .putExtra(EXTRA_PRAYER, 10 + i).putExtra(EXTRA_MODE, ALERT_IQAMA))
            if (!prefs.opt("iqama") || !prefs.iqamaEnabled(i)) { am.cancel(p); continue }
            val m = prefs.iqamaMin(i).toLong()
            val t = today[i].plusMinutes(m).let { if (it.isAfter(now)) it else tomorrow[i].plusMinutes(m) }
            setAt(ctx, t.toInstant().toEpochMilli(), p)
        }

        // Pre-adhan alerts (optional): adhan time - minutes
        for (i in 0..4) {
            val p = pi(ctx, 30 + i, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_ALERT)
                .putExtra(EXTRA_PRAYER, 20 + i).putExtra(EXTRA_MODE, ALERT_PRE_ADHAN))
            if (!prefs.opt("pre_adhan") || !prefs.preAdhanEnabled(i)) { am.cancel(p); continue }
            val m = prefs.preAdhanMin(i).toLong()
            val t = today[i].minusMinutes(m).let { if (it.isAfter(now)) it else tomorrow[i].minusMinutes(m) }
            setAt(ctx, t.toInstant().toEpochMilli(), p)
        }

        // Refresh at the next change: next time (incl. Sunrise), end of a 30-min "since" period, or midnight
        val shown = prefs.show(now)
        val candidates = mutableListOf(prefs.nextRow(now).second, now.toLocalDate().plusDays(1).atStartOfDay(prefs.zone))
        if (shown.since) candidates += shown.time.plusMinutes(30)
        val boundary = candidates.filter { it.isAfter(now) }.minOrNull() ?: now.plusMinutes(15)
        setAt(ctx, boundary.toInstant().toEpochMilli() + 1000,
            pi(ctx, REQ_REFRESH, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_REFRESH)))

        // Mosque Quiet Mode (Auto-DND) per prayer
        val dndActive = prefs.opt("auto_dnd") && PrayerQuietMode.hasAccess(ctx)
        for (i in 0..4) {
            val offsetMin = if (prefs.dndStartAtIqama && prefs.opt("iqama") && prefs.iqamaEnabled(i)) prefs.iqamaMin(i).toLong() else 0L
            val tToday = today[i].plusMinutes(offsetMin)
            val tTomorrow = tomorrow[i].plusMinutes(offsetMin)
            val t = if (tToday.isAfter(now)) tToday else tTomorrow
            val dur = if (i == 1 && t.dayOfWeek == java.time.DayOfWeek.FRIDAY) prefs.dndJumuahMin else prefs.dndDurationMin
            val p = pi(ctx, REQ_DND_START + i, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_DND_START).putExtra(EXTRA_DND_MIN, dur))
            if (!dndActive || !prefs.dndEnabled(i)) { am.cancel(p); continue }
            setAt(ctx, t.toInstant().toEpochMilli(), p)
        }

        // Sunnah & Adhkar reminders
        val sunnahYesterday = prefs.sunnah(now.toLocalDate().minusDays(1))
        val sunnahToday = prefs.sunnah(now.toLocalDate())
        val sunnahTomorrow = prefs.sunnah(now.toLocalDate().plusDays(1))
        fun schedRem(req: Int, kind: String, enabled: Boolean, t1: ZonedDateTime, t2: ZonedDateTime) {
            val p = pi(ctx, req, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_REMINDER).putExtra(EXTRA_REMINDER_KIND, kind))
            if (!enabled) { am.cancel(p); return }
            val t = if (t1.isAfter(now)) t1 else t2
            if (t.isAfter(now)) setAt(ctx, t.toInstant().toEpochMilli(), p)
        }
        val nextTahajjud = pickNextTahajjud(now, sunnahYesterday.lastThird, sunnahToday.lastThird, sunnahTomorrow.lastThird)
        schedRem(REQ_SUHOOR, "suhoor", prefs.opt("suhoor_alert"), sunnahToday.imsak, sunnahTomorrow.imsak)
        schedRem(REQ_TAHAJJUD, "tahajjud", prefs.opt("tahajjud_alert"), nextTahajjud, sunnahTomorrow.lastThird)
        schedRem(REQ_ADHKAR_AM, "adhkar_am", prefs.opt("adhkar_morning"), today[0].plusMinutes(20), tomorrow[0].plusMinutes(20))
        schedRem(REQ_ADHKAR_PM, "adhkar_pm", prefs.opt("adhkar_evening"), today[2].plusMinutes(20), tomorrow[2].plusMinutes(20))

        // Sunnah fasting eve reminder (20:00 the night before Monday/Thursday, White Days 13-15, Arafah, Ashura, Dhul-Hijjah 1-9)
        val fastP = pi(ctx, REQ_FAST, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_REMINDER).putExtra(EXTRA_REMINDER_KIND, "fast"))
        val monThu = prefs.opt("fast_mon_thu")
        val whiteDays = prefs.opt("fast_white_days")
        val seasons = prefs.opt("fast_seasons")
        if (!monThu && !whiteDays && !seasons) {
            am.cancel(fastP)
        } else {
            var nextFastEve: ZonedDateTime? = null
            for (dOff in 0..35) {
                val eveDate = now.toLocalDate().plusDays(dOff.toLong())
                val candidate = eveDate.atTime(20, 0).atZone(prefs.zone)
                if (!candidate.isAfter(now)) continue
                val fastDay = eveDate.plusDays(1)
                val dow = fastDay.dayOfWeek
                val isMonThu = monThu && (dow == java.time.DayOfWeek.MONDAY || dow == java.time.DayOfWeek.THURSDAY)
                val uq = SeasonalWorship.ummAlQuraDate(fastDay, prefs.hijriOffset)
                val isWhite = whiteDays && uq.day in 13..15
                val isSeason = seasons && (
                    (uq.month == 12 && uq.day in 1..9) ||
                        (uq.month == 1 && (uq.day == 9 || uq.day == 10))
                    )
                if (isMonThu || isWhite || isSeason) { nextFastEve = candidate; break }
            }
            if (nextFastEve != null) setAt(ctx, nextFastEve.toInstant().toEpochMilli(), fastP) else am.cancel(fastP)
        }

        scheduleLocationCheck(ctx)
    }

    fun scheduleDndEnd(ctx: Context, millis: Long) {
        setAt(ctx, millis, pi(ctx, REQ_DND_END, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_DND_END)))
    }

    fun scheduleLocationCheck(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val p = pi(ctx, REQ_LOC, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_LOC_CHECK))
        if (!Prefs(ctx).opt("auto_location") || !AutoLocation.hasPermission(ctx) || !AutoLocation.hasBackgroundPermission(ctx)) {
            am.cancel(p)
            return
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 30 * 60_000L, p)
    }

    fun scheduleTest(ctx: Context, mode: Int) {
        val prayer = when (mode) {
            ALERT_IQAMA -> -2
            ALERT_PRE_ADHAN -> -3
            else -> -1
        }
        val intent = Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_ALERT)
            .putExtra(EXTRA_PRAYER, prayer).putExtra(EXTRA_MODE, mode)
        setAt(ctx, System.currentTimeMillis() + 60_000, pi(ctx, REQ_TEST + mode, intent))
    }

    /** Short alerts: one notification channel per sound (Android fixes a channel's sound). */
    fun shortChannelId(ctx: Context, key: String = Prefs(ctx).shortSound) =
        if (Sounds.isCustom(key)) "short_custom_safe" else "short_$key"

    fun ensureChannels(ctx: Context, shortKey: String? = null) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val c = ctx.localized()
        val playing = NotificationChannel("adhan_playing", c.getString(R.string.playing), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(true); setBypassDnd(true)
        }
        nm.createNotificationChannel(playing)
        val silent = NotificationChannel("adhan_silent", c.getString(R.string.alerts), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(true)
        }
        nm.createNotificationChannel(silent)
        val reminders = NotificationChannel("reminders", c.getString(R.string.reminders_channel), NotificationManager.IMPORTANCE_DEFAULT)
        nm.createNotificationChannel(reminders)
        val key = shortKey ?: Prefs(ctx).shortSound
        val label = Sounds.short.firstOrNull { it.key == key }?.label ?: R.string.alert_short
        val short = NotificationChannel(shortChannelId(ctx, key), c.getString(R.string.alert_short) + " · " + c.getString(label),
            NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(Sounds.channelUri(ctx, key), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true)
        }
        nm.createNotificationChannel(short)
        CarNotifications.ensureChannel(ctx, key)
    }
}
