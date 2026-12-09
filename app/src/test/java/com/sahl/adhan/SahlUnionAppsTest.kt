package com.sahl.adhan

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class SahlUnionAppsTest {
    @Test fun excludesSelfAndPrefersProtocolOverFallback() {
        val entries = listOf(
            SahlUnionApps.Entry("self", "Adhan", 50),
            SahlUnionApps.Entry("phone", "Phone", 10, installed = false),
            SahlUnionApps.Entry("phone", "Phone", 20, "Main"),
            SahlUnionApps.Entry("future", "Future", 5, "Main")
        )
        val result = SahlUnionApps.ordered(entries, "self", Locale.ENGLISH)
        assertEquals(listOf("future", "phone"), result.map { it.pkg })
        assertEquals("Main", result.last().activity)
    }

    @Test fun ordersByOrderThenLabelThenPackageRegardlessOfInputOrder() {
        val entries = listOf(
            SahlUnionApps.Entry("z", "Alpha", 20),
            SahlUnionApps.Entry("a", "Alpha", 20),
            SahlUnionApps.Entry("b", "Beta", 20),
            SahlUnionApps.Entry("c", "Zulu", 10)
        )
        val expected = listOf("c", "a", "z", "b")
        assertEquals(expected, SahlUnionApps.ordered(entries, "self", Locale.ENGLISH).map { it.pkg })
        assertEquals(expected, SahlUnionApps.ordered(entries.reversed(), "self", Locale.ENGLISH).map { it.pkg })
    }
}
