package com.sahl.adhan

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoField
import java.time.temporal.ChronoUnit

/**
 * Interactive Monthly Prayer Timetable + Hijri Occasions Countdown + Share tab.
 */
object CalendarTab {
    data class UpcomingOccasion(val nameRes: Int, val date: LocalDate, val daysUntil: Long)

    fun occasionResFor(hijriMonth: Int, hijriDay: Int): Int? = when {
        hijriMonth == 1 && hijriDay == 1 -> R.string.occ_new_year
        hijriMonth == 1 && hijriDay == 10 -> R.string.occ_ashura
        hijriMonth == 9 && hijriDay == 1 -> R.string.occ_ramadan
        hijriMonth == 10 && hijriDay == 1 -> R.string.occ_eid_fitr
        hijriMonth == 12 && hijriDay == 9 -> R.string.occ_arafah
        hijriMonth == 12 && hijriDay == 10 -> R.string.occ_eid_adha
        else -> null
    }

    fun nextUpcomingOccasion(prefs: Prefs, today: LocalDate): UpcomingOccasion? {
        for (offset in 0L..365L) {
            val d = today.plusDays(offset)
            val hd = prefs.hijriDate(d)
            val res = occasionResFor(hd.get(ChronoField.MONTH_OF_YEAR), hd.get(ChronoField.DAY_OF_MONTH))
            if (res != null) return UpcomingOccasion(res, d, ChronoUnit.DAYS.between(today, d))
        }
        return null
    }

