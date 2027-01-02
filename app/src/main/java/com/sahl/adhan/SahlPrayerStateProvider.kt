package com.sahl.adhan

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Shared contract for reading Sahl Adhan's live prayer context locally across Sahl Union apps.
 * Mirror this object verbatim in sister apps (SahlPhone, SahlHome, SahlTasks, SahlMaps, etc.).
 */
object SahlPrayerStateContract {
    const val AUTHORITY = "com.sahl.adhan.union"
    const val PATH_PRAYER_STATE = "prayer_state"
    const val CONTENT_URI_STRING = "content://$AUTHORITY/$PATH_PRAYER_STATE"
    val CONTENT_URI: Uri
        get() = Uri.parse(CONTENT_URI_STRING)

    const val PERMISSION_UNION_READ = "com.sahl.permission.UNION_READ"
    const val ACTION_PRAYER_STATE_CHANGED = "com.sahl.adhan.action.PRAYER_STATE_CHANGED"

    const val COL_NEXT_PRAYER_NAME = "next_prayer_name"
    const val COL_NEXT_PRAYER_EPOCH_MS = "next_prayer_epoch_ms"
    const val COL_CURRENT_PRAYER_NAME = "current_prayer_name"
    const val COL_IN_PRAYER_WINDOW = "in_prayer_window"
    const val COL_TIME_OF_DAY_PERIOD = "time_of_day_period"
    const val COL_IS_FRIDAY = "is_friday"
    const val COL_GENTLE_REMEMBRANCE_ENABLED = "gentle_remembrance_enabled"
    const val COL_UPDATED_AT_MS = "updated_at_ms"

    // Non-breaking additive Seasonal Worship columns (appended after existing columns)
    const val COL_SEASON_KEY = "season_key"
    const val COL_SEASON_LABEL = "season_label"
    const val COL_IS_FASTING_SUNNAH_TOMORROW = "is_fasting_sunnah_tomorrow"
    const val COL_HIJRI_DAY = "hijri_day"
    const val COL_HIJRI_MONTH = "hijri_month"
    const val COL_HIJRI_YEAR = "hijri_year"

    const val PRAYER_FAJR = "FAJR"
    const val PRAYER_SUNRISE = "SUNRISE"
    const val PRAYER_DHUHR = "DHUHR"
    const val PRAYER_ASR = "ASR"
    const val PRAYER_MAGHRIB = "MAGHRIB"
    const val PRAYER_ISHA = "ISHA"

    const val PERIOD_MORNING = "MORNING"
    const val PERIOD_AFTERNOON = "AFTERNOON"
    const val PERIOD_EVENING = "EVENING"
    const val PERIOD_NIGHT = "NIGHT"

    const val PRAYER_WINDOW_MINUTES = 20L

    val COLUMNS = arrayOf(
        COL_NEXT_PRAYER_NAME,
        COL_NEXT_PRAYER_EPOCH_MS,
        COL_CURRENT_PRAYER_NAME,
        COL_IN_PRAYER_WINDOW,
        COL_TIME_OF_DAY_PERIOD,
        COL_IS_FRIDAY,
        COL_GENTLE_REMEMBRANCE_ENABLED,
        COL_UPDATED_AT_MS,
        COL_SEASON_KEY,
        COL_SEASON_LABEL,
        COL_IS_FASTING_SUNNAH_TOMORROW,
        COL_HIJRI_DAY,
        COL_HIJRI_MONTH,
        COL_HIJRI_YEAR,
    )
}

/**
 * Pure snapshot of live prayer context computed strictly from local timetable + preferences
 * (zero GPS, zero network, zero wakeups).
 */
