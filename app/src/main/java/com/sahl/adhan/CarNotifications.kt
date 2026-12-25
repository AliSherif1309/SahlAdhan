package com.sahl.adhan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import java.time.LocalDate

/**
 * Pure-platform Android Auto MessagingStyle alert builder for active prayer-time
 * and pre-adhan alerts only. The ongoing countdown banner is never routed here.
 */
object CarNotifications {
    const val CHANNEL_ID = "car_alerts"
    const val ACTION_MARK_READ = "com.sahl.adhan.CAR_MARK_READ"
    const val ACTION_REPLY = "com.sahl.adhan.CAR_REPLY"
    const val EXTRA_NOTIF_ID = "car_notif_id"
    const val EXTRA_REPLY_TEXT = "car_reply_text"
    internal const val EXTRA_SHOWS_USER_INTERFACE = "android.support.action.showsUserInterface"

    internal fun shouldUseCarMessagingStyle(
        toggleEnabled: Boolean,
        carConnected: Boolean,
        forceCar: Boolean = false,
    ): Boolean = toggleEnabled && (carConnected || forceCar)

    internal fun isEligibleAlertPrayer(prayer: Int): Boolean =
        prayer in 0..6 || prayer in 20..24 || prayer == -1 || prayer == -3

    internal fun formatAlertMessage(
        headline: String,
        formattedTime: String?,
        useArabicNumerals: Boolean,
    ): String {
        val base = headline.trim()
        val time = formattedTime?.trim().orEmpty()
        val combined = if (time.isNotEmpty()) "$base — $time" else base
        return NumeralFormatter.formatDigits(combined, useArabicNumerals)
    }

