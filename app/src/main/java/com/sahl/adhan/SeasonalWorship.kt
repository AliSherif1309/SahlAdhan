package com.sahl.adhan

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.icu.util.IslamicCalendar
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Calendar
import java.util.Date

/**
 * Seasonal Worship Engine (مواسم الطاعة):
 * - Exact Umm al-Qura Hijri calendar via android.icu.util.IslamicCalendar (API 24+, minSdk 26)
 * - Friday Mode (Thursday Maghrib -> Friday Maghrib): Al-Kahf toggle, Salawat counter, checklist
 * - Sunnah Fasting Radar: White Days (13-15), Mon/Thu, Arafah (9/12), Tasu'a & Ashura (9-10/1),
 *   First 10 Days of Dhul-Hijjah, Six Days of Shawwal
 * - Ramadan & Personal Quran Khatmah Tracker (1x / 2x / 3x = 604 pages * N)
 */
object SeasonalWorship {
    const val QURAN_PAGES = 604
    const val RAMADAN_DAYS = 30
    const val PRAYERS_PER_DAY = 5

    // Season keys for Sahl Union
    const val SEASON_NONE = "NONE"
    const val SEASON_FRIDAY = "FRIDAY"
    const val SEASON_RAMADAN = "RAMADAN"
    const val SEASON_DHUL_HIJJAH_TEN = "DHUL_HIJJAH_TEN"
    const val SEASON_ARAFAH = "ARAFAH"
    const val SEASON_EID_ADHA = "EID_ADHA"
    const val SEASON_EID_FITR = "EID_FITR"
    const val SEASON_SHAWWAL_SIX = "SHAWWAL_SIX"
    const val SEASON_ASHURA = "ASHURA"
    const val SEASON_TASUA = "TASUA"
    const val SEASON_WHITE_DAYS = "WHITE_DAYS"
    const val SEASON_MON_THU = "MON_THU"

    data class HijriDate(val day: Int, val month: Int, val year: Int)

    data class FastingReason(val key: String, val labelAr: String, val labelEn: String)

    data class SeasonInfo(
        val key: String,
        val labelAr: String,
        val labelEn: String,
        val hijri: HijriDate,
        val isFridayWindow: Boolean,
        val isRamadan: Boolean,
        val fastingTomorrow: FastingReason?,
    )

    data class KhatmahPlan(
        val targetCount: Int,
        val totalPages: Int,
        val pagesPerDay: Int,
        val pagesPerPrayer: Int,
    )

    /** Converts a Gregorian [LocalDate] (+ optional [offsetDays]) using exact Umm al-Qura calendar. */
    fun ummAlQuraDate(date: LocalDate, offsetDays: Int = 0): HijriDate {
        val shifted = date.plusDays(offsetDays.toLong())
        return try {
            val cal = IslamicCalendar()
            cal.calculationType = IslamicCalendar.CalculationType.ISLAMIC_UMALQURA
            cal.set(IslamicCalendar.YEAR, shifted.year)
            // Use millis conversion from GregorianCalendar to avoid mixing calendar fields
            val g = java.util.GregorianCalendar(shifted.year, shifted.monthValue - 1, shifted.dayOfMonth, 12, 0, 0)
            cal.timeInMillis = g.timeInMillis
            HijriDate(
                day = cal.get(IslamicCalendar.DAY_OF_MONTH),
                month = cal.get(IslamicCalendar.MONTH) + 1, // 0-based -> 1-based
                year = cal.get(IslamicCalendar.YEAR),
            )
        } catch (_: Throwable) {
            // Pure fallback via java.time.chrono.HijrahDate if ICU ever throws in a minimal runtime
            val hd = java.time.chrono.HijrahDate.from(shifted)
            HijriDate(
                day = hd.get(java.time.temporal.ChronoField.DAY_OF_MONTH),
                month = hd.get(java.time.temporal.ChronoField.MONTH_OF_YEAR),
                year = hd.get(java.time.temporal.ChronoField.YEAR),
            )
        }
    }

    /** True from Thursday Maghrib through Friday before Maghrib. */
    fun isInFridayWindow(now: ZonedDateTime, todayMaghrib: ZonedDateTime): Boolean {
        val dow = now.toLocalDate().dayOfWeek
        return (dow == DayOfWeek.THURSDAY && !now.isBefore(todayMaghrib)) ||
            (dow == DayOfWeek.FRIDAY && now.isBefore(todayMaghrib))
    }

