package com.sahl.adhan

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == AdhanService.ACTION_STOP) {
            AdhanService.stopNow(ctx)
            return
        }
        if (intent.action == Scheduler.ACTION_DND_START) {
            val dur = intent.getIntExtra(Scheduler.EXTRA_DND_MIN, Prefs(ctx).dndDurationMin)
            PrayerQuietMode.enterQuiet(ctx, dur)
            Scheduler.scheduleAll(ctx)
            return
        }
        if (intent.action == Scheduler.ACTION_DND_END) {
            PrayerQuietMode.exitQuiet(ctx)
            return
        }
        if (intent.action == Scheduler.ACTION_REMINDER) {
            val kind = intent.getStringExtra(Scheduler.EXTRA_REMINDER_KIND) ?: ""
            postReminder(ctx, kind)
            Scheduler.scheduleAll(ctx)
            return
        }
        if (intent.action == Scheduler.ACTION_LOC_CHECK) {
            Scheduler.scheduleLocationCheck(ctx)
            AutoLocation.syncPassiveRegistration(ctx)
            val pending = goAsync()
            AutoLocation.checkIfNeeded(ctx, force = true, background = true, onDone = { pending.finish() })
            return
        }
        if (intent.action == Scheduler.ACTION_ALERT) {
            val prayer = intent.getIntExtra(Scheduler.EXTRA_PRAYER, -1)
            val mode = intent.getIntExtra(Scheduler.EXTRA_MODE, ALERT_SHORT)
            when (mode) {
                ALERT_FULL -> {
                    cleanupOnAdhan(ctx, prayer)
                    val prefs = Prefs(ctx)
                    val sound = if (prayer == 0 && prefs.fajrSound != "same") prefs.fajrSound else null
                    when {
                        isMutedByRinger(ctx) -> silentNotify(ctx, prayer)
                        !AdhanService.start(ctx, prayer, sound) -> shortAlert(ctx, prayer)
                    }
                }
                ALERT_IQAMA -> {
                    val key = Prefs(ctx).iqamaSound
                    when {
                        isMutedByRinger(ctx) -> silentNotify(ctx, prayer)
                        !AdhanService.start(ctx, prayer, key) -> shortAlert(ctx, prayer, key)
                    }
                }
                ALERT_PRE_ADHAN, ALERT_SHORT -> {
                    if (mode == ALERT_SHORT) cleanupOnAdhan(ctx, prayer)
                    shortAlert(ctx, prayer)
                }
            }
        }
        Scheduler.scheduleAll(ctx)
        Widgets.updateAll(ctx)
        SahlPrayerStateProvider.notifyStateChanged(ctx)
        Updater.dailyCheck(ctx)
        Official.syncIfNeeded(ctx)   // once a day: fetch the official Qatar Calendar times
        AutoLocation.syncPassiveRegistration(ctx)
        val pending = goAsync()
        AutoLocation.checkIfNeeded(ctx, background = true, onDone = { pending.finish() })
    }

    companion object {
        internal const val PRAYER_ALERT_TIMEOUT_MS = 30 * 60_000L

        internal fun notificationId(prayer: Int): Int = 1000 + prayer + 1

        internal fun alertTimeoutMs(ctx: Context, prayer: Int): Long = when {
            prayer in 20..24 -> Prefs(ctx).preAdhanMin(prayer - 20).coerceAtLeast(1) * 60_000L
            prayer == -3 -> 60_000L
            else -> PRAYER_ALERT_TIMEOUT_MS
        }

        internal fun cleanupOnAdhan(ctx: Context, prayer: Int) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            when {
                prayer in 0..4 -> {
                    for (p in 0..4) {
                        nm.cancel(notificationId(20 + p))
                        if (p != prayer) nm.cancel(notificationId(p))
                        nm.cancel(notificationId(10 + p))
                    }
                }
                prayer == -1 -> {
                    nm.cancel(notificationId(-3))
                    nm.cancel(notificationId(-2))
                }
            }
        }

        fun isMutedByRinger(ctx: Context): Boolean {
            if (Prefs(ctx).opt("sound_in_silent")) return false
            val am = ctx.getSystemService(android.media.AudioManager::class.java)
            return am.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL
        }

        private fun addPostSalahAction(ctx: Context, c: Context, prayer: Int, b: Notification.Builder) {
            if (prayer in 0..4 || prayer in 10..14) {
                val postSalah = PendingIntent.getActivity(
                    ctx, 12,
                    Intent(ctx, MainActivity::class.java).putExtra("open_tab", 1).putExtra("open_adhkar", "post_salah"),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                b.addAction(Notification.Action.Builder(null, c.getString(R.string.post_salah_adhkar), postSalah).build())
            }
        }

        internal fun alertPresentation(ctx: Context, prayer: Int): SahlNotif.AlertPresentation {
            val c = ctx.localized()
            val prefs = Prefs(ctx)
            Widgets.arabicNumerals = prefs.useArabicNumerals
            val today = java.time.LocalDate.now(prefs.zone)
            val city = prefs.city.let { if (Names.isArabic(c)) it.ar else it.en }
            val prayerIdx = when {
                prayer in 20..24 -> prayer - 20
                prayer in 10..14 -> prayer - 10
                prayer in 0..4 -> prayer
                else -> -1
            }
            val timeStr = when {
                prayerIdx in 0..4 -> {
                    val row = if (prayerIdx == 0) 0 else prayerIdx + 1
                    runCatching { Widgets.fmt(prefs.times(today)[row]) }.getOrNull()
                }
                prayer == 5 -> runCatching { Widgets.fmt(prefs.times(today)[1]) }.getOrNull()
                else -> null
            }
            val subtitle = if (!timeStr.isNullOrBlank()) "$city · $timeStr" else city
            val fallbackTitle = title(ctx, prayer)
            return when {
                prayer in 20..24 -> {
                    val p = prayer - 20
                    val mins = prefs.preAdhanMin(p)
                    SahlNotif.AlertPresentation(
                        label = c.getString(R.string.notif_prayer_approaching),
                        countdown = SahlNotif.formatMinutes(c, mins),
                        prayerName = Names.of(c, p, today),
                        subtitle = subtitle,
                        fallbackTitle = fallbackTitle,
                    )
                }
                prayer == -3 -> SahlNotif.AlertPresentation(
                    label = c.getString(R.string.notif_prayer_approaching),
                    countdown = SahlNotif.formatMinutes(c, 1),
                    prayerName = c.getString(R.string.test_pre_adhan_title),
                    subtitle = subtitle,
                    fallbackTitle = fallbackTitle,
                )
                prayer in 10..14 -> SahlNotif.AlertPresentation(
                    label = c.getString(R.string.notif_iqama_badge),
                    countdown = null,
                    prayerName = Names.of(c, prayer - 10, today),
                    subtitle = subtitle,
                    fallbackTitle = fallbackTitle,
                )
                prayer == -2 -> SahlNotif.AlertPresentation(
                    label = c.getString(R.string.notif_iqama_badge),
                    countdown = null,
                    prayerName = c.getString(R.string.test_iqama_title),
                    subtitle = subtitle,
                    fallbackTitle = fallbackTitle,
                )
                prayer == 5 -> SahlNotif.AlertPresentation(
                    label = c.getString(R.string.notif_prayer_time_badge),
                    countdown = null,
                    prayerName = c.getString(R.string.sunrise_time),
                    subtitle = subtitle,
                    fallbackTitle = fallbackTitle,
                )
                prayer == 6 -> SahlNotif.AlertPresentation(
                    label = c.getString(R.string.notif_prayer_time_badge),
                    countdown = null,
                    prayerName = c.getString(R.string.first_adhan),
                    subtitle = subtitle,
                    fallbackTitle = fallbackTitle,
                )
                prayer < 0 -> SahlNotif.AlertPresentation(
                    label = c.getString(R.string.notif_prayer_time_badge),
                    countdown = null,
                    prayerName = c.getString(R.string.test_title),
                    subtitle = subtitle,
                    fallbackTitle = fallbackTitle,
                )
                else -> SahlNotif.AlertPresentation(
                    label = c.getString(R.string.notif_prayer_time_badge),
                    countdown = null,
                    prayerName = Names.of(c, prayer, today),
                    subtitle = subtitle,
                    fallbackTitle = fallbackTitle,
                )
            }
        }

        fun silentNotify(ctx: Context, prayer: Int) {
            cleanupOnAdhan(ctx, prayer)
            Scheduler.ensureChannels(ctx)
            val prefs = Prefs(ctx)
            if (CarNotifications.isEligibleAlertPrayer(prayer) &&
                CarNotifications.shouldUseCarMessagingStyle(prefs.androidAutoAlerts, CarConnectionDetector.isCarConnected(ctx)) &&
                CarNotifications.postAlert(ctx, prayer, notificationId(prayer), alertTimeoutMs(ctx, prayer))
            ) {
                return
            }
            val c = ctx.localized()
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val presentation = alertPresentation(ctx, prayer)
            val timeoutMs = alertTimeoutMs(ctx, prayer)
            fun base(decorated: Boolean): Notification {
                val b = Notification.Builder(ctx, "adhan_silent")
                if (decorated) {
                    SahlNotif.applyAmberCard(ctx, b, presentation)
                } else {
                    SahlNotif.apply(ctx, b)
                        .setContentTitle(presentation.fallbackTitle)
                        .setContentText(presentation.subtitle)
                }
                b.setCategory(Notification.CATEGORY_REMINDER)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setTimeoutAfter(timeoutMs)
                addPostSalahAction(ctx, c, prayer, b)
                return b.build()
            }
            SahlNotif.notifySafe(nm, notificationId(prayer), { base(true) }, { base(false) })
        }

        fun postReminder(ctx: Context, kind: String) {
            try {
                val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
                if (!nm.areNotificationsEnabled()) return
                Scheduler.ensureChannels(ctx)
                val c = ctx.localized()
                val (titleRes, bodyRes, tab, cat) = when (kind) {
                    "suhoor" -> Quad(R.string.rem_suhoor_title, R.string.rem_suhoor_body, 0, "")
                    "tahajjud" -> Quad(R.string.rem_tahajjud_title, R.string.rem_tahajjud_body, 0, "")
                    "adhkar_am" -> Quad(R.string.rem_adhkar_am_title, R.string.rem_adhkar_am_body, 1, "morning")
                    "adhkar_pm" -> Quad(R.string.rem_adhkar_pm_title, R.string.rem_adhkar_pm_body, 1, "evening")
                    else -> Quad(R.string.rem_fast_title, R.string.rem_fast_body, 2, "")
                }
                val i = Intent(ctx, MainActivity::class.java).putExtra("open_tab", tab)
                if (cat.isNotEmpty()) i.putExtra("open_adhkar", cat)
                val open = PendingIntent.getActivity(ctx, 700 + (kind.hashCode() and 0x3F), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val n = SahlNotif.apply(ctx, Notification.Builder(ctx, "reminders"))
                    .setContentTitle(c.getString(titleRes))
                    .setContentText(c.getString(bodyRes))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
                nm.notify(700 + (kind.hashCode() and 0x3F), n)
            } catch (_: Exception) {}
        }

        private data class Quad(val a: Int, val b: Int, val c: Int, val d: String)

        fun title(ctx: Context, prayer: Int): String {
            val c = ctx.localized()
            return when {
                prayer == -3 -> c.getString(R.string.test_pre_adhan_title)
                prayer == -2 -> c.getString(R.string.test_iqama_title)
                prayer < 0 -> c.getString(R.string.test_title)
                prayer == 5 -> c.getString(R.string.sunrise_time)
                prayer == 6 -> c.getString(R.string.first_adhan)
                prayer in 20..24 -> {
                    val p = prayer - 20
                    c.getString(
                        R.string.pre_adhan_time_formatted,
                        SahlNotif.formatMinutes(c, Prefs(ctx).preAdhanMin(p)),
                        Names.of(c, p, java.time.LocalDate.now(Prefs(ctx).zone))
                    )
                }
                prayer in 10..14 -> c.getString(R.string.iqama_time, Names.of(c, prayer - 10, java.time.LocalDate.now(Prefs(ctx).zone)))
                else -> c.getString(R.string.time_for, Names.of(c, prayer, java.time.LocalDate.now(Prefs(ctx).zone)))
            }
        }

        fun shortAlert(ctx: Context, prayer: Int, soundKey: String? = null) {
            cleanupOnAdhan(ctx, prayer)
            if (isMutedByRinger(ctx)) { silentNotify(ctx, prayer); return }
            // Your own short sound and Iqama alerts play through AdhanService so Stop / volume down / flip all work
            val key = soundKey ?: when {
                prayer == -3 || prayer in 20..24 -> Prefs(ctx).preAdhanSound
                prayer == -2 || prayer in 10..14 -> Prefs(ctx).iqamaSound
                else -> Prefs(ctx).shortSound
            }
            if (soundKey == null && (prayer in 10..14 || Sounds.isCustom(key)) && AdhanService.start(ctx, prayer, key)) return
            val prefs = Prefs(ctx)
            if (CarNotifications.isEligibleAlertPrayer(prayer) &&
                CarNotifications.shouldUseCarMessagingStyle(prefs.androidAutoAlerts, CarConnectionDetector.isCarConnected(ctx)) &&
                CarNotifications.postAlert(ctx, prayer, notificationId(prayer), alertTimeoutMs(ctx, prayer), key)
            ) {
                return
            }
            Scheduler.ensureChannels(ctx, key)
            val c = ctx.localized()
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val channelId = Scheduler.shortChannelId(ctx, key)
            val presentation = alertPresentation(ctx, prayer)
            val timeoutMs = alertTimeoutMs(ctx, prayer)
            fun base(decorated: Boolean): Notification {
                val b = Notification.Builder(ctx, channelId)
                if (decorated) {
                    SahlNotif.applyAmberCard(ctx, b, presentation)
                } else {
                    SahlNotif.apply(ctx, b)
                        .setContentTitle(presentation.fallbackTitle)
                        .setContentText(presentation.subtitle)
                }
                b.setCategory(Notification.CATEGORY_REMINDER)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setTimeoutAfter(timeoutMs)
                addPostSalahAction(ctx, c, prayer, b)
                return b.build()
            }
            SahlNotif.notifySafe(nm, notificationId(prayer), { base(true) }, { base(false) })
        }

        fun postCarTestAlert(ctx: Context): Boolean {
            val prefs = Prefs(ctx)
            if (!CarNotifications.shouldUseCarMessagingStyle(prefs.androidAutoAlerts, CarConnectionDetector.isCarConnected(ctx), forceCar = true)) {
                return false
            }
            return CarNotifications.postAlert(
                ctx = ctx,
                prayer = -1,
                notifId = notificationId(-1),
                timeoutMs = PRAYER_ALERT_TIMEOUT_MS,
                soundKey = prefs.shortSound,
            )
        }
    }
}

