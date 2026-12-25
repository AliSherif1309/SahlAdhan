package com.sahl.adhan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumeralFormatterTest {

    @Test
    fun formatDigits_times_convertsBothDirections() {
        assertEquals("٠٤:٥٤", NumeralFormatter.formatDigits("04:54", true))
        assertEquals("١٨:٢٣", NumeralFormatter.formatDigits("18:23", true))
        assertEquals("04:54", NumeralFormatter.formatDigits("٠٤:٥٤", false))
        assertEquals("18:23", NumeralFormatter.formatDigits("١٨:٢٣", false))
    }

    @Test
    fun formatDigits_countdowns_convertsAllTenDigits() {
        assertEquals("٨:٢٣:٣٠", NumeralFormatter.formatDigits("8:23:30", true))
        assertEquals("٠١٢٣٤٥٦٧٨٩", NumeralFormatter.formatDigits("0123456789", true))
        assertEquals("0123456789", NumeralFormatter.formatDigits("٠١٢٣٤٥٦٧٨٩", false))
    }

    @Test
    fun formatDigits_hijriDates_preservesArabicText() {
        assertEquals("١٦ رجب ١٤٤٨", NumeralFormatter.formatDigits("16 رجب 1448", true))
        assertEquals("16 رجب 1448", NumeralFormatter.formatDigits("١٦ رجب ١٤٤٨", false))
    }

    @Test
    fun formatDigits_mixedArabicAndEnglish_preservesNonDigitChars() {
        val mixed = "الفجر 04:54 · Fajr 18:23 (v1.81)"
        assertEquals("الفجر ٠٤:٥٤ · Fajr ١٨:٢٣ (v١.٨١)", NumeralFormatter.formatDigits(mixed, true))
        assertEquals(mixed, NumeralFormatter.formatDigits(mixed, false))
    }

    @Test
    fun formatDigits_roundTripAndIdempotency() {
        val samples = listOf("", "0", "9", "04:54", "8:23:30", "16 رجب 1448", "الفجر 04:54 - 18:23")
        for (sample in samples) {
            val eastern = NumeralFormatter.formatDigits(sample, true)
            assertEquals("Idempotent eastern", eastern, NumeralFormatter.formatDigits(eastern, true))
            assertEquals("Round-trip ASCII", sample, NumeralFormatter.formatDigits(eastern, false))
            assertEquals("toAsciiDigits helper", sample, NumeralFormatter.toAsciiDigits(eastern))
        }
    }

    @Test
    fun resolveArabicIndic_defaultsAndUserOverride() {
        assertTrue(NumeralFormatter.resolveArabicIndic(null, "ar"))
        assertFalse(NumeralFormatter.resolveArabicIndic(null, "en"))
        assertFalse(NumeralFormatter.resolveArabicIndic(NumeralFormatter.STYLE_WESTERN, "ar"))
        assertTrue(NumeralFormatter.resolveArabicIndic(NumeralFormatter.STYLE_ARABIC, "en"))
    }
}