data class SahlPrayerState(
    val nextPrayerName: String,
    val nextPrayerEpochMs: Long,
    val currentPrayerName: String,
    val inPrayerWindow: Int,
    val timeOfDayPeriod: String,
    val isFriday: Int,
    val gentleRemembranceEnabled: Int,
    val updatedAtMs: Long,
    val seasonKey: String = SeasonalWorship.SEASON_NONE,
    val seasonLabel: String = "",
    val isFastingSunnahTomorrow: Int = 0,
    val hijriDay: Int = 0,
    val hijriMonth: Int = 0,
    val hijriYear: Int = 0,
) {
    fun toCursor(projection: Array<out String>? = null): MatrixCursor {
        val cols = if (projection.isNullOrEmpty()) SahlPrayerStateContract.COLUMNS else projection
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { idx ->
            when (cols[idx]) {
                SahlPrayerStateContract.COL_NEXT_PRAYER_NAME -> nextPrayerName
                SahlPrayerStateContract.COL_NEXT_PRAYER_EPOCH_MS -> nextPrayerEpochMs
                SahlPrayerStateContract.COL_CURRENT_PRAYER_NAME -> currentPrayerName
                SahlPrayerStateContract.COL_IN_PRAYER_WINDOW -> inPrayerWindow
                SahlPrayerStateContract.COL_TIME_OF_DAY_PERIOD -> timeOfDayPeriod
                SahlPrayerStateContract.COL_IS_FRIDAY -> isFriday
                SahlPrayerStateContract.COL_GENTLE_REMEMBRANCE_ENABLED -> gentleRemembranceEnabled
                SahlPrayerStateContract.COL_UPDATED_AT_MS -> updatedAtMs
                SahlPrayerStateContract.COL_SEASON_KEY -> seasonKey
                SahlPrayerStateContract.COL_SEASON_LABEL -> seasonLabel
                SahlPrayerStateContract.COL_IS_FASTING_SUNNAH_TOMORROW -> isFastingSunnahTomorrow
                SahlPrayerStateContract.COL_HIJRI_DAY -> hijriDay
                SahlPrayerStateContract.COL_HIJRI_MONTH -> hijriMonth
                SahlPrayerStateContract.COL_HIJRI_YEAR -> hijriYear
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    companion object {
        private val SLOT_NAMES = arrayOf(
            SahlPrayerStateContract.PRAYER_FAJR,
            SahlPrayerStateContract.PRAYER_SUNRISE,
            SahlPrayerStateContract.PRAYER_DHUHR,
            SahlPrayerStateContract.PRAYER_ASR,
            SahlPrayerStateContract.PRAYER_MAGHRIB,
            SahlPrayerStateContract.PRAYER_ISHA,
        )

        private data class Slot(val index: Int, val time: ZonedDateTime)

        fun compute(
            now: ZonedDateTime,
            yesterdayTimes: List<ZonedDateTime>,
            todayTimes: List<ZonedDateTime>,
            tomorrowTimes: List<ZonedDateTime>,
            gentleRemembranceEnabled: Boolean,
            hijriOffsetDays: Int = 0,
            isArabicLabel: Boolean = true,
        ): SahlPrayerState {
            require(yesterdayTimes.size == 6 && todayTimes.size == 6 && tomorrowTimes.size == 6) {
                "Each day schedule must contain 6 slots (Fajr, Sunrise, Dhuhr, Asr, Maghrib, Isha)"
            }

            val timeline = ArrayList<Slot>(18)
            for (day in arrayOf(yesterdayTimes, todayTimes, tomorrowTimes)) {
                for (i in 0..5) {
                    timeline.add(Slot(i, day[i]))
                }
            }
            timeline.sortBy { it.time }

            var currentSlot: Slot = timeline.first()
            var nextSlot: Slot = timeline.last()
            for (slot in timeline) {
                if (!slot.time.isAfter(now)) {
                    currentSlot = slot
                } else {
                    nextSlot = slot
                    break
                }
            }

            val inWindow = timeline.any { slot ->
                slot.index != 1 &&
                    !now.isBefore(slot.time) &&
                    !now.isAfter(slot.time.plusMinutes(SahlPrayerStateContract.PRAYER_WINDOW_MINUTES))
            }

            val period = when (currentSlot.index) {
                0, 1 -> SahlPrayerStateContract.PERIOD_MORNING
                2 -> SahlPrayerStateContract.PERIOD_AFTERNOON
                3 -> SahlPrayerStateContract.PERIOD_EVENING
                else -> SahlPrayerStateContract.PERIOD_NIGHT
            }

            val todayMaghrib = todayTimes[4]
            val dow = now.toLocalDate().dayOfWeek
            val isFriday = (dow == DayOfWeek.THURSDAY && !now.isBefore(todayMaghrib)) ||
                (dow == DayOfWeek.FRIDAY && now.isBefore(todayMaghrib))

            val season = SeasonalWorship.evaluate(now, todayMaghrib, hijriOffsetDays)

            return SahlPrayerState(
                nextPrayerName = SLOT_NAMES[nextSlot.index],
                nextPrayerEpochMs = nextSlot.time.toInstant().toEpochMilli(),
                currentPrayerName = SLOT_NAMES[currentSlot.index],
                inPrayerWindow = if (inWindow) 1 else 0,
                timeOfDayPeriod = period,
                isFriday = if (isFriday) 1 else 0,
                gentleRemembranceEnabled = if (gentleRemembranceEnabled) 1 else 0,
                updatedAtMs = now.toInstant().toEpochMilli(),
                seasonKey = season.key,
                seasonLabel = if (isArabicLabel) season.labelAr else season.labelEn,
                isFastingSunnahTomorrow = if (season.fastingTomorrow != null) 1 else 0,
                hijriDay = season.hijri.day,
                hijriMonth = season.hijri.month,
                hijriYear = season.hijri.year,
            )
        }

        fun fromPrefs(prefs: Prefs, now: ZonedDateTime = ZonedDateTime.now(prefs.zone)): SahlPrayerState {
            val today = now.toLocalDate()
            return compute(
                now = now,
                yesterdayTimes = prefs.times(today.minusDays(1)),
                todayTimes = prefs.times(today),
                tomorrowTimes = prefs.times(today.plusDays(1)),
                gentleRemembranceEnabled = prefs.gentleRemembranceEnabled,
                hijriOffsetDays = prefs.hijriOffset,
                isArabicLabel = prefs.lang != "en",
            )
        }
    }
}

/**
 * Sahl Union ContentProvider for Sahl Adhan (signature-protected, local-only, zero-battery):
 * - content://com.sahl.adhan.union/prayer_state -> live prayer context (requires com.sahl.permission.UNION_READ)
 * - content://com.sahl.adhan.union/prayers      -> today & tomorrow fard times for SahlPhone
 * - content://com.sahl.adhan.union/location     -> synced city & coordinates for SahlQibla
 */
class SahlPrayerStateProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val c = context ?: return null
        return when (uri.path) {
            "/${SahlPrayerStateContract.PATH_PRAYER_STATE}" -> try {
                val prefs = Prefs(c)
                val now = nowProvider?.invoke(prefs.zone) ?: ZonedDateTime.now(prefs.zone)
                val state = SahlPrayerState.fromPrefs(prefs, now)
                state.toCursor(projection).apply {
                    setNotificationUri(c.contentResolver, SahlPrayerStateContract.CONTENT_URI)
                }
            } catch (_: Exception) {
                null
            }
            "/prayers" -> UnionProvider.queryPrayers(c)
            "/location" -> UnionProvider.queryLocation(c)
            else -> null
        }
    }

    override fun getType(uri: Uri): String? = when (uri.path) {
        "/${SahlPrayerStateContract.PATH_PRAYER_STATE}" -> "vnd.android.cursor.item/vnd.com.sahl.adhan.prayer_state"
        "/prayers" -> "vnd.android.cursor.dir/vnd.com.sahl.adhan.prayers"
        "/location" -> "vnd.android.cursor.item/vnd.com.sahl.adhan.location"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        @Volatile
        internal var nowProvider: ((ZoneId) -> ZonedDateTime)? = null

        /**
         * Notifies local Sahl Union observers & signature-gated broadcast listeners with zero extra alarms.
         */
        @JvmStatic
        fun notifyStateChanged(ctx: Context) {
            val app = ctx.applicationContext ?: ctx
            runCatching {
                app.contentResolver?.notifyChange(SahlPrayerStateContract.CONTENT_URI, null)
            }
            runCatching {
                app.sendBroadcast(
                    Intent(SahlPrayerStateContract.ACTION_PRAYER_STATE_CHANGED),
                    SahlPrayerStateContract.PERMISSION_UNION_READ,
                )
            }
        }
    }
}
