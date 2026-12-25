package com.sahl.adhan

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class SahlPrayerStateCalculationTest {
    private val zone: ZoneId = ZoneId.of("Asia/Qatar")

    private fun scheduleFor(date: LocalDate): List<ZonedDateTime> = listOf(
        ZonedDateTime.of(date, LocalTime.of(4, 30), zone),  // 0: FAJR
        ZonedDateTime.of(date, LocalTime.of(5, 50), zone),  // 1: SUNRISE
        ZonedDateTime.of(date, LocalTime.of(11, 45), zone), // 2: DHUHR
        ZonedDateTime.of(date, LocalTime.of(15, 10), zone), // 3: ASR
        ZonedDateTime.of(date, LocalTime.of(17, 40), zone), // 4: MAGHRIB
        ZonedDateTime.of(date, LocalTime.of(19, 10), zone), // 5: ISHA
    )

    private fun computeAt(now: ZonedDateTime, gentle: Boolean = true): SahlPrayerState {
        val d = now.toLocalDate()
        return SahlPrayerState.compute(
            now = now,
            yesterdayTimes = scheduleFor(d.minusDays(1)),
            todayTimes = scheduleFor(d),
            tomorrowTimes = scheduleFor(d.plusDays(1)),
            gentleRemembranceEnabled = gentle,
        )
    }

    @Test
    fun inPrayerWindowIsOneInsideFard20MinAndZeroOutsideAndForSunrise() {
        val wednesday = LocalDate.of(2026, 12, 23) // Wednesday
        val times = scheduleFor(wednesday)

        // All 5 fard prayers: index 0 (Fajr), 2 (Dhuhr), 3 (Asr), 4 (Maghrib), 5 (Isha)
        for (slotIdx in listOf(0, 2, 3, 4, 5)) {
            val adhan = times[slotIdx]
            assertEquals("1s before slot $slotIdx", 0, computeAt(adhan.minusSeconds(1)).inPrayerWindow)
            assertEquals("1ms before slot $slotIdx", 0, computeAt(adhan.minusNanos(1_000_000)).inPrayerWindow)
            assertEquals("At exact adhan of slot $slotIdx", 1, computeAt(adhan).inPrayerWindow)
            assertEquals("+10 min after slot $slotIdx", 1, computeAt(adhan.plusMinutes(10)).inPrayerWindow)
            assertEquals("At exact +20 min of slot $slotIdx", 1, computeAt(adhan.plusMinutes(20)).inPrayerWindow)
            assertEquals("+20 min + 1 ms after slot $slotIdx", 0, computeAt(adhan.plusMinutes(20).plusNanos(1_000_000)).inPrayerWindow)
            assertEquals("+21 min after slot $slotIdx", 0, computeAt(adhan.plusMinutes(21)).inPrayerWindow)
        }

        // SUNRISE (index 1) must NEVER open in_prayer_window
        val sunrise = times[1]
        assertEquals("At Sunrise", 0, computeAt(sunrise).inPrayerWindow)
        assertEquals("Sunrise + 5 min", 0, computeAt(sunrise.plusMinutes(5)).inPrayerWindow)
        assertEquals("Sunrise + 20 min", 0, computeAt(sunrise.plusMinutes(20)).inPrayerWindow)
        assertEquals(SahlPrayerStateContract.PRAYER_SUNRISE, computeAt(sunrise.plusMinutes(5)).currentPrayerName)
        assertEquals(SahlPrayerStateContract.PRAYER_DHUHR, computeAt(sunrise.plusMinutes(5)).nextPrayerName)
    }

    @Test
    fun inPrayerWindowSurvivesMidnightCrossingIsha() {
        val d = LocalDate.of(2026, 6, 21)
        val yesterday = listOf(
            ZonedDateTime.of(d.minusDays(1), LocalTime.of(3, 30), zone),
            ZonedDateTime.of(d.minusDays(1), LocalTime.of(5, 0), zone),
            ZonedDateTime.of(d.minusDays(1), LocalTime.of(13, 0), zone),
            ZonedDateTime.of(d.minusDays(1), LocalTime.of(17, 0), zone),
            ZonedDateTime.of(d.minusDays(1), LocalTime.of(22, 25), zone),
            ZonedDateTime.of(d, LocalTime.of(0, 5), zone), // Isha after midnight
        )
        val today = scheduleFor(d)
        val tomorrow = scheduleFor(d.plusDays(1))

        val at0010 = SahlPrayerState.compute(
            now = ZonedDateTime.of(d, LocalTime.of(0, 10), zone),
            yesterdayTimes = yesterday,
            todayTimes = today,
            tomorrowTimes = tomorrow,
            gentleRemembranceEnabled = true,
        )
        assertEquals(SahlPrayerStateContract.PRAYER_ISHA, at0010.currentPrayerName)
        assertEquals(1, at0010.inPrayerWindow)
        assertEquals(SahlPrayerStateContract.PERIOD_NIGHT, at0010.timeOfDayPeriod)

        val at0026 = SahlPrayerState.compute(
            now = ZonedDateTime.of(d, LocalTime.of(0, 26), zone),
            yesterdayTimes = yesterday,
            todayTimes = today,
            tomorrowTimes = tomorrow,
            gentleRemembranceEnabled = true,
        )
        assertEquals(0, at0026.inPrayerWindow)
    }

    @Test
    fun timeOfDayPeriodAndSlotProgressionCoverFullDay() {
        val d = LocalDate.of(2026, 12, 23)
        val times = scheduleFor(d)
        val tomorrowFajr = scheduleFor(d.plusDays(1))[0]

        // Before Fajr -> NIGHT (ISHA -> FAJR)
        val beforeFajr = computeAt(times[0].minusSeconds(1))
        assertEquals(SahlPrayerStateContract.PERIOD_NIGHT, beforeFajr.timeOfDayPeriod)
        assertEquals(SahlPrayerStateContract.PRAYER_ISHA, beforeFajr.currentPrayerName)
        assertEquals(SahlPrayerStateContract.PRAYER_FAJR, beforeFajr.nextPrayerName)
        assertEquals(times[0].toInstant().toEpochMilli(), beforeFajr.nextPrayerEpochMs)

        // Fajr..Sunrise -> MORNING (FAJR -> SUNRISE)
        val atFajr = computeAt(times[0])
        assertEquals(SahlPrayerStateContract.PERIOD_MORNING, atFajr.timeOfDayPeriod)
        assertEquals(SahlPrayerStateContract.PRAYER_FAJR, atFajr.currentPrayerName)
        assertEquals(SahlPrayerStateContract.PRAYER_SUNRISE, atFajr.nextPrayerName)
        assertEquals(times[1].toInstant().toEpochMilli(), atFajr.nextPrayerEpochMs)

        // Sunrise..Dhuhr -> MORNING (SUNRISE -> DHUHR)
        val atSunrise = computeAt(times[1])
        assertEquals(SahlPrayerStateContract.PERIOD_MORNING, atSunrise.timeOfDayPeriod)
        assertEquals(SahlPrayerStateContract.PRAYER_SUNRISE, atSunrise.currentPrayerName)
        assertEquals(SahlPrayerStateContract.PRAYER_DHUHR, atSunrise.nextPrayerName)
        assertEquals(SahlPrayerStateContract.PERIOD_MORNING, computeAt(times[2].minusSeconds(1)).timeOfDayPeriod)

        // Dhuhr..Asr -> AFTERNOON (DHUHR -> ASR)
        val atDhuhr = computeAt(times[2])
        assertEquals(SahlPrayerStateContract.PERIOD_AFTERNOON, atDhuhr.timeOfDayPeriod)
        assertEquals(SahlPrayerStateContract.PRAYER_DHUHR, atDhuhr.currentPrayerName)
        assertEquals(SahlPrayerStateContract.PRAYER_ASR, atDhuhr.nextPrayerName)
        assertEquals(SahlPrayerStateContract.PERIOD_AFTERNOON, computeAt(times[3].minusSeconds(1)).timeOfDayPeriod)

        // Asr..Maghrib -> EVENING (ASR -> MAGHRIB)
        val atAsr = computeAt(times[3])
        assertEquals(SahlPrayerStateContract.PERIOD_EVENING, atAsr.timeOfDayPeriod)
        assertEquals(SahlPrayerStateContract.PRAYER_ASR, atAsr.currentPrayerName)
        assertEquals(SahlPrayerStateContract.PRAYER_MAGHRIB, atAsr.nextPrayerName)
        assertEquals(SahlPrayerStateContract.PERIOD_EVENING, computeAt(times[4].minusSeconds(1)).timeOfDayPeriod)

        // Maghrib..Isha -> NIGHT (MAGHRIB -> ISHA)
        val atMaghrib = computeAt(times[4])
        assertEquals(SahlPrayerStateContract.PERIOD_NIGHT, atMaghrib.timeOfDayPeriod)
        assertEquals(SahlPrayerStateContract.PRAYER_MAGHRIB, atMaghrib.currentPrayerName)
        assertEquals(SahlPrayerStateContract.PRAYER_ISHA, atMaghrib.nextPrayerName)

        // Isha..next Fajr -> NIGHT (ISHA -> tomorrow FAJR)
        val atIsha = computeAt(times[5])
        assertEquals(SahlPrayerStateContract.PERIOD_NIGHT, atIsha.timeOfDayPeriod)
        assertEquals(SahlPrayerStateContract.PRAYER_ISHA, atIsha.currentPrayerName)
        assertEquals(SahlPrayerStateContract.PRAYER_FAJR, atIsha.nextPrayerName)
        assertEquals(tomorrowFajr.toInstant().toEpochMilli(), atIsha.nextPrayerEpochMs)
    }

    @Test
    fun isFridayRunsFromThursdayMaghribThroughFridayBeforeMaghrib() {
        val wednesday = LocalDate.of(2026, 12, 23)
        val thursday = LocalDate.of(2026, 12, 24)
        val friday = LocalDate.of(2026, 12, 25)
        val saturday = LocalDate.of(2026, 12, 26)
        assertEquals(DayOfWeek.THURSDAY, thursday.dayOfWeek)
        assertEquals(DayOfWeek.FRIDAY, friday.dayOfWeek)

        val thuMaghrib = scheduleFor(thursday)[4]
        val friMaghrib = scheduleFor(friday)[4]

        assertEquals(0, computeAt(ZonedDateTime.of(wednesday, LocalTime.of(20, 0), zone)).isFriday)
        assertEquals(0, computeAt(ZonedDateTime.of(thursday, LocalTime.of(12, 0), zone)).isFriday)
        assertEquals(0, computeAt(thuMaghrib.minusSeconds(1)).isFriday)

        assertEquals(1, computeAt(thuMaghrib).isFriday)
        assertEquals(1, computeAt(thuMaghrib.plusMinutes(1)).isFriday)
        assertEquals(1, computeAt(ZonedDateTime.of(thursday, LocalTime.of(23, 59, 59), zone)).isFriday)
        assertEquals(1, computeAt(ZonedDateTime.of(friday, LocalTime.of(0, 0), zone)).isFriday)
        assertEquals(1, computeAt(ZonedDateTime.of(friday, LocalTime.of(12, 0), zone)).isFriday)
        assertEquals(1, computeAt(friMaghrib.minusSeconds(1)).isFriday)

        assertEquals(0, computeAt(friMaghrib).isFriday)
        assertEquals(0, computeAt(friMaghrib.plusMinutes(1)).isFriday)
        assertEquals(0, computeAt(ZonedDateTime.of(saturday, LocalTime.of(10, 0), zone)).isFriday)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SahlPrayerStateProviderTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @After
    fun tearDown() {
        SahlPrayerStateProvider.nowProvider = null
    }

    @Test
    fun queryPrayerStateReflectsGentleRemembranceToggleAndSchema() {
        val prefs = Prefs(app).apply { officialSync = false }
        val friday = LocalDate.of(2026, 12, 25)
        val fridayTimes = prefs.times(friday)
        val fixedNow = fridayTimes[2].plusMinutes(5) // Friday 5 min after Dhuhr/Jumuah
        SahlPrayerStateProvider.nowProvider = { fixedNow }

        val provider = Robolectric.setupContentProvider(
            SahlPrayerStateProvider::class.java,
            SahlPrayerStateContract.AUTHORITY,
        )

        // Default ON -> gentle_remembrance_enabled == 1
        assertTrue(prefs.gentleRemembranceEnabled)
        provider.query(SahlPrayerStateContract.CONTENT_URI, null, null, null, null).use { cursor ->
            assertNotNull(cursor)
            cursor!!
            assertArrayEquals(SahlPrayerStateContract.COLUMNS, cursor.columnNames)
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(SahlPrayerStateContract.PRAYER_ASR, cursor.getString(cursor.getColumnIndexOrThrow(SahlPrayerStateContract.COL_NEXT_PRAYER_NAME)))
            assertEquals(fridayTimes[3].toInstant().toEpochMilli(), cursor.getLong(cursor.getColumnIndexOrThrow(SahlPrayerStateContract.COL_NEXT_PRAYER_EPOCH_MS)))
            assertEquals(SahlPrayerStateContract.PRAYER_DHUHR, cursor.getString(cursor.getColumnIndexOrThrow(SahlPrayerStateContract.COL_CURRENT_PRAYER_NAME)))
            assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow(SahlPrayerStateContract.COL_IN_PRAYER_WINDOW)))
            assertEquals(SahlPrayerStateContract.PERIOD_AFTERNOON, cursor.getString(cursor.getColumnIndexOrThrow(SahlPrayerStateContract.COL_TIME_OF_DAY_PERIOD)))
            assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow(SahlPrayerStateContract.COL_IS_FRIDAY)))
            assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow(SahlPrayerStateContract.COL_GENTLE_REMEMBRANCE_ENABLED)))
            assertEquals(fixedNow.toInstant().toEpochMilli(), cursor.getLong(cursor.getColumnIndexOrThrow(SahlPrayerStateContract.COL_UPDATED_AT_MS)))
        }

        // Toggle OFF -> gentle_remembrance_enabled == 0
        prefs.gentleRemembranceEnabled = false
        val subset = arrayOf(
            SahlPrayerStateContract.COL_GENTLE_REMEMBRANCE_ENABLED,
            SahlPrayerStateContract.COL_IN_PRAYER_WINDOW,
        )
        provider.query(SahlPrayerStateContract.CONTENT_URI, subset, null, null, null).use { cursor ->
            assertNotNull(cursor)
            cursor!!
            assertArrayEquals(subset, cursor.columnNames)
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
            assertEquals(1, cursor.getInt(1))
        }

        // Toggle back ON -> gentle_remembrance_enabled == 1
        prefs.gentleRemembranceEnabled = true
        provider.query(SahlPrayerStateContract.CONTENT_URI, subset, null, null, null).use { cursor ->
            assertNotNull(cursor)
            cursor!!
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun legacyPrayersAndLocationEndpointsRemainAvailableAndUnknownReturnsNull() {
        val provider = Robolectric.setupContentProvider(
            SahlPrayerStateProvider::class.java,
            SahlPrayerStateContract.AUTHORITY,
        )

        provider.query(Uri.parse("content://com.sahl.adhan.union/prayers"), null, null, null, null).use { c ->
            assertNotNull(c)
            assertEquals(10, c!!.count) // 5 today + 5 tomorrow
        }
        provider.query(Uri.parse("content://com.sahl.adhan.union/location"), null, null, null, null).use { c ->
            assertNotNull(c)
            assertEquals(1, c!!.count)
        }
        assertNull(provider.query(Uri.parse("content://com.sahl.adhan.union/unknown"), null, null, null, null))
    }

    @Test
    fun notifyStateChangedNotifiesObserverAndSendsSignatureGatedBroadcast() {
        var observerCalls = 0
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                observerCalls++
            }
        }
        val recordedBroadcasts = mutableListOf<Pair<Intent, String?>>()
        val spyContext = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun sendBroadcast(intent: Intent, receiverPermission: String?) {
                recordedBroadcasts.add(intent to receiverPermission)
                super.sendBroadcast(intent, receiverPermission)
            }
        }
        app.contentResolver.registerContentObserver(SahlPrayerStateContract.CONTENT_URI, false, observer)
        try {
            SahlPrayerStateProvider.notifyStateChanged(spyContext)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, observerCalls)

            assertEquals(1, recordedBroadcasts.size)
            assertEquals(SahlPrayerStateContract.ACTION_PRAYER_STATE_CHANGED, recordedBroadcasts[0].first.action)
            assertEquals(SahlPrayerStateContract.PERMISSION_UNION_READ, recordedBroadcasts[0].second)
        } finally {
            app.contentResolver.unregisterContentObserver(observer)
        }
    }

    @Test
    fun manifestDeclaresSignaturePermissionAndExportedProvider() {
        val pm = app.packageManager
        val permInfo = pm.getPermissionInfo(SahlPrayerStateContract.PERMISSION_UNION_READ, 0)
        assertEquals(PermissionInfo.PROTECTION_SIGNATURE, permInfo.protection)

        val providerInfo = pm.resolveContentProvider(SahlPrayerStateContract.AUTHORITY, PackageManager.GET_META_DATA)
        assertNotNull(providerInfo)
        providerInfo!!
        assertEquals(SahlPrayerStateProvider::class.java.name, providerInfo.name)
        assertTrue(providerInfo.exported)
        assertEquals(SahlPrayerStateContract.PERMISSION_UNION_READ, providerInfo.readPermission)

        val pathPerms = providerInfo.pathPermissions?.associate { it.path to it.readPermission }.orEmpty()
        assertEquals(SahlCore.UNION, pathPerms["/prayers"])
        assertEquals(SahlCore.UNION, pathPerms["/location"])
    }

    private fun findToggleRowByText(view: View, needle: String): SahlUi.SahlToggleRow? {
        if (view is SahlUi.SahlToggleRow) {
            if (containsText(view, needle)) return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findToggleRowByText(view.getChildAt(i), needle)?.let { return it }
            }
        }
        return null
    }

    private fun containsText(view: View, needle: String): Boolean {
        if (view is TextView && view.text?.toString() == needle) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsText(view.getChildAt(i), needle)) return true
            }
        }
        return false
    }

    @Test
    @Config(qualifiers = "en-night")
    fun settingsToggleUpdatesPreferenceAndEmitsStateBroadcastInEnglish() {
        Prefs(app).lang = "en"
        val controller = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        val root = controller.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LinearLayout
        val navBar = root.getChildAt(1) as LinearLayout
        navBar.getChildAt(3).performClick() // Settings tab

        val scroll = root.getChildAt(0) as ScrollView
        val title = controller.get().getString(R.string.gentle_remembrance_title)
        val subtitle = controller.get().getString(R.string.gentle_remembrance_subtitle)
        assertTrue("Settings should render subtitle", containsText(scroll, subtitle))

        val row = findToggleRowByText(scroll, title)
        assertNotNull("Settings should contain Gentle Remembrance toggle row", row)
        assertTrue(row!!.isChecked)
        assertTrue(Prefs(app).gentleRemembranceEnabled)

        row.performClick()
        assertFalse(row.isChecked)
        assertFalse(Prefs(app).gentleRemembranceEnabled)

        val broadcasts = shadowOf(app).broadcastIntents.filter { it.action == SahlPrayerStateContract.ACTION_PRAYER_STATE_CHANGED }
        assertTrue("Toggling Gentle Remembrance should broadcast PRAYER_STATE_CHANGED", broadcasts.isNotEmpty())
        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "ar-night")
    fun settingsToggleRendersArabicStringsInRtl() {
        Prefs(app).lang = "ar"
        val controller = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        val root = controller.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LinearLayout
        val navBar = root.getChildAt(1) as LinearLayout
        navBar.getChildAt(3).performClick() // Settings tab

        val scroll = root.getChildAt(0) as ScrollView
        assertTrue(containsText(scroll, "التذكير اللطيف (سهل يونيون)"))
        assertTrue(containsText(scroll, "مشاركة أوقات الصلاة والفترات الهادئة محلياً مع تطبيقات سهل"))
        controller.pause().stop().destroy()
    }
}