    fun render(
        act: Activity,
        body: LinearLayout,
        prefs: Prefs,
        dp: Float,
        @Suppress("UNUSED_PARAMETER") font: Typeface?,
        month: YearMonth,
        onChangeMonth: (YearMonth) -> Unit,
        onSelectDay: ((LocalDate) -> Unit)? = null,
    ) {
        fun c(id: Int) = act.getColor(id)
        val loc = act.resources.configuration.locales[0]
        val today = ZonedDateTime.now(prefs.zone).toLocalDate()
        val currentYm = YearMonth.from(today)

        fun txt(s: String, sz: Float, col: Int, bold: Boolean = false) = SahlUi.text(act, s, sz, col, bold)
        fun card(): LinearLayout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { setColor(c(R.color.card)); cornerRadius = 18 * dp }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() }
            body.addView(this)
        }

        val useArabic = prefs.useArabicNumerals
        Widgets.arabicNumerals = useArabic
        fun fmtNum(s: String) = NumeralFormatter.formatDigits(s, useArabic)

        // Upcoming Islamic Occasion Countdown banner
        nextUpcomingOccasion(prefs, today)?.let { occ ->
            val occCard = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(c(R.color.emerald), c(R.color.emerald_dark)),
                ).apply { cornerRadius = 18 * dp }
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                setOnClickListener {
                    val ym = YearMonth.from(occ.date)
                    if (ym != month) onChangeMonth(ym)
                }
            }
            occCard.addView(
                SahlUi.iconView(act, R.drawable.ic_moon, 22, c(R.color.gold)).apply {
                    layoutParams = LinearLayout.LayoutParams((22 * dp).toInt(), (22 * dp).toInt()).apply {
                        marginEnd = (10 * dp).toInt()
                    }
                }
            )
            val occName = act.getString(occ.nameRes)
            val titleText = if (occ.daysUntil == 0L) {
                act.getString(R.string.occ_today_banner, occName)
            } else {
                fmtNum(act.getString(R.string.occ_next_countdown, occName, occ.daysUntil.toInt()))
            }
            val dateSub = fmtNum(
                occ.date.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", loc)) +
                    " · " + prefs.hijriDate(occ.date).format(DateTimeFormatter.ofPattern("d MMMM yyyy", loc))
            )
            occCard.addView(
                LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(txt(titleText, 14.5f, 0xFFFFFFFF.toInt(), true))
                    addView(txt(dateSub, 12f, 0xFFD9ECE5.toInt()))
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            body.addView(occCard)
        }

        // Month navigation card
        val navCard = card()
        val nav = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
        nav.addView(
            SahlUi.iconButton(act, R.drawable.ic_arrow_back, act.getString(R.string.prev_month)) {
                onChangeMonth(month.minusMonths(1))
            },
            LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()),
        )
        val monthTitle = fmtNum(month.atDay(1).format(DateTimeFormatter.ofPattern("MMMM yyyy", loc)))
        val hStart = prefs.hijriDate(month.atDay(1)).format(DateTimeFormatter.ofPattern("MMMM", loc))
        val hEnd = fmtNum(prefs.hijriDate(month.atEndOfMonth()).format(DateTimeFormatter.ofPattern("MMMM yyyy", loc)))
        val hRange = if (hStart == hEnd.substringBefore(" ")) hEnd else "$hStart – $hEnd"
        nav.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(txt(monthTitle, 17f, c(R.color.text), true).apply { gravity = Gravity.CENTER })
            addView(txt(hRange, 12f, c(R.color.sub)).apply { gravity = Gravity.CENTER })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        nav.addView(
            SahlUi.iconButton(act, R.drawable.ic_arrow_forward, act.getString(R.string.next_month)) {
                onChangeMonth(month.plusMonths(1))
            },
            LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()),
        )
        navCard.addView(nav)

        val actionsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() }
        }
        if (month != currentYm) {
            actionsRow.addView(
                SahlUi.pillButton(act, act.getString(R.string.cal_jump_today), iconRes = R.drawable.ic_calendar, primary = true, compact = true) {
                    onChangeMonth(currentYm)
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
            )
        }
        actionsRow.addView(
            SahlUi.pillButton(act, act.getString(R.string.share_month), iconRes = R.drawable.ic_share, primary = false, compact = month != currentYm) {
                shareMonth(act, prefs, month)
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
        )
        actionsRow.addView(
            SahlUi.pillButton(act, act.getString(R.string.season_sheet_title), iconRes = R.drawable.ic_moon, primary = false, compact = true) {
                SeasonalWorship.showSheet(act)
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        navCard.addView(actionsRow)

        // Occasions in this month
        val occasions = mutableListOf<String>()
        for (dom in 1..month.lengthOfMonth()) {
            val d = month.atDay(dom)
            val hd = prefs.hijriDate(d)
            val res = occasionResFor(hd.get(ChronoField.MONTH_OF_YEAR), hd.get(ChronoField.DAY_OF_MONTH))
            if (res != null) occasions += fmtNum("${d.dayOfMonth}: ${act.getString(res)}")
        }
        if (occasions.isNotEmpty()) {
            navCard.addView(txt(occasions.joinToString(" · "), 12f, c(R.color.gold), true).apply {
                gravity = Gravity.CENTER
                setPadding(0, (8 * dp).toInt(), 0, 0)
            })
        }

        // Timetable grid card
        val gridCard = card()
        gridCard.addView(txt(act.getString(R.string.cal_legend), 11f, c(R.color.sub)).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (6 * dp).toInt())
        })
        val hdr = LinearLayout(act).apply { setPadding(0, 0, 0, (6 * dp).toInt()) }
        val cols = listOf(
            act.getString(R.string.col_day),
            act.getString(R.string.fajr),
            act.getString(R.string.sunrise),
            act.getString(R.string.dhuhr),
            act.getString(R.string.asr),
            act.getString(R.string.maghrib),
            act.getString(R.string.isha),
        )
        cols.forEachIndexed { idx, label ->
            hdr.addView(txt(label, 11f, c(R.color.gold), true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            }, LinearLayout.LayoutParams(0, -2, if (idx == 0) 1.3f else 1f))
        }
        gridCard.addView(hdr)

        for (dom in 1..month.lengthOfMonth()) {
            val d = month.atDay(dom)
            val times = prefs.times(d)
            val hd = prefs.hijriDate(d)
            val hDay = hd.get(ChronoField.DAY_OF_MONTH)
            val isToday = d == today
            val isWhite = hDay in 13..15
            val isFri = d.dayOfWeek == java.time.DayOfWeek.FRIDAY
            val rowBgColor = when {
                isToday -> 0x220B5D4B
                isWhite || isFri -> 0x12D4AF37
                else -> android.graphics.Color.TRANSPARENT
            }
            val row = LinearLayout(act).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding((2 * dp).toInt(), (6 * dp).toInt(), (2 * dp).toInt(), (6 * dp).toInt())
                background = SahlUi.rippleSurface(
                    bgColor = rowBgColor,
                    rippleColor = 0x1A0B5D4B,
                    cornerRadiusPx = 8 * dp,
                )
                if (onSelectDay != null) {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onSelectDay(d) }
                }
            }
            val dayCol = if (isToday) c(R.color.emerald) else if (isWhite) c(R.color.gold) else c(R.color.text)
            val dayCell = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(txt(fmtNum("${d.dayOfMonth}/$hDay"), 11f, dayCol, isToday || isWhite).apply {
                    gravity = Gravity.CENTER; maxLines = 1
                })
                if (isWhite) {
                    addView(
                        SahlUi.iconView(act, R.drawable.ic_white_day, 7, c(R.color.gold)).apply {
                            layoutParams = LinearLayout.LayoutParams((7 * dp).toInt(), (7 * dp).toInt()).apply {
                                marginStart = (2 * dp).toInt()
                            }
                        },
                    )
                }
            }
            row.addView(dayCell, LinearLayout.LayoutParams(0, -2, 1.3f))
            for (k in 0..5) {
                row.addView(txt(Widgets.fmt(times[k], useArabic), 11f, if (isToday) c(R.color.emerald) else c(R.color.text), isToday).apply {
                    gravity = Gravity.CENTER; maxLines = 1
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            gridCard.addView(row)
        }
    }

    private fun shareMonth(act: Activity, prefs: Prefs, month: YearMonth) {
        val loc = act.resources.configuration.locales[0]
        val useArabic = prefs.useArabicNumerals
        fun fmtNum(s: String) = NumeralFormatter.formatDigits(s, useArabic)
        val cityName = prefs.city.let { if (Names.isArabic(act)) it.ar else it.en }
        val sb = StringBuilder()
        sb.append(act.getString(R.string.app_name)).append(" — ").append(cityName).append(" — ")
            .append(fmtNum(month.atDay(1).format(DateTimeFormatter.ofPattern("MMMM yyyy", loc)))).append("\n\n")
        for (dom in 1..month.lengthOfMonth()) {
            val d = month.atDay(dom)
            val t = prefs.times(d)
            val h = prefs.hijriDate(d).get(ChronoField.DAY_OF_MONTH)
            sb.append(fmtNum(String.format("%02d (%02d)  ", dom, h)))
                .append(t.joinToString("  ") { Widgets.fmt(it, useArabic) })
                .append("\n")
        }
        act.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sb.toString()),
            act.getString(R.string.share_month)
        ))
    }
}