    /** Returns the highest-priority Sunnah fasting reason for [date], or null if none / forbidden (Eid). */
    fun fastingReasonFor(date: LocalDate, hijri: HijriDate): FastingReason? {
        // Forbidden days: Eid al-Fitr (10/1) and Eid al-Adha (12/10) and Days of Tashreeq (12/11-13)
        if ((hijri.month == 10 && hijri.day == 1) ||
            (hijri.month == 12 && hijri.day in 10..13)
        ) {
            return null
        }
        // Obligatory fast: Ramadan (month 9) — not marked as voluntary Sunnah fasting
        if (hijri.month == 9) return null

        return when {
            hijri.month == 12 && hijri.day == 9 ->
                FastingReason(SEASON_ARAFAH, "يوم عرفة", "Day of Arafah")
            hijri.month == 1 && hijri.day == 10 ->
                FastingReason(SEASON_ASHURA, "يوم عاشوراء", "Day of Ashura")
            hijri.month == 1 && hijri.day == 9 ->
                FastingReason(SEASON_TASUA, "يوم تاسوعاء", "Day of Tasu'a")
            hijri.month == 12 && hijri.day in 1..8 ->
                FastingReason(SEASON_DHUL_HIJJAH_TEN, "عشر ذي الحجة", "First 10 of Dhul-Hijjah")
            hijri.day in 13..15 ->
                FastingReason(SEASON_WHITE_DAYS, "الأيام البيض", "White Days")
            date.dayOfWeek == DayOfWeek.MONDAY ->
                FastingReason(SEASON_MON_THU, "صيام الإثنين", "Monday Fast")
            date.dayOfWeek == DayOfWeek.THURSDAY ->
                FastingReason(SEASON_MON_THU, "صيام الخميس", "Thursday Fast")
            hijri.month == 10 && hijri.day in 2..30 ->
                FastingReason(SEASON_SHAWWAL_SIX, "ست من شوال", "Six of Shawwal")
            else -> null
        }
    }

    fun evaluate(
        now: ZonedDateTime,
        todayMaghrib: ZonedDateTime,
        hijriOffsetDays: Int = 0,
    ): SeasonInfo {
        val today = now.toLocalDate()
        val hijri = ummAlQuraDate(today, hijriOffsetDays)
        val tomorrow = today.plusDays(1)
        val tomorrowHijri = ummAlQuraDate(tomorrow, hijriOffsetDays)
        val isFri = isInFridayWindow(now, todayMaghrib)
        val isRamadan = hijri.month == 9
        val fastTomorrow = fastingReasonFor(tomorrow, tomorrowHijri)

        val (key, labelAr, labelEn) = when {
            hijri.month == 12 && hijri.day == 9 -> Triple(SEASON_ARAFAH, "يوم عرفة", "Day of Arafah")
            hijri.month == 12 && hijri.day == 10 -> Triple(SEASON_EID_ADHA, "عيد الأضحى", "Eid al-Adha")
            hijri.month == 10 && hijri.day == 1 -> Triple(SEASON_EID_FITR, "عيد الفطر", "Eid al-Fitr")
            hijri.month == 1 && hijri.day == 10 -> Triple(SEASON_ASHURA, "يوم عاشوراء", "Day of Ashura")
            hijri.month == 1 && hijri.day == 9 -> Triple(SEASON_TASUA, "يوم تاسوعاء", "Day of Tasu'a")
            isRamadan -> Triple(SEASON_RAMADAN, "رمضان المبارك", "Blessed Ramadan")
            hijri.month == 12 && hijri.day in 1..9 -> Triple(SEASON_DHUL_HIJJAH_TEN, "عشر ذي الحجة", "First 10 of Dhul-Hijjah")
            isFri -> Triple(SEASON_FRIDAY, "يوم الجمعة", "Blessed Friday")
            hijri.day in 13..15 -> Triple(SEASON_WHITE_DAYS, "الأيام البيض", "White Days")
            hijri.month == 10 && hijri.day in 2..30 -> Triple(SEASON_SHAWWAL_SIX, "ست من شوال", "Six of Shawwal")
            today.dayOfWeek == DayOfWeek.MONDAY || today.dayOfWeek == DayOfWeek.THURSDAY ->
                Triple(SEASON_MON_THU, "الإثنين والخميس", "Mon / Thu Sunnah")
            else -> Triple(SEASON_NONE, "لا موسم خاص", "Regular Day")
        }

        return SeasonInfo(
            key = key,
            labelAr = labelAr,
            labelEn = labelEn,
            hijri = hijri,
            isFridayWindow = isFri,
            isRamadan = isRamadan,
            fastingTomorrow = fastTomorrow,
        )
    }

    /** Calculates Khatmah page plan for [targetCount] (1x / 2x / 3x) over 30 days & 5 prayers/day. */
    fun khatmahPlan(targetCount: Int): KhatmahPlan {
        val target = targetCount.coerceIn(1, 3)
        val total = QURAN_PAGES * target
        val perDay = (total + RAMADAN_DAYS - 1) / RAMADAN_DAYS
        val perPrayer = (total + (RAMADAN_DAYS * PRAYERS_PER_DAY) - 1) / (RAMADAN_DAYS * PRAYERS_PER_DAY)
        return KhatmahPlan(
            targetCount = target,
            totalPages = total,
            pagesPerDay = perDay,
            pagesPerPrayer = perPrayer,
        )
    }

