package com.sahl.adhan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class SeasonalWorshipTest {
    private val zone = ZoneId.of("Asia/Qatar")

    @Test
    fun whiteDaysDetectedOn13To15Hijri() {
        val wednesday = LocalDate.of(2026, 12, 23) // Wednesday, neutral weekday
        for (day in 13..15) {
            val reason = SeasonalWorship.fastingReasonFor(
                wednesday,
                SeasonalWorship.HijriDate(day, 6, 1448),
            )
            assertNotNull("Day $day should be White Days fast", reason)
            assertEquals(SeasonalWorship.SEASON_WHITE_DAYS, reason!!.key)
        }
        // Day 12 on Wednesday is not a Sunnah fast
        assertNull(SeasonalWorship.fastingReasonFor(wednesday, SeasonalWorship.HijriDate(12, 6, 1448)))
    }

    @Test
    fun arafahAndAshuraAndTasuaAndDhulHijjahDetected() {
        val tuesday = LocalDate.of(2026, 12, 22)

        val arafah = SeasonalWorship.fastingReasonFor(tuesday, SeasonalWorship.HijriDate(9, 12, 1447))
        assertEquals(SeasonalWorship.SEASON_ARAFAH, arafah?.key)

        val ashura = SeasonalWorship.fastingReasonFor(tuesday, SeasonalWorship.HijriDate(10, 1, 1448))
        assertEquals(SeasonalWorship.SEASON_ASHURA, ashura?.key)

        val tasua = SeasonalWorship.fastingReasonFor(tuesday, SeasonalWorship.HijriDate(9, 1, 1448))
        assertEquals(SeasonalWorship.SEASON_TASUA, tasua?.key)

        val dh5 = SeasonalWorship.fastingReasonFor(tuesday, SeasonalWorship.HijriDate(5, 12, 1447))
        assertEquals(SeasonalWorship.SEASON_DHUL_HIJJAH_TEN, dh5?.key)

        val shawwal = SeasonalWorship.fastingReasonFor(tuesday, SeasonalWorship.HijriDate(4, 10, 1447))
        assertEquals(SeasonalWorship.SEASON_SHAWWAL_SIX, shawwal?.key)
    }

    @Test
    fun eidAndTashreeqAndRamadanAreNotMarkedAsVoluntaryFast() {
        val monday = LocalDate.of(2026, 12, 21) // Monday
        assertNull(SeasonalWorship.fastingReasonFor(monday, SeasonalWorship.HijriDate(1, 10, 1447))) // Eid Fitr
        assertNull(SeasonalWorship.fastingReasonFor(monday, SeasonalWorship.HijriDate(10, 12, 1447))) // Eid Adha
        assertNull(SeasonalWorship.fastingReasonFor(monday, SeasonalWorship.HijriDate(11, 12, 1447))) // Tashreeq
        assertNull(SeasonalWorship.fastingReasonFor(monday, SeasonalWorship.HijriDate(15, 9, 1447))) // Ramadan obligatory
    }

    @Test
    fun mondayAndThursdayFastsDetected() {
        val monday = LocalDate.of(2026, 12, 21)
        val thursday = LocalDate.of(2026, 12, 24)
        val normal = SeasonalWorship.HijriDate(5, 6, 1448)

        assertEquals(SeasonalWorship.SEASON_MON_THU, SeasonalWorship.fastingReasonFor(monday, normal)?.key)
        assertEquals(SeasonalWorship.SEASON_MON_THU, SeasonalWorship.fastingReasonFor(thursday, normal)?.key)
    }

    @Test
    fun khatmahPageMathFor1x2x3x() {
        val k1 = SeasonalWorship.khatmahPlan(1)
        assertEquals(604, k1.totalPages)
        assertEquals(21, k1.pagesPerDay)
        assertEquals(5, k1.pagesPerPrayer)

        val k2 = SeasonalWorship.khatmahPlan(2)
        assertEquals(1208, k2.totalPages)
        assertEquals(41, k2.pagesPerDay)
        assertEquals(9, k2.pagesPerPrayer)

        val k3 = SeasonalWorship.khatmahPlan(3)
        assertEquals(1812, k3.totalPages)
        assertEquals(61, k3.pagesPerDay)
        assertEquals(13, k3.pagesPerPrayer)
    }

    @Test
    fun fridayWindowRunsThursdayMaghribToFridayMaghrib() {
        val thu = LocalDate.of(2026, 12, 24)
        val fri = LocalDate.of(2026, 12, 25)
        val thuMaghrib = ZonedDateTime.of(thu, LocalTime.of(17, 0), zone)
        val friMaghrib = ZonedDateTime.of(fri, LocalTime.of(17, 0), zone)

        assertFalse(SeasonalWorship.isInFridayWindow(thuMaghrib.minusSeconds(1), thuMaghrib))
        assertTrue(SeasonalWorship.isInFridayWindow(thuMaghrib, thuMaghrib))
        assertTrue(SeasonalWorship.isInFridayWindow(ZonedDateTime.of(fri, LocalTime.of(12, 0), zone), friMaghrib))
        assertFalse(SeasonalWorship.isInFridayWindow(friMaghrib, friMaghrib))
    }

    @Test
    fun fridayWeekKeyAnchorsThursdayAndFridayTogether() {
        val thu = LocalDate.of(2026, 12, 24)
        val fri = LocalDate.of(2026, 12, 25)
        assertEquals(fri.toString(), SeasonalWorship.fridayWeekKey(thu))
        assertEquals(fri.toString(), SeasonalWorship.fridayWeekKey(fri))
    }
}
