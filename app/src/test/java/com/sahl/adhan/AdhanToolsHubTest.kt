package com.sahl.adhan

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import org.json.JSONObject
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
import java.time.ZonedDateTime
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField

class AdhanToolsHubTest {
    @Test
    fun valueCodecPreservesAllSharedPreferencesTypesAcrossJsonSerialization() {
        val values = listOf(true, Int.MIN_VALUE, Int.MAX_VALUE, 1L, Long.MIN_VALUE, Long.MAX_VALUE,
            25.25f, -0.0f, Float.MIN_VALUE, "الدوحة \"Doha\"\n", setOf("ج", "b"), emptySet<String>())
        for (value in values) {
            val encoded = AdhanBackup.encodeValue(value).toString()
            val decoded = AdhanBackup.decodeValue(JSONObject(encoded))
            if (value is Set<*>) assertTrue(decoded is Set<*>) else assertEquals(value::class, decoded::class)
            assertEquals(value, decoded)
        }
    }

    @Test
    fun portableSettingsRoundTripInVersionedEnvelope() {
        val preferences = mapOf(
            "banner" to false, "method" to 4, "hanafi" to true, "adj3" to -7, "hijriOffset" to 2,
            "lang" to "ar", "c_name" to "الدوحة \"Doha\"\n", "c_lat" to 25.25f, "c_lng" to 51.5f,
            "c_tz" to "Asia/Qatar", "c_qch" to 3, "c_country" to "QA", "c_elev" to 4f,
            "city" to PrayerCalc.cities.size, "opt_auto_location" to false, "fullSound" to "adhan_classic",
            "pre_on0" to false, "iq2" to 25, "dndDurationMin" to 25, "opt_sound_in_silent" to true,
            "opt_stop_flip" to false, "opt_stop_volume" to false, "opt_adhkar_morning" to true,
            "opt_b_times" to false, "opt_qibla" to false, "adhkar_pos_morning" to 8,
        )
        val json = AdhanBackup.encode(preferences)
        assertEquals(1, JSONObject(json).getInt("schemaVersion"))
        assertEquals("com.sahl.adhan", JSONObject(json).getString("appId"))
        assertEquals(preferences, AdhanBackup.decode(json))
    }

    @Test
    fun freshInstallExportsDefaults() {
        val defaults = AdhanBackup.decode(AdhanBackup.encode(AdhanBackup.snapshot(emptyMap<String, Any>())))
        assertEquals("ar", defaults["lang"])
        assertEquals(true, defaults["opt_auto_location"])
        assertEquals("adhan_beautiful", defaults["fullSound"])
        assertFalse("c_lat" in defaults)
        assertFalse("c_tz" in defaults)
    }

    @Test
    fun bothDirectionsExcludeCachesRuntimeStateAndDeviceBoundSounds() {
        val excluded = mapOf(
            "qch_3_2026-12-08" to "1,2,3,4,5,6", "qch_last" to "2026-12-08",
            "al_2026-12-08" to "1,2,3,4,5,6", "al_sig" to "legacy", "al_sig_2026-12" to "signature",
            "dnd_active" to true, "dnd_prev_filter" to 2, "lastUpdateCheck" to 1L,
            "loc_updated_at" to 3L, "lastAutoLoc" to 2L, "lastLocNotifTime" to 4L,
            "lastLocNotifLat" to 25.25f, "lastLocNotifLng" to 51.5f,
            "fullSound" to "file:///data/user/0/com.sahl.adhan/files/adhan.mp3",
            "shortSound" to "custom_short", "new_unknown_setting" to true,
        )
        val allowed = mapOf("banner" to false)
        assertEquals(allowed, AdhanBackup.decode(AdhanBackup.encode(allowed + excluded)))
        for ((key, value) in excluded) {
            val json = JSONObject(AdhanBackup.encode(allowed))
            json.getJSONObject("preferences").put(key, AdhanBackup.encodeValue(value))
            assertThrows("Import should reject $key", Exception::class.java) { AdhanBackup.decode(json.toString()) }
        }
    }