/** Reboot, clock change, time-zone change, exact-alarm grant, app update -> rebuild schedule and widgets */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        PrayerQuietMode.reconcile(ctx)
        Scheduler.scheduleAll(ctx)
        Widgets.updateAll(ctx)
        SahlPrayerStateProvider.notifyStateChanged(ctx)
        if (intent.action == android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) return
        Official.syncIfNeeded(ctx)
        AutoLocation.syncPassiveRegistration(ctx)
        val pending = goAsync()
        AutoLocation.checkIfNeeded(ctx, force = intent.action == Intent.ACTION_TIMEZONE_CHANGED, background = true, onDone = { pending.finish() })
    }
}

/** Handles system car-mode entry without requiring sensitive Bluetooth permissions. */
class CarModeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == android.app.UiModeManager.ACTION_ENTER_CAR_MODE) {
            CarAdhkarEngine.onCarConnected(ctx)
        }
    }
}

/** Passive background location updates & manual widget refresh */
class LocationReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == AutoLocation.ACTION_WIDGET_REFRESH) {
            val app = ctx.applicationContext
            val locCtx = app.localized()
            if (!AutoLocation.hasPermission(app)) {
                android.widget.Toast.makeText(locCtx, locCtx.getString(R.string.need_loc), android.widget.Toast.LENGTH_LONG).show()
                app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            android.widget.Toast.makeText(locCtx, locCtx.getString(R.string.locating), android.widget.Toast.LENGTH_SHORT).show()
            val pending = goAsync()
            AutoLocation.refreshManual(app) { label ->
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    val lCtx = app.localized()
                    val msg = if (label != null) lCtx.getString(R.string.loc_updated_title, label) else lCtx.getString(R.string.no_location)
                    android.widget.Toast.makeText(lCtx, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
                pending.finish()
            }
            return
        }
        val loc = if (android.os.Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(android.location.LocationManager.KEY_LOCATION_CHANGED, android.location.Location::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(android.location.LocationManager.KEY_LOCATION_CHANGED)
        } ?: return
        val pending = goAsync()
        AutoLocation.onBackgroundLocation(ctx, loc) { pending.finish() }
    }
}
