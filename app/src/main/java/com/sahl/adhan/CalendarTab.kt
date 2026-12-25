package com.sahl.adhan

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoField

/**
 * Monthly Prayer Timetable + Hijri Occasions + Share tab.
 */
object CalendarTab {
    fun render(
        act: Activity,
        body: LinearLayout,
        prefs: Prefs,
        dp: Float,
        font: Typeface?,
        month: YearMonth,
        onChangeMonth: (YearMonth) -> Unit,
    ) {
        fun c(id: Int) = act.getColor(id)
        val ar = Names.isArabic(act)
        val loc = act.resources.configuration.locales[0]
        val today = ZonedDateTime.now(prefs.zone).toLocalDate()

        fun txt(s: String, sz: Float, col: Int, bold: Boolean = false) = SahlUi.text(act, s, sz, col, bold)
        fun card(): LinearLayout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { setColor(c(R.color.card)); cornerRadius = 18 * dp }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() }
            body.addView(this)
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
        val useArabic = prefs.useArabicNumerals
        Widgets.arabicNumerals = useArabic
        fun fmtNum(s: String) = NumeralFormatter.formatDigits(s, useArabic)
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

        navCard.addView(
            SahlUi.pillButton(act, act.getString(R.string.share_month), iconRes = R.drawable.ic_share, primary = false) {
                shareMonth(act, prefs, month)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() },
        )

        // Occasions in this month
        val occasions = mutableListOf<String>()
        for (dom in 1..month.lengthOfMonth()) {
            val d = month.atDay(dom)
            val hd = prefs.hijriDate(d)
            val hm = hd.get(ChronoField.MONTH_OF_YEAR)
            val hday = hd.get(ChronoField.DAY_OF_MONTH)
            val tag = when {
                hm == 9 && hday == 1 -> act.getString(R.string.occ_ramadan)
                hm == 10 && hday == 1 -> act.getString(R.string.occ_eid_fitr)
                hm == 12 && hday == 9 -> act.getString(R.string.occ_arafah)
                hm == 12 && hday == 10 -> act.getString(R.string.occ_eid_adha)
                hm == 1 && hday == 10 -> act.getString(R.string.occ_ashura)
                else -> null
            }
            if (tag != null) occasions += fmtNum("${d.dayOfMonth}: $tag")
        }
        if (occasions.isNotEmpty()) {
            navCard.addView(txt(occasions.joinToString(" · "), 12f, c(R.color.gold), true).apply {
                gravity = Gravity.CENTER
                setPadding(0, (6 * dp).toInt(), 0, 0)
            })
        }

        // Timetable grid card
        val gridCard = card()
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
            val row = LinearLayout(act).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding((2 * dp).toInt(), (5 * dp).toInt(), (2 * dp).toInt(), (5 * dp).toInt())
                if (isToday) {
                    background = GradientDrawable().apply { setColor(0x220B5D4B); cornerRadius = 8 * dp }
                } else if (isWhite || isFri) {
                    background = GradientDrawable().apply { setColor(0x12D4AF37); cornerRadius = 8 * dp }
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