    @Test
    fun restorePreservesExistingCustomSelectionsAndRuntimeState() {
        val stored = mutableMapOf<String, Any>(
            "fullSound" to "custom_full", "shortSound" to "file:///local/sound.ogg",
            "banner" to false, "dnd_active" to true, "qch_last" to "today",
        )
        val tagged = AdhanBackup.encode(mapOf("fullSound" to "alarm", "shortSound" to "system", "banner" to true))
        stored.putAll(AdhanBackup.restoreValues(stored, AdhanBackup.decode(tagged)))
        assertEquals(mapOf("fullSound" to "custom_full", "shortSound" to "file:///local/sound.ogg",
            "banner" to true, "dnd_active" to true, "qch_last" to "today"), stored)
    }

    @Test
    fun invalidDocumentsLeaveExistingSettingsUntouched() {
        val existing = mapOf<String, Any>("banner" to true, "lang" to "ar", "dnd_active" to true)
        val stored = existing.toMutableMap()
        val good = AdhanBackup.encode(mapOf("banner" to false))
        val invalid = listOf(
            "{", "[]", "null", good + "{}", good.replace('"', '\''),
            good.replace("\"appId\"", "\"appId\": \"wrong\", \"appId\""),
            good.replace("false", "False"), good.replace("false", "\"false\""),
            good.replace("false", "false,"), good.replace("com.sahl.adhan", "com.example.other"),
            good.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2"),
            good.replace("\"schemaVersion\": 1", "\"schemaVersion\": 1.0"),
            JSONObject(good).put("preferences", JSONObject()).toString(),
            JSONObject(good).apply {
                getJSONObject("preferences").put("c_tz", AdhanBackup.encodeValue("Invalid/Zone"))
            }.toString(),
            " ".repeat(AdhanBackup.MAX_CHARS) + good,
        )
        for (source in invalid) {
            assertThrows(Exception::class.java) {
                stored.putAll(AdhanBackup.restoreValues(stored, AdhanBackup.decode(source)))
            }
            assertEquals(existing, stored)
        }
    }

    private fun state(sdk: Int) = AdhanReadiness.State(
        sdk = sdk, exactAllowed = false, notificationsEnabled = true, notificationPermission = false,
        unrestrictedBattery = false, fineLocation = false, coarseLocation = false, locationEnabled = false,
        autoLocation = false, backgroundLocation = false, dndAccess = false,
    )

    @Test
    fun readinessRespectsExactAlarmAndNotificationApiBoundaries() {
        for (sdk in 26..35) {
            val base = state(sdk)
            val result = AdhanReadiness.evaluate(base)
            assertEquals(sdk < 31, result.alarms == AdhanReadiness.Status.READY)
            assertEquals(sdk < 33, result.notifications == AdhanReadiness.Status.READY)
            assertEquals(AdhanReadiness.Status.SETUP, result.battery)
            assertEquals(AdhanReadiness.Status.OPTIONAL, result.location)
            assertEquals(null, result.background)
            assertEquals(AdhanReadiness.Status.OPTIONAL, result.dnd)

            val granted = AdhanReadiness.evaluate(base.copy(exactAllowed = true, notificationPermission = true,
                unrestrictedBattery = true, dndAccess = true))
            assertEquals(AdhanReadiness.Status.READY, granted.alarms)
            assertEquals(AdhanReadiness.Status.READY, granted.notifications)
            assertEquals(AdhanReadiness.Status.READY, granted.battery)
            assertEquals(AdhanReadiness.Status.READY, granted.dnd)
            assertEquals(AdhanReadiness.Status.SETUP, AdhanReadiness.evaluate(
                base.copy(notificationsEnabled = false, notificationPermission = true),
            ).notifications)
        }
    }

