package com.sahl.adhan

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.time.LocalDate
import kotlin.math.abs

/**
 * Offline Adhkar, Prophetic Duas & Circular-Ring Haptic Tasbih tab.
 */
object AdhkarTab {
    const val CAT_MORNING = "morning"
    const val CAT_EVENING = "evening"
    const val CAT_POST_SALAH = "post_salah"
    const val CAT_SLEEP = "sleep"
    const val CAT_DUAS = "duas"
    const val CAT_TASBIH = "tasbih"

    fun vibrateTick(ctx: Context) {
        try {
            val v = ctx.getSystemService(Vibrator::class.java) ?: return
            v.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    fun vibrateMilestone(ctx: Context) {
        try {
            val v = ctx.getSystemService(Vibrator::class.java) ?: return
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 45L, 70L, 85L), -1))
        } catch (_: Exception) {}
    }

    private fun animateTapPulse(view: View) {
        view.animate().cancel()
        view.scaleX = 0.97f
        view.scaleY = 0.97f
        view.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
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

        val prefs = Prefs(act)
        val useArabic = prefs.useArabicNumerals
        fun fmtNum(s: String) = NumeralFormatter.formatDigits(s, useArabic)

        // Category pills
        val cats = listOf(
            CAT_MORNING to R.string.adhkar_morning,
            CAT_EVENING to R.string.adhkar_evening,
            CAT_POST_SALAH to R.string.adhkar_post_salah,
            CAT_SLEEP to R.string.adhkar_sleep,
            CAT_DUAS to R.string.adhkar_duas,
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
                setStroke((1 * dp).toInt().coerceAtLeast(1), c(R.color.gold))
            }
            setOnClickListener { act.startActivity(Intent(act, RuqyahActivity::class.java)) }
        })
        body.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        })

        if (selectedCat == CAT_TASBIH) {
            renderTasbih(act, card(), dp, font, prefs)
            return
        }

        val list = when (selectedCat) {
            CAT_EVENING -> AdhkarData.evening
            CAT_POST_SALAH -> AdhkarData.postSalah
            CAT_SLEEP -> AdhkarData.sleep
            CAT_DUAS -> AdhkarData.duas
            else -> AdhkarData.morning
        }
        val p = act.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        val todayKey = LocalDate.now(prefs.zone).toString()
        val posKey = "adhkar_pos_$selectedCat"
        val dayKey = "adhkar_day_$selectedCat"
        val leftKey = "adhkar_left_$selectedCat"
        val doneKey = "adhkar_done_$selectedCat"

        // Automatically reset daily adhkar progress at the start of a new day
        if (p.getString(dayKey, "") != todayKey) {
            p.edit()
                .putString(dayKey, todayKey)
                .putInt(posKey, 0)
                .remove(leftKey)
                .putBoolean(doneKey, false)
                .apply()
        }

        var pos = p.getInt(posKey, 0).coerceIn(0, list.lastIndex)
        var completed = p.getBoolean(doneKey, false)
        var left = p.getInt(leftKey, list[pos].times).coerceIn(1, list[pos].times)

        // Top toolbar: progress counter + font size controls + share button
        val topBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val progressTxt = txt("", 13f, c(R.color.sub), true)
        topBar.addView(progressTxt, LinearLayout.LayoutParams(0, -2, 1f))

        lateinit var dhikrTxt: TextView
        fun adjustFont(delta: Int) {
            prefs.adhkarFontSp = (prefs.adhkarFontSp + delta).coerceIn(17, 30)
            dhikrTxt.textSize = prefs.adhkarFontSp.toFloat()
        }

        topBar.addView(
            SahlUi.pillButton(act, act.getString(R.string.adhkar_font_smaller), compact = true) { adjustFont(-2) },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (6 * dp).toInt() },
        )
        topBar.addView(
            SahlUi.pillButton(act, act.getString(R.string.adhkar_font_larger), compact = true) { adjustFont(2) },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (6 * dp).toInt() },
        )
        val shareBtn = SahlUi.iconButton(act, R.drawable.ic_share, act.getString(R.string.adhkar_share)) {
            val item = list[pos]
            val shareBody = "${item.text}\n\n— ${item.source}\n${act.getString(R.string.app_name)}"
            act.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareBody),
                    act.getString(R.string.adhkar_share),
                )
            )
        }
        topBar.addView(shareBtn, LinearLayout.LayoutParams((38 * dp).toInt(), (38 * dp).toInt()))
        body.addView(topBar)

        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = list.size
            progressTintList = ColorStateList.valueOf(c(R.color.gold))
        }
        body.addView(bar)

        val readerCard = card().apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable().apply {
                setColor(c(R.color.card)); cornerRadius = 20 * dp
                setStroke((1 * dp).toInt().coerceAtLeast(1), c(R.color.gold))
            }
        }
        dhikrTxt = txt("", prefs.adhkarFontSp.toFloat(), c(R.color.text)).apply {
            setLineSpacing(0f, 1.6f)
        }
        val metaTxt = txt("", 12.5f, c(R.color.sub)).apply { setPadding(0, (10 * dp).toInt(), 0, (6 * dp).toInt()) }
        val tapHintTxt = txt(act.getString(R.string.adhkar_tap_anywhere), 11.5f, c(R.color.gold), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        val countBtn = SahlUi.pillButton(act, "", primary = true)

        readerCard.addView(dhikrTxt)
        readerCard.addView(metaTxt)
        readerCard.addView(tapHintTxt)
        readerCard.addView(countBtn, LinearLayout.LayoutParams(-1, -2))

        fun showCard() {
            if (completed) {
                progressTxt.text = fmtNum("${list.size} / ${list.size}")
                bar.progress = list.size
                dhikrTxt.gravity = Gravity.CENTER
                dhikrTxt.text = act.getString(R.string.adhkar_completed_title)
                metaTxt.gravity = Gravity.CENTER
                metaTxt.text = fmtNum(act.getString(R.string.adhkar_completed_sub, list.size))
                tapHintTxt.visibility = View.GONE
                shareBtn.visibility = View.INVISIBLE
                SahlUi.setPillButtonText(countBtn, act.getString(R.string.adhkar_restart))
                p.edit().putBoolean(doneKey, true).putInt(posKey, list.lastIndex).apply()
                return
            }
            val item = list[pos]
            dhikrTxt.gravity = Gravity.START
            dhikrTxt.text = item.text
            metaTxt.gravity = Gravity.START
            metaTxt.text = item.source
            tapHintTxt.visibility = View.VISIBLE
            shareBtn.visibility = View.VISIBLE
            progressTxt.text = fmtNum("${pos + 1} / ${list.size}")
            bar.progress = pos + 1
            SahlUi.setPillButtonText(
                countBtn,
                if (left > 1) fmtNum(act.getString(R.string.remaining_times, left)) else act.getString(R.string.done_next),
            )
            p.edit()
                .putString(dayKey, todayKey)
                .putInt(posKey, pos)
                .putInt(leftKey, left)
                .putBoolean(doneKey, false)
                .apply()
        }

        fun go(step: Int) {
            if (completed && step < 0) {
                completed = false
                pos = list.lastIndex
                left = list[pos].times
                showCard()
                return
            }
            val next = pos + step
            if (next > list.lastIndex) {
                completed = true
                showCard()
            } else if (next >= 0 && next != pos) {
                completed = false
                pos = next
                left = list[pos].times
                showCard()
            }
        }

        fun handleCountTap() {
            animateTapPulse(readerCard)
            if (completed) {
                completed = false
                pos = 0
                left = list[0].times
                vibrateTick(act)
                showCard()
                return
            }
            if (left > 1) {
                left--
                vibrateTick(act)
                p.edit().putInt(leftKey, left).apply()
                SahlUi.setPillButtonText(
                    countBtn,
                    if (left > 1) fmtNum(act.getString(R.string.remaining_times, left)) else act.getString(R.string.done_next),
                )
            } else {
                vibrateMilestone(act)
                go(1)
            }
        }

        countBtn.setOnClickListener { handleCountTap() }
        dhikrTxt.setOnClickListener { handleCountTap() }
        metaTxt.setOnClickListener { handleCountTap() }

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

    /** Custom circular gold progress ring drawn cleanly around the Tasbih tap target. */
    private class TasbihRingView(ctx: Context, private val dp: Float) : View(ctx) {
        var progress: Float = 0f
            set(value) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f * dp
            color = 0x26D4AF37
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f * dp
            strokeCap = Paint.Cap.ROUND
            color = ctx.getColor(R.color.gold)
        }
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val pad = 6f * dp
            rect.set(pad, pad, width - pad, height - pad)
            canvas.drawOval(rect, trackPaint)
            if (progress > 0f) {
                canvas.drawArc(rect, -90f, 360f * progress, false, arcPaint)
            }
        }
    }

    private fun renderTasbih(act: Activity, card: LinearLayout, dp: Float, font: Typeface?, prefs: Prefs) {
        fun c(id: Int) = act.getColor(id)
        val p = act.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        val todayStr = LocalDate.now(prefs.zone).toString()
        if (p.getString("tasbih_today_date", "") != todayStr) {
            p.edit().putString("tasbih_today_date", todayStr).putInt("tasbih_today", 0).apply()
        }
        var mode = p.getInt("tasbih_mode", 0) // 0=33/33/34, 1=33, 2=100, 3=free
        var count = p.getInt("tasbih_count", 0)
        var total = p.getInt("tasbih_total", 0)
        var todayCount = p.getInt("tasbih_today", 0)
        var phraseIdx = p.getInt("tasbih_phrase", 0).coerceIn(0, AdhkarData.tasbihPhrases.lastIndex)

        val useArabic = prefs.useArabicNumerals
        fun fmtNum(s: String) = NumeralFormatter.formatDigits(s, useArabic)

        card.gravity = Gravity.CENTER_HORIZONTAL
        val modeLabels = listOf(fmtNum("33 · 33 · 34"), fmtNum("33"), fmtNum("100"), act.getString(R.string.tasbih_free))
        val modeRow = LinearLayout(act).apply { gravity = Gravity.CENTER }
        val modeBtns = mutableListOf<TextView>()

        val phraseTxt = TextView(act).apply {
            textSize = 21f; setTextColor(c(R.color.emerald)); gravity = Gravity.CENTER
            typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.BOLD)
            setPadding((10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
        }

        // Selectable phrase chip row (shown for single-target modes 1, 2, 3)
        val phraseStrip = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val phraseBtns = mutableListOf<TextView>()
        val phraseScroll = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * dp).toInt() }
            addView(phraseStrip)
        }

        val statsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (4 * dp).toInt(), 0, 0)
        }
        val todayTxt = TextView(act).apply {
            textSize = 13f; setTextColor(c(R.color.emerald)); gravity = Gravity.CENTER
            typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.BOLD)
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
        }
        val totalTxt = TextView(act).apply {
            textSize = 13f; setTextColor(c(R.color.sub)); gravity = Gravity.CENTER
            typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.NORMAL)
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
        }
        statsRow.addView(todayTxt)
        statsRow.addView(totalTxt)

        val ringSize = (204 * dp).toInt()
        val circleSize = (176 * dp).toInt()
        val ringView = TasbihRingView(act, dp)
        val tapCircle = TextView(act).apply {
            gravity = Gravity.CENTER
            textSize = 36f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c(R.color.emerald), c(R.color.emerald_dark))).apply {
                shape = GradientDrawable.OVAL
            }
        }
        val tapContainer = FrameLayout(act).apply {
            layoutParams = LinearLayout.LayoutParams(ringSize, ringSize).apply {
                topMargin = (14 * dp).toInt()
                bottomMargin = (12 * dp).toInt()
            }
            addView(ringView, FrameLayout.LayoutParams(ringSize, ringSize, Gravity.CENTER))
            addView(tapCircle, FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER))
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
            phraseScroll.visibility = if (mode == 0) View.GONE else View.VISIBLE
            for (i in phraseBtns.indices) {
                val active = i == phraseIdx
                phraseBtns[i].setTextColor(if (active) 0xFFFFFFFF.toInt() else c(R.color.text))
                phraseBtns[i].background = GradientDrawable().apply {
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
                else -> AdhkarData.tasbihPhrases[phraseIdx]
            }
            val (displayCount, ringProgress) = when (mode) {
                0 -> when {
                    count < 33 -> "$count / 33" to (count / 33f)
                    count < 66 -> "${count - 33} / 33" to ((count - 33) / 33f)
                    else -> "${count - 66} / 34" to ((count - 66) / 34f)
                }
                1 -> "$count / 33" to (count / 33f)
                2 -> "$count / 100" to (count / 100f)
                else -> "$count" to ((count % 33) / 33f)
            }
            tapCircle.text = fmtNum(displayCount)
            ringView.progress = ringProgress
            todayTxt.text = fmtNum(act.getString(R.string.tasbih_today, todayCount))
            totalTxt.text = fmtNum(act.getString(R.string.tasbih_total, total))
            p.edit()
                .putInt("tasbih_mode", mode)
                .putInt("tasbih_count", count)
                .putInt("tasbih_total", total)
                .putInt("tasbih_today", todayCount)
                .putString("tasbih_today_date", todayStr)
                .putInt("tasbih_phrase", phraseIdx)
                .apply()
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
        for (i in AdhkarData.tasbihPhrases.indices) {
            val b = TextView(act).apply {
                text = AdhkarData.tasbihPhrases[i]; textSize = 12.5f
                typeface = Typeface.create(font ?: Typeface.DEFAULT, Typeface.NORMAL)
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener { phraseIdx = i; count = 0; refreshTasbih() }
            }
            phraseBtns += b
            phraseStrip.addView(b)
        }
        card.addView(modeRow)
        card.addView(phraseScroll)
        card.addView(phraseTxt)
        card.addView(tapContainer)
        card.addView(statsRow)
        card.addView(
            SahlUi.pillButton(act, act.getString(R.string.tasbih_reset), primary = false) {
                count = 0; total = 0; todayCount = 0; refreshTasbih()
            },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = (10 * dp).toInt() },
        )

        tapCircle.setOnClickListener {
            animateTapPulse(tapCircle)
            count++
            total++
            todayCount++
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
