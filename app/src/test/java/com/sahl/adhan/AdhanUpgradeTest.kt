package com.sahl.adhan

import android.app.AlarmManager
import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdhanUpgradeTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test
    fun qiblaBearingAndDistanceMatchKnownCities() {
        fun assertNear(expected: Double, actual: Double, tol: Double, label: String) {
            assertTrue("$label expected $expected±$tol, got $actual", abs(expected - actual) <= tol)
        }
        // Doha -> ~252.5° WSW, ~1269 km
        assertNear(252.5, PrayerCalc.qiblaBearing(25.2854, 51.5310), 2.0, "Doha bearing")
        assertNear(1269.0, PrayerCalc.qiblaDistanceKm(25.2854, 51.5310), 10.0, "Doha distance")
        // Cairo -> ~136° SE
        assertNear(136.0, PrayerCalc.qiblaBearing(30.0444, 31.2357), 2.0, "Cairo bearing")
        // London -> ~119° ESE
        assertNear(119.0, PrayerCalc.qiblaBearing(51.5074, -0.1278), 2.0, "London bearing")
        // New York -> ~58.5° ENE
        assertNear(58.5, PrayerCalc.qiblaBearing(40.7128, -74.0060), 2.0, "New York bearing")
        // Tokyo -> ~293° WNW
        assertNear(293.0, PrayerCalc.qiblaBearing(35.6762, 139.6503), 2.0, "Tokyo bearing")
        // Makkah -> ~0 km
        assertTrue(PrayerCalc.qiblaDistanceKm(21.4225, 39.8262) < 1.0)
    }

    @Test
    fun offlineCitySearchMatchesArabicAndEnglish() {
        assertTrue(PrayerCalc.searchOfflineCities("لوسيل").any { it.en == "Lusail" })
        assertTrue(PrayerCalc.searchOfflineCities("london").any { it.en == "London" && it.tz == "Europe/London" })
        assertTrue(PrayerCalc.searchOfflineCities("jeddah").any { it.en == "Jeddah" && it.country == "SA" })
        assertTrue(PrayerCalc.searchOfflineCities("إسطنبول").any { it.en == "Istanbul" })
        assertTrue(PrayerCalc.searchOfflineCities("   ").isEmpty())
    }

    @Test
    fun prayerTrackerLogsCountsAndCalculatesStreaks() {
        val today = LocalDate.of(2026, 12, 26)
        assertEquals(0, PrayerTracker.count(ctx, today))
        assertEquals(0, PrayerTracker.streak(ctx, today))

        // Complete 2 prior days (yesterday and day before)
        for (offset in 1L..2L) {
            val d = today.minusDays(offset)
            for (p in 0..4) PrayerTracker.setPrayed(ctx, d, p, true)
            assertEquals(5, PrayerTracker.count(ctx, d))
        }
        // Today in progress still preserves 2-day streak from yesterday
        assertEquals(2, PrayerTracker.streak(ctx, today))

        // Toggle all 5 today -> streak becomes 3
        for (p in 0..4) {
            assertTrue(PrayerTracker.toggle(ctx, today, p))
            assertTrue(PrayerTracker.isPrayed(ctx, today, p))
        }
        assertEquals(5, PrayerTracker.count(ctx, today))
        assertEquals(3, PrayerTracker.streak(ctx, today))

        // Untoggle Maghrib -> count 4, streak falls back to 2
        assertFalse(PrayerTracker.toggle(ctx, today, 3))
        assertEquals(4, PrayerTracker.count(ctx, today))
        assertEquals(2, PrayerTracker.streak(ctx, today))

        val recent = PrayerTracker.recentCounts(ctx, today, 7)
        assertEquals(7, recent.size)
        assertEquals(today to 4, recent.last())
        assertEquals(today.minusDays(1) to 5, recent[5])
    }

    @Test
    fun adhkarCollectionsAreCompleteAndNotTruncated() {
        val kursi = AdhkarData.postSalah.first { it.source.contains("آية الكرسي") }
        assertFalse("Post-salah Ayat al-Kursi must not be truncated", kursi.text.contains("..."))
        assertTrue("Post-salah Ayat al-Kursi must include full ending", kursi.text.contains("وَهُوَ الْعَلِيُّ الْعَظِيمُ"))
        assertTrue(AdhkarData.sleep.size >= 10)
        assertTrue(AdhkarData.duas.size >= 8)
        assertTrue(AdhkarData.tasbihPhrases.size >= 5)
    }

    @Test
    fun bannerCountdownOmitsFrozenSecondsAndRespectsNumeralStyle() {
        val zone = ZoneId.of("Asia/Qatar")
        val now = ZonedDateTime.of(2026, 12, 26, 10, 0, 0, 0, zone)
        val target = now.plusHours(2).plusMinutes(15).plusSeconds(12)

        val ar = Banner.formatCountdown(target, now, since = false, useArabicIndic = true, isArabicLocale = true)
        assertEquals("٢ س ١٥ د", ar)
        assertFalse("Static banner text must not show ticking colons/seconds", ar.contains(":"))

        val en = Banner.formatCountdown(target, now, since = false, useArabicIndic = false, isArabicLocale = false)
        assertEquals("2h 15m", en)

        val underOne = Banner.formatCountdown(now.plusSeconds(20), now, since = false, useArabicIndic = true, isArabicLocale = true)
        assertEquals("< ١ د", underOne)
    }

    @Test
    fun upcomingOccasionFindsValidFutureHijriMilestone() {
        val prefs = Prefs(ctx)
        val today = LocalDate.of(2026, 12, 26)
        val occ = CalendarTab.nextUpcomingOccasion(prefs, today)
        assertNotNull(occ)
        assertTrue(occ!!.daysUntil in 0L..365L)
        assertTrue(occ.date >= today)
    }

    @Test
    fun backupRoundTripsNumeralStyleAndAdhkarFontSize() {
        val input = mapOf(
            "numeral_style" to NumeralFormatter.STYLE_WESTERN,
            "adhkar_font_sp" to 25,
            "banner" to true,
        )
        val decoded = AdhanBackup.decode(AdhanBackup.encode(input))
        assertEquals(input, decoded)

        // Invalid font size or numeral style must be rejected
        assertThrows(Exception::class.java) {
            AdhanBackup.decode(
                """{"schemaVersion":1,"appId":"com.sahl.adhan","preferences":{"adhkar_font_sp":{"type":"Int","value":99}}}"""
            )
        }
        assertThrows(Exception::class.java) {
            AdhanBackup.decode(
                """{"schemaVersion":1,"appId":"com.sahl.adhan","preferences":{"numeral_style":{"type":"String","value":"fr"}}}"""
            )
        }
    }

    @Test
    fun autoDndSchedulesEvenWhenPrayerAlertIsOff() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        shadowOf(nm).setNotificationPolicyAccessGranted(true)

        val prefs = Prefs(ctx).apply {
            officialSync = false
            setOpt("auto_dnd", true)
            for (i in 0..4) {
                setAlert(i, ALERT_OFF)
                setDndEnabled(i, true)
            }
        }
        assertEquals(ALERT_OFF, prefs.alert(0))

        Scheduler.scheduleAll(ctx)

        val am = ctx.getSystemService(AlarmManager::class.java)
        val scheduled = shadowOf(am).scheduledAlarms
        val hasDndStart = scheduled.any { alarm ->
            val intent = shadowOf(alarm.operation).savedIntent
            intent.action == Scheduler.ACTION_DND_START
        }
        assertTrue("Auto-DND should still schedule even when audible alert is OFF", hasDndStart)
    }
}
