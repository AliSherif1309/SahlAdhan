package com.sahl.adhan

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.abs

/**
 * Offline Adhkar & Haptic Tasbih tab.
 */
object AdhkarTab {
    const val CAT_MORNING = "morning"
    const val CAT_EVENING = "evening"
    const val CAT_POST_SALAH = "post_salah"
    const val CAT_SLEEP = "sleep"
    const val CAT_TASBIH = "tasbih"

    private fun vibrateTick(ctx: Context) {
        try {
            val v = ctx.getSystemService(Vibrator::class.java) ?: return
            v.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    private fun vibrateMilestone(ctx: Context) {
        try {
            val v = ctx.getSystemService(Vibrator::class.java) ?: return
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 45L, 70L, 85L), -1))
        } catch (_: Exception) {}
    }

    fun render(
        act: Activity,
        body: LinearLayout,
        dp: Float,
        font: Typeface?,
        selectedCat: String,
        onSelectCat: (String) -> Unit,
    ) {
        fun c(id: Int) = act.getColor(id)
        fun txt(s: String, sz: Float, col: Int, bold: Boolean = false) = TextView(act).apply {
            text = s; textSize = sz; setTextColor(col)
            typeface = Typeface.create(font ?: Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        fun card(): LinearLayout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            background = GradientDrawable().apply { setColor(c(R.color.card)); cornerRadius = 18 * dp }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() }
            body.addView(this)
        }

        // Category pills
        val cats = listOf(
            CAT_MORNING to R.string.adhkar_morning,
            CAT_EVENING to R.string.adhkar_evening,
            CAT_POST_SALAH to R.string.adhkar_post_salah,
            CAT_SLEEP to R.string.adhkar_sleep,
            CAT_TASBIH to R.string.tasbih,
        )
        val strip = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for ((key, labelId) in cats) {
            val active = key == selectedCat
            strip.addView(TextView(act).apply {
                text = act.getString(labelId)
                textSize = 13f
                setTextColor(if (active) 0xFFFFFFFF.toInt() else c(R.color.text))
                typeface = Typeface.create(font ?: Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
                setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                background = GradientDrawable().apply {
                    setColor(if (active) c(R.color.emerald) else c(R.color.card))
                    cornerRadius = 16 * dp
                }
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (8 * dp).toInt() }
                setOnClickListener { onSelectCat(key) }
            })
        }
        strip.addView(TextView(act).apply {
            text = act.getString(R.string.ruqyah)
            textSize = 13f
            setTextColor(c(R.color.gold))
            typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.BOLD)
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(c(R.color.card))
                cornerRadius = 16 * dp
                setStroke((1 * dp).toInt(), c(R.color.gold))
            }
            setOnClickListener { act.startActivity(Intent(act, RuqyahActivity::class.java)) }
        })
        body.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        })

        if (selectedCat == CAT_TASBIH) {
            renderTasbih(act, card(), dp, font)
            return
        }

        val list = when (selectedCat) {
            CAT_EVENING -> AdhkarData.evening
            CAT_POST_SALAH -> AdhkarData.postSalah
            CAT_SLEEP -> AdhkarData.sleep
            else -> AdhkarData.morning
        }
        val p = act.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        val posKey = "adhkar_pos_$selectedCat"
        var pos = p.getInt(posKey, 0).coerceIn(0, list.lastIndex)
        var left = list[pos].times

        val progressTxt = txt("", 13f, c(R.color.sub), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
        }
        body.addView(progressTxt)
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = list.size
            progressTintList = ColorStateList.valueOf(c(R.color.gold))
        }
        body.addView(bar)

        val readerCard = card().apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable().apply {
                setColor(c(R.color.card)); cornerRadius = 20 * dp
                setStroke((1 * dp).toInt(), c(R.color.gold))
            }
        }
        val dhikrTxt = txt("", 21f, c(R.color.text)).apply { setLineSpacing(0f, 1.55f) }
        val metaTxt = txt("", 12f, c(R.color.sub)).apply { setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt()) }
        val countBtn = SahlUi.pillButton(act, "", primary = true)
        readerCard.addView(dhikrTxt)
        readerCard.addView(metaTxt)
        readerCard.addView(countBtn, LinearLayout.LayoutParams(-1, -2))

        val useArabic = Prefs(act).useArabicNumerals
        fun fmtNum(s: String) = NumeralFormatter.formatDigits(s, useArabic)

        fun showCard() {
            val item = list[pos]
            left = item.times
            dhikrTxt.text = item.text
            metaTxt.text = item.source
            progressTxt.text = fmtNum("${pos + 1} / ${list.size}")
            bar.progress = pos + 1
            SahlUi.setPillButtonText(
                countBtn,
                if (left > 1) fmtNum(act.getString(R.string.remaining_times, left)) else act.getString(R.string.done_next),
            )
            p.edit().putInt(posKey, pos).apply()
        }

        fun go(step: Int) {
            val next = (pos + step).coerceIn(0, list.lastIndex)
            if (next != pos) { pos = next; showCard() }
        }

        countBtn.setOnClickListener {
            if (left > 1) {
                left--
                vibrateTick(act)
                SahlUi.setPillButtonText(
                    countBtn,
                    if (left > 1) fmtNum(act.getString(R.string.remaining_times, left)) else act.getString(R.string.done_next),
                )
            } else {
                vibrateMilestone(act)
                go(1)
            }
        }

        val swipe = GestureDetector(act, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (abs(vx) < abs(vy) * 1.5f) return false
                go(if (vx > 0) 1 else -1)
                return true
            }
        })
        readerCard.setOnTouchListener { _, e -> swipe.onTouchEvent(e); false }

        val nav = LinearLayout(act).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() }
        }
        nav.addView(
            SahlUi.pillButton(act, act.getString(R.string.prev_card), iconRes = R.drawable.ic_arrow_back) { go(-1) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
        )
        nav.addView(
            SahlUi.pillButton(act, act.getString(R.string.next_card), iconRes = R.drawable.ic_arrow_forward, iconAfter = true) { go(1) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = (6 * dp).toInt() },
        )
        body.addView(nav)

        showCard()
    }

    private fun renderTasbih(act: Activity, card: LinearLayout, dp: Float, font: Typeface?) {
        fun c(id: Int) = act.getColor(id)
        val p = act.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        var mode = p.getInt("tasbih_mode", 0) // 0=33/33/34, 1=33, 2=100, 3=free
        var count = p.getInt("tasbih_count", 0)
        var total = p.getInt("tasbih_total", 0)

        val useArabic = Prefs(act).useArabicNumerals
        fun fmtNum(s: String) = NumeralFormatter.formatDigits(s, useArabic)

        card.gravity = Gravity.CENTER_HORIZONTAL
        val modeLabels = listOf(fmtNum("33 · 33 · 34"), fmtNum("33"), fmtNum("100"), act.getString(R.string.tasbih_free))
        val modeRow = LinearLayout(act).apply { gravity = Gravity.CENTER }
        val modeBtns = mutableListOf<TextView>()

        val phraseTxt = TextView(act).apply {
            textSize = 20f; setTextColor(c(R.color.emerald)); gravity = Gravity.CENTER
            typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.BOLD)
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val totalTxt = TextView(act).apply {
            textSize = 13f; setTextColor(c(R.color.sub)); gravity = Gravity.CENTER
            typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.NORMAL)
        }
        val tapCircle = TextView(act).apply {
            gravity = Gravity.CENTER
            textSize = 38f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c(R.color.emerald), c(R.color.emerald_dark))).apply {
                shape = GradientDrawable.OVAL
                setStroke((3 * dp).toInt(), c(R.color.gold))
            }
            layoutParams = LinearLayout.LayoutParams((180 * dp).toInt(), (180 * dp).toInt()).apply {
                topMargin = (14 * dp).toInt()
                bottomMargin = (14 * dp).toInt()
            }
        }

        fun refreshTasbih() {
            for (i in modeBtns.indices) {
                val active = i == mode
                modeBtns[i].setTextColor(if (active) 0xFFFFFFFF.toInt() else c(R.color.text))
                modeBtns[i].background = GradientDrawable().apply {
                    setColor(if (active) c(R.color.emerald) else c(R.color.bg))
                    cornerRadius = 12 * dp
                }
            }
            phraseTxt.text = when (mode) {
                0 -> when {
                    count < 33 -> "سُبْحَانَ اللَّهِ"
                    count < 66 -> "الْحَمْدُ لِلَّهِ"
                    else -> "اللَّهُ أَكْبَرُ"
                }
                1 -> fmtNum("${act.getString(R.string.tasbih)} (33)")
                2 -> fmtNum("${act.getString(R.string.tasbih)} (100)")
                else -> act.getString(R.string.tasbih_free)
            }
            val displayCount = fmtNum(when (mode) {
                0 -> when {
                    count < 33 -> "$count / 33"
                    count < 66 -> "${count - 33} / 33"
                    else -> "${count - 66} / 34"
                }
                1 -> "$count / 33"
                2 -> "$count / 100"
                else -> "$count"
            })
            tapCircle.text = displayCount
            totalTxt.text = fmtNum(act.getString(R.string.tasbih_total, total))
            p.edit().putInt("tasbih_mode", mode).putInt("tasbih_count", count).putInt("tasbih_total", total).apply()
        }

        for (i in modeLabels.indices) {
            val b = TextView(act).apply {
                text = modeLabels[i]; textSize = 12f
                typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.BOLD)
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener { mode = i; count = 0; refreshTasbih() }
            }
            modeBtns += b
            modeRow.addView(b)
        }
        card.addView(modeRow)
        card.addView(phraseTxt)
        card.addView(tapCircle)
        card.addView(totalTxt)
        card.addView(
            SahlUi.pillButton(act, act.getString(R.string.tasbih_reset), primary = false) {
                count = 0; total = 0; refreshTasbih()
            },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = (10 * dp).toInt() },
        )

        tapCircle.setOnClickListener {
            count++
            total++
            val hitMilestone = when (mode) {
                0 -> count == 33 || count == 66 || count >= 100
                1 -> count >= 33
                2 -> count >= 100
                else -> count % 33 == 0
            }
            if (hitMilestone) {
                vibrateMilestone(act)
                if ((mode == 0 && count >= 100) || (mode == 1 && count >= 33) || (mode == 2 && count >= 100)) {
                    count = 0
                }
            } else {
                vibrateTick(act)
            }
            refreshTasbih()
        }
        refreshTasbih()
    }
}