    /** Weekly reset key for Friday items (anchors to the Friday of this week). */
    fun fridayWeekKey(date: LocalDate): String {
        var d = date
        if (d.dayOfWeek == DayOfWeek.THURSDAY) d = d.plusDays(1)
        while (d.dayOfWeek != DayOfWeek.FRIDAY) d = d.minusDays(1)
        return d.toString()
    }

    // --- Pure-platform UI Bottom Sheet ---

    fun showSheet(activity: Activity) {
        val prefs = Prefs(activity)
        val isAr = Names.isArabic(activity)
        val useArabic = prefs.useArabicNumerals
        fun fmtNum(s: String) = NumeralFormatter.formatDigits(s, useArabic)
        val dp = activity.resources.displayMetrics.density
        val today = LocalDate.now(prefs.zone)
        val now = ZonedDateTime.now(prefs.zone)
        val maghrib = prefs.times(today)[4]
        val info = evaluate(now, maghrib, prefs.hijriOffset)
        val weekKey = fridayWeekKey(today)

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Current Season Hero Banner
        val seasonBanner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(activity.getColor(R.color.emerald), activity.getColor(R.color.emerald_dark)),
            ).apply { cornerRadius = 16 * dp }
        }
        val seasonTitle = if (isAr) info.labelAr else info.labelEn
        seasonBanner.addView(SahlUi.text(activity, seasonTitle, 17f, 0xFFFFFFFF.toInt(), true))
        val hijriStr = fmtNum("${info.hijri.day} / ${info.hijri.month} / ${info.hijri.year} H")
        seasonBanner.addView(SahlUi.text(activity, hijriStr, 12.5f, 0xFFD9ECE5.toInt()))
        info.fastingTomorrow?.let { fast ->
            val fLabel = if (isAr) fast.labelAr else fast.labelEn
            seasonBanner.addView(
                SahlUi.statusPill(
                    activity,
                    activity.getString(R.string.season_fast_tomorrow_badge, fLabel),
                    0x33F5C84C,
                    0xFFFFFFFF.toInt(),
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                        topMargin = (8 * dp).toInt()
                    }
                },
            )
        }
        content.addView(seasonBanner, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        fun sectionHeader(res: Int) {
            content.addView(
                SahlUi.text(
                    activity,
                    activity.getString(res),
                    14f,
                    activity.getColor(R.color.gold),
                    true,
                ).apply {
                    setPadding(0, (14 * dp).toInt(), 0, (6 * dp).toInt())
                },
            )
        }

        // --- Friday Mode Section ---
        sectionHeader(R.string.season_friday_section)
        val kahfRow = SahlUi.SahlToggleRow(
            ctx = activity,
            label = activity.getString(R.string.season_kahf_toggle),
            checked = prefs.isFridayKahfDone(weekKey),
            textSizeSp = 14.5f,
            subtitle = activity.getString(R.string.season_hour_of_acceptance),
        ) { on ->
            prefs.setFridayKahfDone(weekKey, on)
        }
        content.addView(kahfRow)

        val salawatRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val salawatLabel = SahlUi.text(
            activity,
            fmtNum(activity.getString(R.string.season_salawat_count, prefs.getFridaySalawat(weekKey))),
            14f,
            activity.getColor(R.color.text),
            true,
        )
        salawatRow.addView(salawatLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        salawatRow.addView(
            SahlUi.pillButton(
                activity,
                activity.getString(R.string.season_salawat_tap),
                primary = true,
                compact = true,
            ) {
                val next = prefs.getFridaySalawat(weekKey) + 1
                prefs.setFridaySalawat(weekKey, next)
                salawatLabel.text = fmtNum(activity.getString(R.string.season_salawat_count, next))
                AdhkarTab.vibrateTick(activity)
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        content.addView(salawatRow)

        // Early Jumu'ah checklist (compact)
        val jumuahItems = listOf(
            "ghusl" to R.string.season_check_ghusl,
            "perfume" to R.string.season_check_perfume,
            "early" to R.string.season_check_early,
        )
        jumuahItems.forEach { (key, labelRes) ->
            content.addView(
                SahlUi.SahlToggleRow(
                    ctx = activity,
                    label = activity.getString(labelRes),
                    checked = prefs.isJumuahCheckDone(weekKey, key),
                    textSizeSp = 13.5f,
                ) { on ->
                    prefs.setJumuahCheckDone(weekKey, key, on)
                },
            )
        }

        // --- Sunnah Fasting Radar ---
        sectionHeader(R.string.season_fasting_section)
        val upcomingFasts = (0L..14L).mapNotNull { offset ->
            val d = today.plusDays(offset)
            val h = ummAlQuraDate(d, prefs.hijriOffset)
            val r = fastingReasonFor(d, h) ?: return@mapNotNull null
            Triple(d, h, r)
        }.take(4)

        if (upcomingFasts.isEmpty()) {
            content.addView(
                SahlUi.text(activity, activity.getString(R.string.season_no_fast_soon), 13f, activity.getColor(R.color.sub)),
            )
        } else {
            upcomingFasts.forEach { (d, h, r) ->
                val dayName = if (d == today) activity.getString(R.string.today)
                else if (d == today.plusDays(1)) activity.getString(R.string.tomorrow)
                else d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, activity.resources.configuration.locales[0])
                val rLabel = if (isAr) r.labelAr else r.labelEn
                val line = fmtNum("$dayName · $rLabel (${h.day}/${h.month})")
                content.addView(
                    SahlUi.text(activity, line, 13.5f, activity.getColor(R.color.text)).apply {
                        setPadding(0, (3 * dp).toInt(), 0, (3 * dp).toInt())
                    },
                )
            }
        }
        content.addView(
            SahlUi.SahlToggleRow(
                ctx = activity,
                label = activity.getString(R.string.season_fast_reminder_toggle),
                checked = prefs.opt("fast_seasons"),
                textSizeSp = 14f,
            ) { on ->
                prefs.setOpt("fast_seasons", on)
                Scheduler.scheduleAll(activity)
            },
        )

        // --- Ramadan / Personal Quran Khatmah Tracker ---
        sectionHeader(R.string.season_khatmah_section)
        val targetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val targetBtns = mutableListOf<LinearLayout>()
        val planLabel = SahlUi.text(activity, "", 13f, activity.getColor(R.color.sub))
        val progressLabel = SahlUi.text(activity, "", 14f, activity.getColor(R.color.emerald), true)
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(activity.getColor(R.color.gold))
        }
        val prayerLogRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = (8 * dp).toInt()
            }
        }

        fun refreshKhatmah() {
            val plan = khatmahPlan(prefs.khatmahTarget)
            val pagesRead = prefs.khatmahPagesRead.coerceIn(0, plan.totalPages)
            targetBtns.forEachIndexed { idx, btn ->
                SahlUi.stylePillButton(btn, prefs.khatmahTarget == idx + 1)
            }
            planLabel.text = fmtNum(
                activity.getString(R.string.season_khatmah_plan, plan.pagesPerPrayer, plan.pagesPerDay),
            )
            progressLabel.text = fmtNum(
                activity.getString(R.string.season_khatmah_progress, pagesRead, plan.totalPages),
            )
            progressBar.max = plan.totalPages
            progressBar.progress = pagesRead
        }

        for (t in 1..3) {
            val btn = SahlUi.pillButton(
                activity,
                fmtNum("${t}×"),
                primary = prefs.khatmahTarget == t,
                compact = true,
            ) {
                prefs.khatmahTarget = t
                refreshKhatmah()
            }
            targetBtns.add(btn)
            targetRow.addView(
                btn,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (t < 3) marginEnd = (6 * dp).toInt()
                },
            )
        }
        content.addView(targetRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(planLabel.apply { setPadding(0, (6 * dp).toInt(), 0, (4 * dp).toInt()) })
        content.addView(progressLabel)
        content.addView(progressBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = (4 * dp).toInt()
        })

        // 1-tap log per prayer
        val shortPrayerNames = listOf(R.string.fajr, R.string.dhuhr, R.string.asr, R.string.maghrib, R.string.isha)
        shortPrayerNames.forEachIndexed { idx, res ->
            val btn = SahlUi.pillButton(activity, activity.getString(res), compact = true) {
                val plan = khatmahPlan(prefs.khatmahTarget)
                prefs.khatmahPagesRead = (prefs.khatmahPagesRead + plan.pagesPerPrayer).coerceAtMost(plan.totalPages)
                AdhkarTab.vibrateTick(activity)
                refreshKhatmah()
            }
            prayerLogRow.addView(
                btn,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (idx < shortPrayerNames.lastIndex) marginEnd = (3 * dp).toInt()
                },
            )
        }
        content.addView(prayerLogRow)
        content.addView(
            SahlUi.pillButton(activity, activity.getString(R.string.season_khatmah_reset), compact = true) {
                prefs.khatmahPagesRead = 0
                refreshKhatmah()
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = (8 * dp).toInt() },
        )
        refreshKhatmah()

        SahlUi.sahlBottomSheet(
            activity,
            activity.getString(R.string.season_sheet_title),
            content,
            activity.getString(R.string.tools_close),
        )
    }
}