    fun ensureChannel(ctx: Context, soundKey: String = Prefs(ctx).shortSound) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val c = ctx.localized()
        val channel = NotificationChannel(
            CHANNEL_ID,
            c.getString(R.string.car_alerts_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(
                Sounds.channelUri(ctx, soundKey),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }

    fun headlineFor(ctx: Context, prayer: Int): String {
        val c = ctx.localized()
        val prefs = Prefs(ctx)
        val today = LocalDate.now(prefs.zone)
        return when {
            prayer == -3 -> c.getString(R.string.test_pre_adhan_title)
            prayer == -1 -> c.getString(R.string.car_time_for_now, Names.of(c, 2, today))
            prayer in 0..4 -> c.getString(R.string.car_time_for_now, Names.of(c, prayer, today))
            prayer == 5 -> c.getString(R.string.sunrise_time)
            prayer == 6 -> c.getString(R.string.first_adhan)
            prayer in 20..24 -> {
                val p = prayer - 20
                c.getString(
                    R.string.pre_adhan_time_formatted,
                    SahlNotif.formatMinutes(c, prefs.preAdhanMin(p)),
                    Names.of(c, p, today),
                )
            }
            else -> AlarmReceiver.title(ctx, prayer)
        }
    }

    private fun formattedTimeFor(ctx: Context, prayer: Int): String? {
        val prefs = Prefs(ctx)
        val useArabic = prefs.useArabicNumerals
        Widgets.arabicNumerals = useArabic
        val today = LocalDate.now(prefs.zone)
        val prayerIdx = when {
            prayer in 20..24 -> prayer - 20
            prayer in 0..4 -> prayer
            prayer == -1 -> 2 // Asr example for car test alert
            else -> -1
        }
        return when {
            prayerIdx in 0..4 -> {
                val row = if (prayerIdx == 0) 0 else prayerIdx + 1
                runCatching { Widgets.fmt(prefs.times(today)[row], useArabic) }.getOrNull()
            }
            prayer == 5 -> runCatching { Widgets.fmt(prefs.times(today)[1], useArabic) }.getOrNull()
            else -> null
        }
    }

    fun buildAlertNotification(
        ctx: Context,
        prayer: Int,
        notifId: Int,
        timeoutMs: Long = AlarmReceiver.PRAYER_ALERT_TIMEOUT_MS,
        soundKey: String = Prefs(ctx).shortSound,
    ): Notification {
        ensureChannel(ctx, soundKey)
        val c = ctx.localized()
        val prefs = Prefs(ctx)
        val appName = c.getString(R.string.app_name)
        val messageText = formatAlertMessage(
            headline = headlineFor(ctx, prayer),
            formattedTime = formattedTimeFor(ctx, prayer),
            useArabicNumerals = prefs.useArabicNumerals,
        )
        val nowMs = System.currentTimeMillis()
        val open = PendingIntent.getActivity(
            ctx,
            0,
            Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val readIntent = Intent(ctx, CarAlertReceiver::class.java)
            .setAction(ACTION_MARK_READ)
            .putExtra(EXTRA_NOTIF_ID, notifId)
        val readPi = PendingIntent.getBroadcast(
            ctx,
            notifId + 5000,
            readIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val replyIntent = Intent(ctx, CarAlertReceiver::class.java)
            .setAction(ACTION_REPLY)
            .putExtra(EXTRA_NOTIF_ID, notifId)
        val replyFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val replyPi = PendingIntent.getBroadcast(
            ctx,
            notifId + 6000,
            replyIntent,
            replyFlags,
        )
        val remoteInput = RemoteInput.Builder(EXTRA_REPLY_TEXT)
            .setLabel(c.getString(R.string.car_reply_hint))
            .build()

        val builder = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(SahlNotif.EMERALD)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentTitle(appName)
            .setContentText(messageText)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(timeoutMs)

        val noUiExtras = Bundle().apply { putBoolean(EXTRA_SHOWS_USER_INTERFACE, false) }
        if (Build.VERSION.SDK_INT >= 28) {
            val sender = Person.Builder().setName(appName).build()
            val style = Notification.MessagingStyle(sender)
                .setConversationTitle(appName)
                .addMessage(messageText, nowMs, sender)
            builder.setStyle(style)

            val readAction = Notification.Action.Builder(
                null,
                c.getString(R.string.car_action_mark_read),
                readPi,
            )
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .addExtras(noUiExtras)
                .build()

            val replyAction = Notification.Action.Builder(
                null,
                c.getString(R.string.car_action_reply),
                replyPi,
            )
                .addRemoteInput(remoteInput)
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                .addExtras(noUiExtras)
                .build()

            builder.addAction(readAction).addAction(replyAction)
        } else {
            @Suppress("DEPRECATION")
            val style = Notification.MessagingStyle(appName)
                .setConversationTitle(appName)
                .addMessage(messageText, nowMs, appName)
            builder.setStyle(style)
            builder.addAction(
                Notification.Action.Builder(null, c.getString(R.string.car_action_mark_read), readPi)
                    .addExtras(noUiExtras)
                    .build()
            )
            builder.addAction(
                Notification.Action.Builder(null, c.getString(R.string.car_action_reply), replyPi)
                    .addRemoteInput(remoteInput)
                    .addExtras(noUiExtras)
                    .build()
            )
        }

        return builder.build()
    }

    fun postAlert(
        ctx: Context,
        prayer: Int,
        notifId: Int = AlarmReceiver.notificationId(prayer),
        timeoutMs: Long = AlarmReceiver.alertTimeoutMs(ctx, prayer),
        soundKey: String = Prefs(ctx).shortSound,
    ): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching {
            val notif = buildAlertNotification(ctx, prayer, notifId, timeoutMs, soundKey)
            nm.notify(notifId, notif)
            true
        }.getOrDefault(false)
    }
}

/** Handles Android Auto mark-as-read and reply actions cleanly without opening the UI. */
class CarAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != CarNotifications.ACTION_MARK_READ && action != CarNotifications.ACTION_REPLY) return
        val notifId = intent.getIntExtra(CarNotifications.EXTRA_NOTIF_ID, -1)
        if (notifId >= 0) {
            context.getSystemService(NotificationManager::class.java)?.cancel(notifId)
        }
    }
}
