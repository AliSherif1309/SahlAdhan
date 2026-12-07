package com.sahl.adhan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField
import kotlin.math.abs

class PrayerEngineTest {
    private val zeroAdj = IntArray(5)

    private fun assertOrderedAndRounded(times: List<java.time.ZonedDateTime>, label: String) {
        assertEquals("$label should have 6 times", 6, times.size)
        for (i in times.indices) {
            assertEquals("$label[$i] seconds should be 0", 0, times[i].second)
            assertEquals("$label[$i] nanos should be 0", 0, times[i].nano)
            if (i > 0) {
                assertTrue(
                    "$label[$i] (${times[i]}) must be after $label[${i - 1}] (${times[i - 1]})",
                    times[i].isAfter(times[i - 1])
                )
            }
        }
    }

    private fun assertNearTime(actual: LocalTime, expectedHour: Int, expectedMin: Int, toleranceMin: Int, label: String) {
        val actMin = actual.hour * 60 + actual.minute
        val expMin = expectedHour * 60 + expectedMin
        val diff = abs(actMin - expMin)
        assertTrue(
            "$label expected ~$expectedHour:${"%02d".format(expectedMin)} (±${toleranceMin}m), got $actual (diff=${diff}m)",
            diff <= toleranceMin
        )
    }

    @Test
    fun builtInCityElevationsArePopulated() {
        assertEquals(17, PrayerCalc.cities.size)
        val byName = PrayerCalc.cities.associateBy { it.en }
        assertEquals(277.0, byName.getValue("Makkah").elev, 0.01)
        assertEquals(608.0, byName.getValue("Madinah").elev, 0.01)
        assertEquals(612.0, byName.getValue("Riyadh").elev, 0.01)
        for (c in PrayerCalc.cities) {
            assertTrue("${c.en} elevation should be > 0", c.elev > 0.0)
        }
    }

    @Test
    fun knownCityTestVectors_MakkahDohaCairoLondonNewYork() {
        // Equinox-adjacent date: 2026-03-21
        val date = LocalDate.of(2026, 3, 21)

        val makkah = PrayerCalc.cities.first { it.en == "Makkah" }
        val ummAlQura = PrayerCalc.methods[3]
        val makkahTimes = PrayerCalc.compute(date, makkah, ummAlQura, false, zeroAdj)
        assertOrderedAndRounded(makkahTimes, "Makkah")
        assertNearTime(makkahTimes[0].toLocalTime(), 5, 8, 2, "Makkah Fajr")
        assertNearTime(makkahTimes[1].toLocalTime(), 6, 22, 2, "Makkah Sunrise")
        assertNearTime(makkahTimes[2].toLocalTime(), 12, 28, 2, "Makkah Dhuhr")
        assertNearTime(makkahTimes[3].toLocalTime(), 15, 53, 2, "Makkah Asr")
        assertNearTime(makkahTimes[4].toLocalTime(), 18, 35, 2, "Makkah Maghrib")

        val doha = PrayerCalc.cities.first { it.en == "Doha" }
        val qch = PrayerCalc.methods[1]
        val dohaTimes = PrayerCalc.compute(date, doha, qch, false, zeroAdj)
        assertOrderedAndRounded(dohaTimes, "Doha")
        assertNearTime(dohaTimes[0].toLocalTime(), 4, 20, 2, "Doha Fajr")
        assertNearTime(dohaTimes[2].toLocalTime(), 11, 42, 2, "Doha Dhuhr")
        assertNearTime(dohaTimes[4].toLocalTime(), 17, 48, 2, "Doha Maghrib")

        val cairo = PrayerCalc.cities.first { it.en == "Cairo" }
        val egypt = PrayerCalc.methods[5]
        val cairoTimes = PrayerCalc.compute(date, cairo, egypt, false, zeroAdj)
        assertOrderedAndRounded(cairoTimes, "Cairo")
        assertNearTime(cairoTimes[0].toLocalTime(), 4, 31, 2, "Cairo Fajr")
        assertNearTime(cairoTimes[2].toLocalTime(), 12, 2, 2, "Cairo Dhuhr")
        assertNearTime(cairoTimes[4].toLocalTime(), 18, 8, 2, "Cairo Maghrib")

        val london = PrayerCalc.City("London", "لندن", 51.5074, -0.1278, "Europe/London", country = "GB", elev = 11.0)
        val mwl = PrayerCalc.methods[4]
        val londonTimes = PrayerCalc.compute(date, london, mwl, false, zeroAdj)
        assertOrderedAndRounded(londonTimes, "London")
        assertNearTime(londonTimes[0].toLocalTime(), 4, 7, 2, "London Fajr")
        assertNearTime(londonTimes[2].toLocalTime(), 12, 8, 2, "London Dhuhr")
        assertNearTime(londonTimes[4].toLocalTime(), 18, 16, 2, "London Maghrib")

        val nyc = PrayerCalc.City("New York", "نيويورك", 40.7128, -74.0060, "America/New_York", country = "US", elev = 10.0)
        val isna = PrayerCalc.methods[7]
        val nycTimes = PrayerCalc.compute(date, nyc, isna, false, zeroAdj)
        assertOrderedAndRounded(nycTimes, "New York")
        assertNearTime(nycTimes[0].toLocalTime(), 5, 42, 2, "New York Fajr")
        assertNearTime(nycTimes[2].toLocalTime(), 13, 3, 2, "New York Dhuhr")
        assertNearTime(nycTimes[4].toLocalTime(), 19, 10, 2, "New York Maghrib")
    }

