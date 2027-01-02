package com.sahl.adhan

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray

/** الرقية الشرعية: from the Sunnah, then from the Quran (verses bundled at build time). */
class RuqyahActivity : Activity() {
    companion object {
        const val VIDEO = "https://www.youtube.com/watch?v=BVtCjMyJ320"

        /** Text, how many times, source */
        val SUNNAH = listOf(
            Triple("أَعُوذُ بِكَلِمَاتِ اللَّهِ التَّامَّاتِ مِنْ شَرِّ مَا خَلَقَ", 3, "رواه مسلم"),
            Triple("بِسْمِ اللَّهِ الَّذِي لَا يَضُرُّ مَعَ اسْمِهِ شَيْءٌ فِي الْأَرْضِ وَلَا فِي السَّمَاءِ وَهُوَ السَّمِيعُ الْعَلِيمُ", 3, "رواه أبو داود والترمذي"),
            Triple("اللَّهُمَّ رَبَّ النَّاسِ، أَذْهِبِ الْبَأْسَ، اشْفِ أَنْتَ الشَّافِي، لَا شِفَاءَ إِلَّا شِفَاؤُكَ، شِفَاءً لَا يُغَادِرُ سَقَمًا", 1, "متفق عليه"),
            Triple("بِسْمِ اللَّهِ أَرْقِيكَ، مِنْ كُلِّ شَيْءٍ يُؤْذِيكَ، مِنْ شَرِّ كُلِّ نَفْسٍ أَوْ عَيْنِ حَاسِدٍ، اللَّهُ يَشْفِيكَ، بِسْمِ اللَّهِ أَرْقِيكَ", 1, "رواه مسلم"),
            Triple("أَسْأَلُ اللَّهَ الْعَظِيمَ، رَبَّ الْعَرْشِ الْعَظِيمِ، أَنْ يَشْفِيَكَ", 7, "رواه أبو داود والترمذي"),
            Triple("ضع يدك على موضع الألم وقل: بِسْمِ اللَّهِ (ثلاثًا)، ثم: أَعُوذُ بِاللَّهِ وَقُدْرَتِهِ مِنْ شَرِّ مَا أَجِدُ وَأُحَاذِرُ", 7, "رواه مسلم"),
            Triple("أَعُوذُ بِكَلِمَاتِ اللَّهِ التَّامَّةِ، مِنْ كُلِّ شَيْطَانٍ وَهَامَّةٍ، وَمِنْ كُلِّ عَيْنٍ لَامَّةٍ", 1, "رواه البخاري"),
            Triple("لَا إِلَهَ إِلَّا اللَّهُ الْعَظِيمُ الْحَلِيمُ، لَا إِلَهَ إِلَّا اللَّهُ رَبُّ الْعَرْشِ الْعَظِيمِ، لَا إِلَهَ إِلَّا اللَّهُ رَبُّ السَّمَاوَاتِ وَرَبُّ الْأَرْضِ وَرَبُّ الْعَرْشِ الْكَرِيمِ", 1, "متفق عليه"),
            Triple("اللَّهُمَّ إِنِّي أَعُوذُ بِكَ مِنَ الْهَمِّ وَالْحَزَنِ، وَالْعَجْزِ وَالْكَسَلِ، وَالْبُخْلِ وَالْجُبْنِ، وَضَلَعِ الدَّيْنِ وَغَلَبَةِ الرِّجَالِ", 1, "رواه البخاري"),
        )
    }