    @Test
    fun automaticLocationRequiresPrecisePermissionAndServicesWithOptionalBackground() {
        for (sdk in listOf(26, 28, 29, 30, 31, 32, 33, 35)) {
            val base = state(sdk).copy(autoLocation = true)
            val coarse = base.copy(coarseLocation = true, locationEnabled = true)
            assertEquals(AdhanReadiness.Status.SETUP, AdhanReadiness.evaluate(base).location)
            assertEquals(AdhanReadiness.Status.SETUP, AdhanReadiness.evaluate(coarse).location)
            assertEquals(AdhanReadiness.Status.SETUP, AdhanReadiness.evaluate(base.copy(fineLocation = true)).location)
            val precise = coarse.copy(fineLocation = true)
            val foreground = AdhanReadiness.evaluate(precise)
            assertEquals(AdhanReadiness.Status.READY, foreground.location)
            assertEquals(if (sdk >= 29) AdhanReadiness.Status.OPTIONAL else null, foreground.background)
            assertEquals(if (sdk >= 29) AdhanReadiness.Status.READY else null,
                AdhanReadiness.evaluate(precise.copy(backgroundLocation = true)).background)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AdhanSchedulingRegressionTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val stored get() = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)

    @Test
    fun hijriOffsetsRollAcrossTheMonthBoundary() {
        val firstOfShawwal = HijrahDate.of(1447, 10, 1)
        val date = LocalDate.from(firstOfShawwal)
        val prefs = Prefs(ctx)
        for (offset in -2..2) {
            prefs.hijriOffset = offset
            val result = prefs.hijriDate(date)
            assertEquals(firstOfShawwal.toEpochDay() + offset, result.toEpochDay())
            assertEquals(if (offset < 0) 9 else 10, result.get(ChronoField.MONTH_OF_YEAR))
        }
    }

    @Test
    fun nextPrayerUsesTheSameFajrOnBothSidesOfMidnight() {
        val prefs = Prefs(ctx).apply { officialSync = false }
        val day = LocalDate.of(2026, 12, 8)
        val midnight = day.plusDays(1).atStartOfDay(prefs.zone)
        val fajr = prefs.fard(midnight.toLocalDate()).first()
        assertEquals(0 to fajr, prefs.next(midnight.minusSeconds(1)))
        assertEquals(0 to fajr, prefs.next(midnight))
        assertEquals(0 to fajr, prefs.nextRow(midnight.minusSeconds(1)))
        assertEquals(0 to fajr, prefs.nextRow(midnight))
    }

    @Test
    fun schedulerSetsNextDayFajrAndCancelsItWhenDisabled() {
        val prefs = Prefs(ctx).apply {
            officialSync = true
            for (index in 1..6) setAlert(index, ALERT_OFF)
        }
        val today = ZonedDateTime.now(prefs.zone).toLocalDate()
        stored.edit()
            .putString(Official.key(prefs.city.qch, today), "-1,240,360,480,600,720")
            .putString(Official.key(prefs.city.qch, today.plusDays(1)), "30,240,360,480,600,720")
            .apply()
        val alarms = ctx.getSystemService(AlarmManager::class.java)
        Scheduler.scheduleAll(ctx)
        val next = alarms.nextAlarmClock
        assertNotNull(next)
        assertEquals(today.plusDays(1).atTime(0, 30).atZone(prefs.zone).toInstant().toEpochMilli(), next.triggerTime)

        prefs.setAlert(0, ALERT_OFF)
        Scheduler.scheduleAll(ctx)
        assertEquals(null, alarms.nextAlarmClock)
    }

    @Test
    fun quietModeRetainsOriginalFilterThroughRepeatedEntryAndRestoresItOnExit() {
        val notifications = ctx.getSystemService(NotificationManager::class.java)
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        PrayerQuietMode.enterQuiet(ctx, 20)
        PrayerQuietMode.enterQuiet(ctx, 30)
        assertTrue(stored.getBoolean("dnd_active", false))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, stored.getInt("dnd_prev_filter", 0))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALARMS, notifications.currentInterruptionFilter)
        PrayerQuietMode.exitQuiet(ctx)
        assertFalse(stored.getBoolean("dnd_active", true))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, notifications.currentInterruptionFilter)
    }

    @Test
    fun quietModeWithoutPolicyAccessLeavesRuntimeStateAndFilterAlone() {
        val notifications = ctx.getSystemService(NotificationManager::class.java)
        shadowOf(notifications).setNotificationPolicyAccessGranted(false)
        val prior = notifications.currentInterruptionFilter
        PrayerQuietMode.enterQuiet(ctx, 20)
        assertFalse(stored.contains("dnd_active"))
        assertFalse(stored.contains("dnd_prev_filter"))
        assertEquals(prior, notifications.currentInterruptionFilter)
    }
}