    @Test
    fun negativeUtcFajrRounding_TokyoAndSydney() {
        val date = LocalDate.of(2026, 6, 21)
        val mwl = PrayerCalc.methods[4]

        val tokyo = PrayerCalc.City("Tokyo", "طوكيو", 35.6762, 139.6503, "Asia/Tokyo", country = "JP", elev = 40.0)
        val tokyoTimes = PrayerCalc.compute(date, tokyo, mwl, false, zeroAdj)
        assertOrderedAndRounded(tokyoTimes, "Tokyo")
        assertEquals(date, tokyoTimes[0].toLocalDate())
        assertNearTime(tokyoTimes[0].toLocalTime(), 2, 37, 2, "Tokyo Summer Fajr")
        assertNearTime(tokyoTimes[2].toLocalTime(), 11, 43, 2, "Tokyo Summer Dhuhr")

        val sydney = PrayerCalc.City("Sydney", "سيدني", -33.8688, 151.2093, "Australia/Sydney", country = "AU", elev = 19.0)
        val sydneyTimes = PrayerCalc.compute(date, sydney, mwl, false, zeroAdj)
        assertOrderedAndRounded(sydneyTimes, "Sydney")
        assertEquals(date, sydneyTimes[0].toLocalDate())
        assertNearTime(sydneyTimes[0].toLocalTime(), 5, 30, 2, "Sydney Winter Fajr")
        assertNearTime(sydneyTimes[2].toLocalTime(), 11, 57, 2, "Sydney Winter Dhuhr")

        // Verify floorDiv nearest-minute rounding semantics for negative UTC seconds directly:
        // -04:29:40 UTC (-16180s) -> local 04:30:20 JST -> must round to -04:30:00 UTC (-16200s = 04:30 JST), NOT -16140s (04:31)
        assertEquals(-16200L, Math.floorDiv(-16180L + 30L, 60L) * 60L)
        // -04:29:20 UTC (-16160s) -> local 04:30:40 JST -> must round to -04:29:00 UTC (-16140s = 04:31 JST)
        assertEquals(-16140L, Math.floorDiv(-16160L + 30L, 60L) * 60L)
    }

    @Test
    fun ummAlQuraIshaIs120MinInRamadanAnd90MinOutsideRamadan() {
        val makkah = PrayerCalc.cities.first { it.en == "Makkah" }
        val ummAlQura = PrayerCalc.methods[3] // aladhanId == 4

        // Pick a date guaranteed to be in Ramadan (Hijri month 9) and one outside Ramadan
        val ramadanDate = LocalDate.of(2026, 3, 1)
        assertEquals(9, HijrahDate.from(ramadanDate).get(ChronoField.MONTH_OF_YEAR))
        assertEquals(120, PrayerCalc.effectiveIshaMinutes(ramadanDate, ummAlQura))
        val ramadanTimes = PrayerCalc.compute(ramadanDate, makkah, ummAlQura, false, zeroAdj)
        assertEquals(120L, Duration.between(ramadanTimes[4], ramadanTimes[5]).toMinutes())

        val nonRamadanDate = LocalDate.of(2026, 6, 15)
        assertNotEquals(9, HijrahDate.from(nonRamadanDate).get(ChronoField.MONTH_OF_YEAR))
        assertEquals(90, PrayerCalc.effectiveIshaMinutes(nonRamadanDate, ummAlQura))
        val regularTimes = PrayerCalc.compute(nonRamadanDate, makkah, ummAlQura, false, zeroAdj)
        assertEquals(90L, Duration.between(regularTimes[4], regularTimes[5]).toMinutes())
    }