    private var volDownConsumed = false

    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(newBase.localized()) }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.action == KeyEvent.ACTION_DOWN && AdhanService.handleVolumeDown(this)) {
                volDownConsumed = true
                return true
            }
            if (event.action == KeyEvent.ACTION_UP && volDownConsumed) {
                volDownConsumed = false
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private val dp get() = resources.displayMetrics.density

    /** One card: section title, text, info line, is Quran, times to repeat */
    private data class Item(val section: String, val text: String, val meta: String, val quran: Boolean, val times: Int)
    private val items = mutableListOf<Item>()
    private var pos = 0
    private var left = 0
    private var completed = false
    private lateinit var prefs: Prefs
    private lateinit var root: LinearLayout
    private lateinit var card: LinearLayout
    private lateinit var cardText: TextView
    private lateinit var cardMeta: TextView
    private lateinit var cardSection: TextView
    private lateinit var sourceBadge: LinearLayout
    private lateinit var repeatPill: LinearLayout
    private lateinit var progress: TextView
    private lateinit var bar: android.widget.ProgressBar
    private lateinit var counter: LinearLayout
    private lateinit var resetCounterBtn: LinearLayout
    private lateinit var nightBtn: LinearLayout
    private lateinit var fontNormalBtn: LinearLayout
    private lateinit var fontLargeBtn: LinearLayout
    private lateinit var fontXlBtn: LinearLayout
    private lateinit var cardScroll: ScrollView
    private var backCallback: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        SahlCore.catchCrashes(this)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        loadItems()
        val basePad = (16 * dp).toInt()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
            setPadding(basePad, basePad, basePad, basePad)
            setOnApplyWindowInsetsListener { v, insets ->
                val (l, t, r, b) = if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val ins = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                    intArrayOf(ins.left, ins.top, ins.right, ins.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    intArrayOf(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                v.setPadding(basePad + l, basePad + t, basePad + r, basePad + b)
                insets
            }
        }
        setContentView(root)
        SahlUi.applySystemBarAppearance(this)
        root.post { SahlUi.applySystemBarAppearance(this) }

        backCallback = SahlUi.registerBackCallback(this) { finish() }

        root.addView(label(getString(R.string.ruqyah), 24f, getColor(R.color.emerald), true).apply { gravity = Gravity.CENTER })
        val topActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * dp).toInt(); bottomMargin = (6 * dp).toInt() }
        }
        topActions.addView(
            SahlUi.pillButton(this, getString(R.string.ruqyah_listen), iconRes = R.drawable.ic_play, compact = true) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(VIDEO)))
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
        )
        nightBtn = SahlUi.pillButton(this, getString(R.string.ruqyah_night_mode), iconRes = R.drawable.ic_moon, primary = prefs.ruqyahNightMode, compact = true) {
            prefs.ruqyahNightMode = !prefs.ruqyahNightMode
            applyReadingTheme()
        }
        topActions.addView(nightBtn, LinearLayout.LayoutParams(-2, -2))
        root.addView(topActions)

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (2 * dp).toInt(), 0, (4 * dp).toInt())
        }
        progress = label("", 14f, getColor(R.color.sub), true)
        topBar.addView(progress, LinearLayout.LayoutParams(0, -2, 1f))
        fontNormalBtn = SahlUi.pillButton(this, getString(R.string.ruqyah_font_normal), primary = prefs.adhkarFontSp <= 20, compact = true) {
            prefs.adhkarFontSp = 19; applyFontSize()
        }
        fontLargeBtn = SahlUi.pillButton(this, getString(R.string.ruqyah_font_large), primary = prefs.adhkarFontSp in 21..26, compact = true) {
            prefs.adhkarFontSp = 24; applyFontSize()
        }
        fontXlBtn = SahlUi.pillButton(this, getString(R.string.ruqyah_font_xl), primary = prefs.adhkarFontSp >= 27, compact = true) {
            prefs.adhkarFontSp = 29; applyFontSize()
        }
        topBar.addView(fontNormalBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (4 * dp).toInt() })
        topBar.addView(fontLargeBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (4 * dp).toInt() })
        topBar.addView(fontXlBtn, LinearLayout.LayoutParams(-2, -2))
        root.addView(topBar)
        bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = items.size; progressTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.gold))
        }
        root.addView(bar)

        // The card
        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (16 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt())
        }
        val cardHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        cardSection = label("", 15f, getColor(R.color.gold), true)
        cardHeaderRow.addView(cardSection, LinearLayout.LayoutParams(0, -2, 1f))
        repeatPill = SahlUi.statusPill(this, "", 0x26D4AF37, getColor(R.color.gold))
        cardHeaderRow.addView(repeatPill, LinearLayout.LayoutParams(-2, -2))
        card.addView(cardHeaderRow)

        cardText = TextView(this).apply {
            textSize = prefs.adhkarFontSp.toFloat()
            setTextColor(getColor(R.color.text))
            SahlUi.applyFont(this)
            setLineSpacing(0f, 1.65f)
            setOnClickListener { count() }
        }
        sourceBadge = SahlUi.statusPill(this, "", 0x220B5D4B, getColor(R.color.emerald)).apply {
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = (12 * dp).toInt() }
        }
        cardMeta = (sourceBadge.getChildAt(0) as TextView)
        cardScroll = ScrollView(this).apply {
            addView(LinearLayout(this@RuqyahActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(cardText)
                addView(sourceBadge)
            })
        }
        card.addView(cardScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val counterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() }
        }
        counter = SahlUi.pillButton(this, "", primary = true) { count() }
        counterRow.addView(counter, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() })
        resetCounterBtn = SahlUi.pillButton(this, getString(R.string.ruqyah_reset_counter), compact = true) {
            if (!completed && items.isNotEmpty()) {
                left = items[pos].times
                AdhkarTab.vibrateTick(this)
                updateCounter()
            }
        }
        counterRow.addView(resetCounterBtn, LinearLayout.LayoutParams(-2, -2))
        card.addView(counterRow)
        root.addView(card, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = (10 * dp).toInt() })
        applyReadingTheme()

        // Swipe between cards
        val swipe = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                if (kotlin.math.abs(vx) < kotlin.math.abs(vy) * 1.5f) return false
                go(if (vx > 0) 1 else -1)   // Arabic reading: swipe right -> next
                return true
            }
        })
        cardScroll.setOnTouchListener { _, e -> swipe.onTouchEvent(e); false }

        // Previous / next
        val nav = LinearLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() } }
        nav.addView(
            SahlUi.pillButton(this, getString(R.string.prev_card), iconRes = R.drawable.ic_arrow_back) { go(-1) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
        )
        nav.addView(
            SahlUi.pillButton(this, getString(R.string.next_card), iconRes = R.drawable.ic_arrow_forward, iconAfter = true) { go(1) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = (6 * dp).toInt() },
        )
        root.addView(nav)

        val maxIdx = (items.size - 1).coerceAtLeast(0)
        pos = (savedInstanceState?.getInt("pos") ?: getSharedPreferences("sahl", MODE_PRIVATE).getInt("ruqyahPos", 0)).coerceIn(0, maxIdx)
        show()
        if (savedInstanceState != null) {
            val savedLeft = savedInstanceState.getInt("left", -1)
            if (savedLeft > 0) {
                left = savedLeft
                updateCounter()
            }
            val savedScroll = savedInstanceState.getInt("scrollY", 0)
            if (savedScroll > 0) cardScroll.post { cardScroll.scrollTo(0, savedScroll) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("pos", pos)
        outState.putInt("left", left)
        if (::cardScroll.isInitialized) outState.putInt("scrollY", cardScroll.scrollY)
    }

    override fun onDestroy() {
        SahlUi.unregisterBackCallback(this, backCallback)
        backCallback = null
        super.onDestroy()
    }

    @Deprecated("Back navigation")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun loadItems() {
        // 1) Quran first, in order
        try {
            val arr = JSONArray(assets.open("ruqyah_quran.json").bufferedReader().use { it.readText() })
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                val ay = r.getJSONArray("ayahs")
                val sb = StringBuilder()
                for (k in 0 until ay.length()) {
                    val x = ay.getJSONObject(k)
                    sb.append(x.getString("t")).append(" ﴿").append(arabicDigits(x.getInt("n"))).append("﴾ ")
                }
                val range = if (r.getInt("from") == r.getInt("to")) arabicDigits(r.getInt("from"))
                            else "${arabicDigits(r.getInt("from"))}–${arabicDigits(r.getInt("to"))}"
                items += Item(getString(R.string.ruqyah_quran), sb.toString().trim(), "${r.getString("surah")} · $range", true, 1)
            }
        } catch (e: Exception) { }
        // 2) Then the Sunnah
        for ((t, n, src) in SUNNAH) items += Item(getString(R.string.ruqyah_sunnah), t, src, false, n)
    }

    private fun go(step: Int) {
        if (items.isEmpty()) return
        if (completed && step < 0) {
            completed = false
            pos = items.lastIndex
            show()
            return
        }
        val next = pos + step
        if (next >= items.size) {
            completed = true
            show()
        } else if (next >= 0 && next != pos) {
            completed = false
            pos = next
            show()
        }
    }

    private fun show() {
        if (items.isEmpty()) return
        if (completed) {
            cardSection.text = getString(R.string.ruqyah)
            cardText.gravity = Gravity.CENTER
            cardText.text = getString(R.string.ruqyah_completed_title)
            cardMeta.gravity = Gravity.CENTER
            cardMeta.text = getString(R.string.ruqyah_completed_sub)
            progress.text = NumeralFormatter.format(this, "${items.size} / ${items.size}")
            bar.progress = items.size
            SahlUi.setPillButtonText(counter, getString(R.string.adhkar_restart))
            cardScroll.scrollTo(0, 0)
            return
        }
        val it = items[pos]
        left = it.times
        cardSection.text = it.section
        cardText.gravity = Gravity.START
        cardText.text = it.text
        cardMeta.gravity = Gravity.START
        cardMeta.text = it.meta
        progress.text = NumeralFormatter.format(this, "${pos + 1} / ${items.size}")
        bar.progress = pos + 1
        updateCounter()
        cardScroll.scrollTo(0, 0)
        getSharedPreferences("sahl", MODE_PRIVATE).edit().putInt("ruqyahPos", pos).apply()
    }

    /** Tap to count repetitions; moves on by itself when done */
    private fun count() {
        if (completed) {
            completed = false
            pos = 0
            AdhkarTab.vibrateTick(this)
            show()
            return
        }
        if (left > 1) {
            left--
            AdhkarTab.vibrateTick(this)
            updateCounter()
        } else {
            AdhkarTab.vibrateMilestone(this)
            go(1)
        }
    }

    private fun applyFontSize() {
        val sp = prefs.adhkarFontSp
        cardText.textSize = sp.toFloat()
        SahlUi.stylePillButton(fontNormalBtn, sp <= 20)
        SahlUi.stylePillButton(fontLargeBtn, sp in 21..26)
        SahlUi.stylePillButton(fontXlBtn, sp >= 27)
    }

    private fun applyReadingTheme() {
        val nightRead = prefs.ruqyahNightMode
        SahlUi.stylePillButton(nightBtn, nightRead)
        if (nightRead) {
            root.setBackgroundColor(0xFF0A1210.toInt())
            card.background = GradientDrawable().apply {
                setColor(0xFF101D1A.toInt())
                cornerRadius = 22 * dp
                setStroke((1 * dp).toInt().coerceAtLeast(1), 0x88D4AF37.toInt())
            }
            cardText.setTextColor(0xFFE7EFEA.toInt())
            cardMeta.setTextColor(0xFFE2C25B.toInt())
            sourceBadge.background = GradientDrawable().apply {
                setColor(0x28D4AF37)
                cornerRadius = 999f
            }
        } else {
            root.setBackgroundColor(getColor(R.color.bg))
            card.background = GradientDrawable().apply {
                setColor(getColor(R.color.card))
                cornerRadius = 22 * dp
                setStroke((1 * dp).toInt().coerceAtLeast(1), getColor(R.color.gold))
            }
            cardText.setTextColor(getColor(R.color.text))
            cardMeta.setTextColor(getColor(R.color.emerald))
            sourceBadge.background = GradientDrawable().apply {
                setColor(0x220B5D4B)
                cornerRadius = 999f
            }
        }
    }

    private fun updateCounter() {
        val total = if (!completed && items.isNotEmpty()) items[pos].times else 1
        val done = (total - left).coerceIn(0, total)
        val showRepeat = !completed && total > 1
        repeatPill.visibility = if (showRepeat) android.view.View.VISIBLE else android.view.View.GONE
        resetCounterBtn.visibility = if (showRepeat) android.view.View.VISIBLE else android.view.View.GONE
        if (showRepeat) {
            (repeatPill.getChildAt(0) as TextView).text = NumeralFormatter.format(this, "$done / $total ×")
        }
        SahlUi.setPillButtonText(
            counter,
            if (left > 1) NumeralFormatter.format(this, getString(R.string.remaining_times, left)) else getString(R.string.done_next),
        )
    }

    private fun arabicDigits(n: Int) = n.toString().map { "٠١٢٣٤٥٦٧٨٩"[it - '0'] }.joinToString("")

    private fun label(s: String, size: Float, color: Int, bold: Boolean) = SahlUi.text(this, s, size, color, bold)
}

/** Opens Sahl Qibla if installed, otherwise its download page. */
object Qibla {
    const val PKG = "com.sahl.qibla"
    const val LEGACY_PKG = "com.aly.trueqibla"
    const val RELEASES = "https://github.com/AliSherif1309/SahlQibla/releases/latest"
    fun intent(ctx: Context): Intent {
        val pm = ctx.packageManager
        val launch = pm.getLaunchIntentForPackage(PKG) ?: pm.getLaunchIntentForPackage(LEGACY_PKG)
        return (launch ?: Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
