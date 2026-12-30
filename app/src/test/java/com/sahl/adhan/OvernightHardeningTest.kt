package com.sahl.adhan

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OvernightHardeningTest {

    @Test
    fun haversineKm_handlesAntipodesAndIdenticalPointsWithoutNaN() {
        val same = PrayerCalc.km(25.2854, 51.5310, 25.2854, 51.5310)
        assertEquals(0.0, same, 1e-9)

        val antipode = PrayerCalc.km(0.0, 0.0, 0.0, 180.0)
        assertTrue("Antipode distance must be finite", antipode.isFinite())
        assertEquals(Math.PI * 6371.0, antipode, 1.0)

        val poles = PrayerCalc.km(90.0, 0.0, -90.0, 123.456)
        assertTrue("Pole-to-pole distance must be finite", poles.isFinite())
        assertEquals(Math.PI * 6371.0, poles, 1.0)
    }

    @Test
    fun qiblaBearingAndDistance_areAccurateAndFinite() {
        // Exact Kaaba coordinates should never produce NaN
        val atKaabaBearing = PrayerCalc.qiblaBearing(21.422487, 39.826206)
        assertTrue(atKaabaBearing.isFinite())
        assertEquals(0.0, PrayerCalc.qiblaDistanceKm(21.422487, 39.826206), 1e-6)

        // Doha is roughly West-Southwest of Makkah? No, Makkah is WSW of Doha (~252°)
        val dohaBearing = PrayerCalc.qiblaBearing(25.2854, 51.5310)
        assertTrue("Doha bearing should be ~252°, got $dohaBearing", dohaBearing in 248.0..256.0)
        assertTrue(PrayerCalc.qiblaDistanceKm(25.2854, 51.5310) in 1200.0..1350.0)

        // London is roughly Southeast toward Makkah (~119°)
        val londonBearing = PrayerCalc.qiblaBearing(51.5074, -0.1278)
        assertTrue("London bearing should be ~119°, got $londonBearing", londonBearing in 115.0..123.0)

        // New York is Northeast (~58°)
        val nycBearing = PrayerCalc.qiblaBearing(40.7128, -74.0060)
        assertTrue("New York bearing should be ~58°, got $nycBearing", nycBearing in 54.0..62.0)
    }

    @Test
    fun allCalculationMethods_produceOrderedFiniteRoundedTimes() {
        val doha = PrayerCalc.cities.first { it.en == "Doha" }
        val dates = listOf(
            LocalDate.of(2026, 1, 15),
            LocalDate.of(2026, 3, 21),
            LocalDate.of(2026, 6, 21),
            LocalDate.of(2026, 12, 21),
        )
        val zeroAdj = IntArray(5)

        for (method in PrayerCalc.methods) {
            for (date in dates) {
                val times = PrayerCalc.compute(date, doha, method, hanafi = false, adj = zeroAdj)
                assertEquals("${method.name} $date size", 6, times.size)
                for (i in times.indices) {
                    assertEquals("${method.name} $date[$i] sec", 0, times[i].second)
                    assertEquals("${method.name} $date[$i] nano", 0, times[i].nano)
                    if (i > 0) {
                        assertTrue(
                            "${method.name} $date[$i] must be after [${i - 1}]",
                            times[i].isAfter(times[i - 1]),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun sunnahTimes_satisfyOrderingInvariants() {
        val doha = PrayerCalc.cities.first { it.en == "Doha" }
        val date = LocalDate.of(2026, 5, 10)
        val method = PrayerCalc.methods[0]
        val today = PrayerCalc.compute(date, doha, method, false, IntArray(5))
        val tomorrowFajr = PrayerCalc.compute(date.plusDays(1), doha, method, false, IntArray(5))[0]

        val st = PrayerCalc.sunnahTimes(today, tomorrowFajr, imsakBeforeFajrMin = 10)
        assertEquals(10L, Duration.between(st.imsak, today[0]).toMinutes())
        assertTrue(st.duhaStart.isAfter(today[1]))
        assertTrue(st.duhaEnd.isBefore(today[2]))
        assertTrue(st.duhaEnd.isAfter(st.duhaStart))
        assertTrue(st.midnight.isAfter(today[4]))
        assertTrue(st.lastThird.isAfter(st.midnight))
        assertTrue(st.lastThird.isBefore(tomorrowFajr))
    }

    @Test
    fun pickNextTahajjud_doesNotSkipTonightAfterMidnight() {
        val zone = ZoneId.of("Asia/Qatar")
        val yLastThird = ZonedDateTime.of(2026, 5, 10, 2, 15, 0, 0, zone)
        val tLastThird = ZonedDateTime.of(2026, 5, 11, 2, 14, 0, 0, zone)
        val tmLastThird = ZonedDateTime.of(2026, 5, 12, 2, 13, 0, 0, zone)

        // At 00:30 AM, yesterday's night's last third (02:15 AM today) is STILL upcoming
        val afterMidnight = ZonedDateTime.of(2026, 5, 10, 0, 30, 0, 0, zone)
        assertEquals(yLastThird, Scheduler.pickNextTahajjud(afterMidnight, yLastThird, tLastThird, tmLastThird))

        // At 03:00 AM (after today's 02:15 AM), next is tomorrow's 02:14 AM
        val afterLastThird = ZonedDateTime.of(2026, 5, 10, 3, 0, 0, 0, zone)
        assertEquals(tLastThird, Scheduler.pickNextTahajjud(afterLastThird, yLastThird, tLastThird, tmLastThird))

        // At 22:00 PM, next is tomorrow's 02:14 AM
        val lateEvening = ZonedDateTime.of(2026, 5, 10, 22, 0, 0, 0, zone)
        assertEquals(tLastThird, Scheduler.pickNextTahajjud(lateEvening, yLastThird, tLastThird, tmLastThird))

        // Past all candidates -> falls back to tomorrowLastThird
        val farFuture = ZonedDateTime.of(2026, 5, 12, 5, 0, 0, 0, zone)
        assertEquals(tmLastThird, Scheduler.pickNextTahajjud(farFuture, yLastThird, tLastThird, tmLastThird))
    }

    @Test
    fun searchOfflineCities_supportsEnglishArabicAndDeduplication() {
        assertTrue(PrayerCalc.searchOfflineCities("   ").isEmpty())

        val dohaEn = PrayerCalc.searchOfflineCities("doha")
        assertTrue(dohaEn.any { it.en == "Doha" })

        val dohaAr = PrayerCalc.searchOfflineCities("الدوحة")
        assertTrue(dohaAr.any { it.en == "Doha" })

        val london = PrayerCalc.searchOfflineCities("  London ")
        assertEquals(1, london.count { it.en.equals("London", ignoreCase = true) })
    }

    @Test
    fun prefsZone_fallsBackSafelyOnInvalidTimezoneId() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.setCustom("Test", 25.0, 51.0, "Invalid/Zone_Id")
        assertEquals(ZoneId.systemDefault(), prefs.zone)
    }

    @Test
    fun prayerQuietMode_reconcileRestoresExpiredAndReschedulesActive() {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(NotificationManager::class.java)
        val shadowNm = shadowOf(nm)
        shadowNm.setNotificationPolicyAccessGranted(true)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)

        val p = app.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        val now = 1_700_000_000_000L

        // Case 1: active window already expired (e.g., phone rebooted after prayer ended)
        p.edit()
            .putBoolean("dnd_active", true)
            .putInt("dnd_prev_filter", NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            .putLong("dnd_end_ms", now - 60_000L)
            .apply()
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)

        PrayerQuietMode.reconcile(app, nowMs = now)
        assertFalse(p.getBoolean("dnd_active", true))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)

        // Case 2: active window still in progress -> stays active and reschedules DND_END alarm
        val endMs = now + 15 * 60_000L
        p.edit()
            .putBoolean("dnd_active", true)
            .putInt("dnd_prev_filter", NotificationManager.INTERRUPTION_FILTER_ALL)
            .putLong("dnd_end_ms", endMs)
            .apply()
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)

        PrayerQuietMode.reconcile(app, nowMs = now)
        assertTrue(p.getBoolean("dnd_active", false))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALARMS, nm.currentInterruptionFilter)
        val am = app.getSystemService(AlarmManager::class.java)
        val scheduled = shadowOf(am).scheduledAlarms
        assertTrue("DND_END alarm should be rescheduled", scheduled.any { it.triggerAtMs == endMs })
    }
}