    @Test
    fun polarLatitudesProduceValidFiniteOrderedTimesWithoutNaN() {
        val northPolar = PrayerCalc.City("Tromso", "ترومسو", 70.0, 18.95, "Europe/Oslo", country = "NO")
        val southPolar = PrayerCalc.City("Antarctica", "القطب الجنوبي", -70.0, 0.0, "UTC")
        val dates = listOf(
            LocalDate.of(2026, 6, 21),  // northern summer (midnight sun) / southern winter (polar night)
            LocalDate.of(2026, 12, 21), // northern winter (polar night) / southern summer (midnight sun)
        )
        val methodsToTest = listOf(PrayerCalc.methods[3], PrayerCalc.methods[4], PrayerCalc.methods[7])

        for (city in listOf(northPolar, southPolar)) {
            for (date in dates) {
                for (method in methodsToTest) {
                    for (hanafi in listOf(false, true)) {
                        val times = PrayerCalc.compute(date, city, method, hanafi, zeroAdj)
                        assertOrderedAndRounded(times, "${city.en} $date ${method.name} hanafi=$hanafi")
                    }
                }
            }
        }
    }

    @Test
    fun wallClockCachedTimetableAcrossDstTransitionsHasZeroHourShift() {
        val nyc = ZoneId.of("America/New_York")
        // Spring forward: 2026-03-08 (02:00 -> 03:00)
        val springDate = LocalDate.of(2026, 3, 8)
        val springDhuhr = Prefs.wallClockTime(springDate, 13 * 60 + 5, nyc)
        assertEquals(13, springDhuhr.hour)
        assertEquals(5, springDhuhr.minute)
        assertEquals(springDate, springDhuhr.toLocalDate())

        // Fall back: 2026-11-01 (02:00 -> 01:00)
        val fallDate = LocalDate.of(2026, 11, 1)
        val fallDhuhr = Prefs.wallClockTime(fallDate, 11 * 60 + 40, nyc)
        assertEquals(11, fallDhuhr.hour)
        assertEquals(40, fallDhuhr.minute)
        assertEquals(fallDate, fallDhuhr.toLocalDate())

        // Europe/London DST transitions
        val london = ZoneId.of("Europe/London")
        val ukSpring = Prefs.wallClockTime(LocalDate.of(2026, 3, 29), 18 * 60 + 28, london)
        assertEquals(18, ukSpring.hour)
        assertEquals(28, ukSpring.minute)

        val ukFall = Prefs.wallClockTime(LocalDate.of(2026, 10, 25), 16 * 60 + 47, london)
        assertEquals(16, ukFall.hour)
        assertEquals(47, ukFall.minute)

        // Adjustment rollover past midnight (e.g., 23:55 + 10 min -> next day 00:05)
        val rollover = Prefs.wallClockTime(springDate, 24 * 60 + 5, nyc)
        assertEquals(springDate.plusDays(1), rollover.toLocalDate())
        assertEquals(0, rollover.hour)
        assertEquals(5, rollover.minute)
    }

    @Test
    fun alAdhanPerMonthSignatureKeysDoNotInvalidateCurrentMonthOnDays27To31() {
        val london = PrayerCalc.City("London", "لندن", 51.5074, -0.1278, "Europe/London", country = "GB")
        val methodId = 3
        val hanafi = false

        // Simulate days 27..31 of March and December (year rollover)
        val testDates = listOf(
            LocalDate.of(2026, 3, 27),
            LocalDate.of(2026, 3, 31),
            LocalDate.of(2026, 12, 28),
            LocalDate.of(2026, 12, 31),
        )
        for (today in testDates) {
            val next = today.plusMonths(1)
            val cache = mutableMapOf<String, String>()

            val curKey = Official.aladhanSigKey(today)
            val nextKey = Official.aladhanSigKey(next)
            assertNotEquals("Current and next month must use distinct signature keys", curKey, nextKey)

            val curSig = Official.aladhanSig(london, methodId, hanafi, "${today.year}-${today.monthValue}")
            val nextSig = Official.aladhanSig(london, methodId, hanafi, "${next.year}-${next.monthValue}")

            // Step 1: fetch current month
            cache[curKey] = curSig
            // Step 2: prefetch next month on days >= 27
            cache[nextKey] = nextSig

            // Verify current month's signature is still intact and valid
            assertEquals(curSig, cache[curKey])
            assertEquals(nextSig, cache[nextKey])
        }
    }
}
