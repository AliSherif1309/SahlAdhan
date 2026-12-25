package com.sahl.adhan

import android.app.Notification
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.res.Configuration
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CarNotificationsTest {

    @Test
    fun carUiModeAndConnectionStateHelpers() {
        assertTrue(CarConnectionDetector.isCarUiMode(Configuration.UI_MODE_TYPE_CAR))
        assertFalse(CarConnectionDetector.isCarUiMode(Configuration.UI_MODE_TYPE_NORMAL))
        assertFalse(CarConnectionDetector.isCarUiMode(Configuration.UI_MODE_TYPE_DESK))

        assertFalse(CarConnectionDetector.isConnectedState(null))
        assertFalse(CarConnectionDetector.isConnectedState(0))
        assertTrue(CarConnectionDetector.isConnectedState(1))
        assertTrue(CarConnectionDetector.isConnectedState(2))
    }

    @Test
    fun carConnectionDetectorFallsBackToFalseWhenProviderMissingOrThrows() {
        val ctx = RuntimeEnvironment.getApplication()
        assertFalse(CarConnectionDetector.isCarConnected(ctx))

        // Register a failing provider to verify safe try/catch fallback
        val failingProvider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor? {
                throw SecurityException("simulated failure")
            }
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
            "androidx.car.app.connection",
            failingProvider,
        )
        assertNull(CarConnectionDetector.queryCarConnectionState(ctx))
        assertFalse(CarConnectionDetector.isCarConnected(ctx))

        // Register a connected provider reporting state 2 (projection)
        val connectedProvider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor = MatrixCursor(arrayOf(CarConnectionDetector.CAR_CONNECTION_STATE_COLUMN)).apply {
                addRow(arrayOf(2))
            }
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
            "androidx.car.app.connection",
            connectedProvider,
        )
        assertEquals(2, CarConnectionDetector.queryCarConnectionState(ctx))
        assertTrue(CarConnectionDetector.isCarConnected(ctx))
    }

    @Test
    fun toggleGatingAndEligibilityRules() {
        assertFalse(CarNotifications.shouldUseCarMessagingStyle(toggleEnabled = false, carConnected = false))
        assertFalse(CarNotifications.shouldUseCarMessagingStyle(toggleEnabled = false, carConnected = true))
        assertFalse(CarNotifications.shouldUseCarMessagingStyle(toggleEnabled = false, carConnected = false, forceCar = true))
        assertFalse(CarNotifications.shouldUseCarMessagingStyle(toggleEnabled = true, carConnected = false, forceCar = false))
        assertTrue(CarNotifications.shouldUseCarMessagingStyle(toggleEnabled = true, carConnected = true, forceCar = false))
        assertTrue(CarNotifications.shouldUseCarMessagingStyle(toggleEnabled = true, carConnected = false, forceCar = true))

        // Eligible: prayers 0..6, pre-adhan 20..24, test prayer -1, test pre-adhan -3
        assertTrue(CarNotifications.isEligibleAlertPrayer(0))
        assertTrue(CarNotifications.isEligibleAlertPrayer(4))
        assertTrue(CarNotifications.isEligibleAlertPrayer(5))
        assertTrue(CarNotifications.isEligibleAlertPrayer(6))
        assertTrue(CarNotifications.isEligibleAlertPrayer(20))
        assertTrue(CarNotifications.isEligibleAlertPrayer(24))
        assertTrue(CarNotifications.isEligibleAlertPrayer(-1))
        assertTrue(CarNotifications.isEligibleAlertPrayer(-3))

        // Not eligible: iqama 10..14 and test iqama -2
        assertFalse(CarNotifications.isEligibleAlertPrayer(10))
        assertFalse(CarNotifications.isEligibleAlertPrayer(14))
        assertFalse(CarNotifications.isEligibleAlertPrayer(-2))
    }

    @Test
    fun alertMessageFormattingRespectsNumeralStyle() {
        assertEquals(
            "حان الآن وقت صلاة العصر — ١٤:٣٢",
            CarNotifications.formatAlertMessage("حان الآن وقت صلاة العصر", "14:32", useArabicNumerals = true),
        )
        assertEquals(
            "Time for Asr prayer — 14:32",
            CarNotifications.formatAlertMessage("Time for Asr prayer", "14:32", useArabicNumerals = false),
        )
        assertEquals(
            "Time for Asr prayer",
            CarNotifications.formatAlertMessage("Time for Asr prayer", null, useArabicNumerals = false),
        )
    }

    @Test
    fun defaultPrefIsEnabledAndTestAlertGatedByToggle() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = Prefs(ctx)
        assertTrue(prefs.androidAutoAlerts)

        prefs.androidAutoAlerts = false
        assertFalse(AlarmReceiver.postCarTestAlert(ctx))

        prefs.androidAutoAlerts = true
        assertTrue(AlarmReceiver.postCarTestAlert(ctx))
    }

    @Test
    fun messagingStyleNotificationHasRequiredCarHunActionsAndReceiverCancels() {
        val ctx = RuntimeEnvironment.getApplication()
        val notifId = AlarmReceiver.notificationId(2)
        val notif = CarNotifications.buildAlertNotification(
            ctx = ctx,
            prayer = 2,
            notifId = notifId,
        )

        assertEquals(Notification.CATEGORY_MESSAGE, notif.category)
        assertEquals(R.drawable.ic_sahl_notif, notif.smallIcon.resId)
        assertEquals(CarNotifications.CHANNEL_ID, notif.channelId)
        assertNotNull(notif.actions)
        assertEquals(2, notif.actions.size)

        val readAction = notif.actions[0]
        val replyAction = notif.actions[1]
        assertEquals(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ, readAction.semanticAction)
        assertEquals(Notification.Action.SEMANTIC_ACTION_REPLY, replyAction.semanticAction)
        assertFalse(readAction.extras.getBoolean(CarNotifications.EXTRA_SHOWS_USER_INTERFACE, true))
        assertFalse(replyAction.extras.getBoolean(CarNotifications.EXTRA_SHOWS_USER_INTERFACE, true))
        assertNotNull(replyAction.remoteInputs)
        assertEquals(1, replyAction.remoteInputs.size)

        // Post and verify CarAlertReceiver cancels cleanly on both actions
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val shadowNm = shadowOf(nm)
        nm.notify(notifId, notif)
        assertNotNull(shadowNm.getNotification(notifId))

        CarAlertReceiver().onReceive(
            ctx,
            Intent(ctx, CarAlertReceiver::class.java)
                .setAction(CarNotifications.ACTION_MARK_READ)
                .putExtra(CarNotifications.EXTRA_NOTIF_ID, notifId),
        )
        assertNull(shadowNm.getNotification(notifId))

        nm.notify(notifId, notif)
        assertNotNull(shadowNm.getNotification(notifId))
        CarAlertReceiver().onReceive(
            ctx,
            Intent(ctx, CarAlertReceiver::class.java)
                .setAction(CarNotifications.ACTION_REPLY)
                .putExtra(CarNotifications.EXTRA_NOTIF_ID, notifId),
        )
        assertNull(shadowNm.getNotification(notifId))
    }
}
