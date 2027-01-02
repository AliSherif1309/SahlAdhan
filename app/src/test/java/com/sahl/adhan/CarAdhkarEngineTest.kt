package com.sahl.adhan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CarAdhkarEngineTest {

    @Test
    fun cooldownGatingPreventsBriefReconnectSpam() {
        val base = 1_700_000_000_000L
        assertTrue(CarAdhkarEngine.shouldTrigger(nowMs = base, lastTriggerMs = 0L, cooldownMinutes = 30))
        assertFalse(CarAdhkarEngine.shouldTrigger(nowMs = base + 5 * 60_000L, lastTriggerMs = base, cooldownMinutes = 30))
        assertFalse(CarAdhkarEngine.shouldTrigger(nowMs = base + 29 * 60_000L, lastTriggerMs = base, cooldownMinutes = 30))
        assertTrue(CarAdhkarEngine.shouldTrigger(nowMs = base + 30 * 60_000L, lastTriggerMs = base, cooldownMinutes = 30))
        assertTrue(CarAdhkarEngine.shouldTrigger(nowMs = base + 15 * 60_000L, lastTriggerMs = base, cooldownMinutes = 15))
    }

    @Test
    fun resolveAdhkarPeriodMapsCorrectly() {
        assertEquals(
            SahlPrayerStateContract.PERIOD_MORNING,
            CarAdhkarEngine.resolveAdhkarPeriod(SahlPrayerStateContract.PERIOD_MORNING),
        )
        assertEquals(
            SahlPrayerStateContract.PERIOD_MORNING,
            CarAdhkarEngine.resolveAdhkarPeriod(SahlPrayerStateContract.PERIOD_AFTERNOON),
        )
        assertEquals(
            SahlPrayerStateContract.PERIOD_EVENING,
            CarAdhkarEngine.resolveAdhkarPeriod(SahlPrayerStateContract.PERIOD_EVENING),
        )
        assertEquals(
            SahlPrayerStateContract.PERIOD_EVENING,
            CarAdhkarEngine.resolveAdhkarPeriod(SahlPrayerStateContract.PERIOD_NIGHT),
        )
    }

    @Test
    fun defaultPreferencesAndAdhkarPromptWork() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = Prefs(ctx)
        assertTrue(prefs.carTravelDua)
        assertTrue(prefs.carAdhkarPrompt)
        assertFalse(prefs.carIgnoreSilent)
        assertEquals(30, prefs.carCooldownMin)

        assertTrue(CarNotifications.postAdhkarPrompt(ctx, SahlPrayerStateContract.PERIOD_EVENING))
    }
}
