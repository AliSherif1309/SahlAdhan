package com.sahl.adhan

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.*
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var navBar: LinearLayout
    private val dp get() = resources.displayMetrics.density
    private fun c(id: Int) = getColor(id)

    private var preview: MediaPlayer? = null
    private var volDownConsumed = false
    private var viewDate: LocalDate? = null
    private var currentTab = 0
    private var adhkarCat = AdhkarTab.CAT_MORNING
    private lateinit var calMonth: YearMonth
    private val font by lazy { try { resources.getFont(R.font.thmanyah) } catch (e: Exception) { null } }

    private data class HeroScheduleCache(
        val date: LocalDate,
        val rev: Int,
        val todayFard: List<ZonedDateTime>,
        val yesterdayIsha: ZonedDateTime,
        val tomorrowFajr: ZonedDateTime,
    )
    private var heroCache: HeroScheduleCache? = null
    private var prefsRev = 0

    private var heroCountdown: TextView? = null
    private var heroLabel: TextView? = null
    private var heroProgress: ProgressBar? = null
    private val tickerHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateLiveHero()
            tickerHandler.postDelayed(this, 1000L)
        }
    }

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

    override fun onPause() {
        super.onPause()
        tickerHandler.removeCallbacks(ticker)
        stopPreview()
    }

    private fun stopPreview() { preview?.release(); preview = null }

    private fun play(key: String) {
        stopPreview()
        val resolved = if (key == "same") prefs.fullSound else key
        preview = try {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                setDataSource(this@MainActivity, Sounds.uri(this@MainActivity, resolved))
                setOnCompletionListener { stopPreview() }
                prepare(); start()
            }
        } catch (e: Exception) { null }
    }

    private fun soundPicker(
        parent: LinearLayout,
        title: Int,
        list: List<Sounds.Sound>,
        current: String,
        customKey: String,
        pickCode: Int,
        save: (String) -> Unit,
    ) {
        parent.addView(text(getString(title), 13f, c(R.color.text)).apply { setPadding(0, (8 * dp).toInt(), 0, 0) })
        val avail = Sounds.available(this, list, customKey)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val sel = avail.indexOfFirst { it.key == current }.coerceAtLeast(0)
        row.addView(spinner(avail.map { getString(it.label) }, sel) { save(avail[it].key); refreshAll() },
            LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Button(this).apply { text = getString(R.string.preview); setOnClickListener { play(avail[sel].key) } })
        row.addView(Button(this).apply { text = getString(R.string.stop); setOnClickListener { stopPreview() } })
        parent.addView(row)
        parent.addView(Button(this).apply {
            text = getString(R.string.pick_file)
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), pickCode)
            }
        })
    }

    @Deprecated("Activity result")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (res != RESULT_OK || req !in 10..14) return
        val key = when (req) {
            10 -> "custom_full"
            11 -> "custom_short"
            12 -> "custom_iqama"
            13 -> "custom_pre_adhan"
            else -> "custom_fajr"
        }
        try {
            contentResolver.openInputStream(uri)!!.use { inp -> Sounds.customFile(this, key).outputStream().use { inp.copyTo(it) } }
            when (req) {
                10 -> prefs.fullSound = key
                11 -> prefs.shortSound = key
                12 -> prefs.iqamaSound = key
                13 -> prefs.preAdhanSound = key
                else -> prefs.fajrSound = key
            }
            Toast.makeText(this, getString(R.string.custom_saved), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) { Toast.makeText(this, "✗", Toast.LENGTH_SHORT).show() }
        refreshAll()
    }

    // --- Location: GPS and search ---
    private fun useGps() {
        if (!AutoLocation.hasPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 20)
            return
        }
        Toast.makeText(this, getString(R.string.locating), Toast.LENGTH_SHORT).show()
        AutoLocation.refreshManual(this) { label ->
            runOnUiThread {
                if (label == null) Toast.makeText(this, getString(R.string.no_location), Toast.LENGTH_LONG).show()
                else Toast.makeText(this, "📍 $label", Toast.LENGTH_SHORT).show()
                refreshAll()
            }
        }
    }

    /** Name the place (reverse geocode), then save it as "my location" */
    private fun saveLocation(lat: Double, lng: Double, name: String?, country: String = "") {
        Thread {
            val geo = if (name == null) AutoLocation.reverseGeocode(this, lat, lng)
            else AutoLocation.GeoInfo(name, country)
            prefs.setCustom("📍 ${geo.label}", lat, lng, java.time.ZoneId.systemDefault().id, geo.countryCode)
            if (name == null) AutoLocation.markUpdated(this)
            runOnUiThread {
                Official.syncIfNeeded(this, force = true, updateTzFromMeta = (name != null)) { runOnUiThread { refreshAll() } }
                refreshAll()
            }
        }.start()
    }

    private fun searchCity() {
        val input = EditText(this).apply { hint = getString(R.string.search_hint) }
        android.app.AlertDialog.Builder(this).setTitle(getString(R.string.search_city)).setView(input)
            .setPositiveButton("🔍") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) Thread {
                    val res = try {
                        @Suppress("DEPRECATION")
                        android.location.Geocoder(this, resources.configuration.locales[0]).getFromLocationName(q, 8) ?: emptyList()
                    } catch (e: Exception) { emptyList() }
                    runOnUiThread {
                        if (res.isEmpty()) Toast.makeText(this, getString(R.string.no_results), Toast.LENGTH_LONG).show()
                        else {
                            val labels = res.map { x -> listOfNotNull(x.locality ?: x.featureName, x.adminArea, x.countryName).distinct().joinToString("، ") }
                            android.app.AlertDialog.Builder(this).setItems(labels.toTypedArray()) { _, i ->
                                prefs.setOpt("auto_location", false)
                                saveLocation(res[i].latitude, res[i].longitude, res[i].locality ?: res[i].featureName ?: labels[i], res[i].countryCode ?: "")
                            }.show()
                        }
                    }
                }.start()
            }.setNegativeButton("✕", null).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        SahlCore.catchCrashes(this)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        calMonth = YearMonth.now(prefs.zone)
        Scheduler.ensureChannels(this)
        handleIntentExtras(intent)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt())
        }
        scroll = ScrollView(this).apply {
            clipToPadding = false
            addView(body)
        }
        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(c(R.color.card))
            setPadding((4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt())
            elevation = 8 * dp
        }
        root.setOnApplyWindowInsetsListener { _, insets ->
            val (l, t, r, b) = if (Build.VERSION.SDK_INT >= 30) {
                val ins = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                intArrayOf(ins.left, ins.top, ins.right, ins.bottom)
            } else {
                @Suppress("DEPRECATION")
                intArrayOf(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            scroll.setPadding(l, t, r, 0)
            navBar.setPadding(l + (4 * dp).toInt(), (6 * dp).toInt(), r + (4 * dp).toInt(), b + (8 * dp).toInt())
            insets
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(navBar, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentExtras(intent)
        render()
    }

    private fun handleIntentExtras(i: Intent?) {
        if (i == null) return
        val tab = i.getIntExtra("open_tab", -1)
        if (tab in 0..3) currentTab = tab
        i.getStringExtra("open_adhkar")?.let {
            if (it in listOf(AdhkarTab.CAT_MORNING, AdhkarTab.CAT_EVENING, AdhkarTab.CAT_POST_SALAH, AdhkarTab.CAT_SLEEP, AdhkarTab.CAT_TASBIH)) {
                adhkarCat = it
            }
        }
    }

    private var newer: Updater.Release? = null
    private var checked = false
    private var updateMsg: String? = null

    override fun onResume() {
        super.onResume()
        prefsRev++; heroCache = null
        Scheduler.scheduleAll(this); Widgets.updateAll(this); render()
        Official.syncIfNeeded(this) { ok -> if (ok) runOnUiThread { prefsRev++; heroCache = null; Widgets.updateAll(this); render() } }
        AutoLocation.syncPassiveRegistration(this)
        AutoLocation.checkIfNeeded(this, onUpdated = { runOnUiThread { prefsRev++; heroCache = null; Widgets.updateAll(this); render() } })
        if (!checked) { checked = true; checkUpdates(false) }
        tickerHandler.removeCallbacks(ticker)
        tickerHandler.post(ticker)
    }

    private var updatePrompted = false

    private fun checkUpdates(manual: Boolean) {
        if (manual) { updateMsg = getString(R.string.checking); render() }
        Thread {
            val r = Updater.fetchNewer()
            runOnUiThread {
                newer = r
                updateMsg = if (r == null && manual) getString(R.string.up_to_date) else null
                render()
                if (r != null && (manual || !updatePrompted) && !isFinishing && !isDestroyed) {
                    updatePrompted = true
                    android.app.AlertDialog.Builder(this)
                        .setTitle(getString(R.string.update_available, r.name))
                        .setMessage(r.notes.ifBlank { getString(R.string.install_update) })
                        .setPositiveButton(R.string.install_update) { _, _ ->
                            Updater.downloadAndInstall(this, r)
                            Toast.makeText(this, getString(R.string.downloading), Toast.LENGTH_LONG).show()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                if (manual) {
                    Toast.makeText(this, if (r != null) getString(R.string.update_available, r.name)
                                         else getString(R.string.up_to_date), Toast.LENGTH_LONG).show()
                    if (r != null) scroll.post { scroll.smoothScrollTo(0, 0) }
                }
            }
        }.start()
    }

    private fun refreshAll() { prefsRev++; heroCache = null; Scheduler.scheduleAll(this); Widgets.updateAll(this); render() }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
        background = GradientDrawable().apply { setColor(c(R.color.card)); cornerRadius = 18 * dp }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * dp).toInt() }
        body.addView(this)
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); setTypeface(font ?: typeface, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun spinner(items: List<String>, selected: Int, onPick: (Int) -> Unit) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        setSelection(selected, false)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { if (pos != selected) onPick(pos) }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun renderNavBar() {
        navBar.removeAllViews()
        val tabs = listOf(
            Triple(0, "🕌", R.string.tab_today),
            Triple(1, "📿", R.string.tab_adhkar),
            Triple(2, "📅", R.string.tab_calendar),
            Triple(3, "⚙️", R.string.tab_settings),
        )
        for ((idx, icon, labelId) in tabs) {
            val active = idx == currentTab
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
                if (active) {
                    background = GradientDrawable().apply { setColor(0x1A0B5D4B); cornerRadius = 12 * dp }
                }
                setOnClickListener {
                    if (currentTab != idx) {
                        currentTab = idx
                        scroll.scrollTo(0, 0)
                        render()
                    }
                }
            }
            item.addView(text(icon, 16f, if (active) c(R.color.emerald) else c(R.color.sub), active).apply { gravity = Gravity.CENTER })
            item.addView(text(getString(labelId), 11f, if (active) c(R.color.emerald) else c(R.color.sub), active).apply {
                gravity = Gravity.CENTER; maxLines = 1
            })
            navBar.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun updateLiveHero() {
        val cdView = heroCountdown ?: return
        val lblView = heroLabel ?: return
        val bar = heroProgress ?: return
        if (currentTab != 0) return

        val now = ZonedDateTime.now(prefs.zone)
        val today = now.toLocalDate()
        val cache = heroCache?.takeIf { it.date == today && it.rev == prefsRev } ?: run {
            val todayFard = prefs.fard(today)
            val yesterdayIsha = prefs.fard(today.minusDays(1))[4]
            val tomorrowFajr = prefs.fard(today.plusDays(1))[0]
            HeroScheduleCache(today, prefsRev, todayFard, yesterdayIsha, tomorrowFajr).also { heroCache = it }
        }
        val todayFard = cache.todayFard

        // Find last prayer and next prayer from cached schedule
        var lastIdx = -1
        var lastTime = cache.yesterdayIsha
        var nextI = 0
        var nextT = cache.tomorrowFajr
        for (i in 0..4) {
            if (!todayFard[i].isAfter(now)) {
                lastIdx = i
                lastTime = todayFard[i]
            } else if (nextT == cache.tomorrowFajr) {
                nextI = i
                nextT = todayFard[i]
            }
        }

        // Check if currently inside post-Adhan Iqama window
        val inIqama = lastIdx in 0..4 && prefs.opt("iqama") && prefs.iqamaEnabled(lastIdx) &&
            now.isBefore(lastTime.plusMinutes(prefs.iqamaMin(lastIdx).toLong()))

        if (inIqama) {
            val iqEnd = lastTime.plusMinutes(prefs.iqamaMin(lastIdx).toLong())
            val remSec = Duration.between(now, iqEnd).seconds.coerceAtLeast(0L)
            val totalSec = (prefs.iqamaMin(lastIdx) * 60L).coerceAtLeast(1L)
            lblView.text = getString(R.string.iqama_countdown_label, Names.of(this, lastIdx, today))
            cdView.text = String.format(Locale.ENGLISH, "%02d:%02d", remSec / 60, remSec % 60)
            bar.progress = (((totalSec - remSec) * 1000L) / totalSec).toInt().coerceIn(0, 1000)
        } else {
            val remSec = Duration.between(now, nextT).seconds.coerceAtLeast(0L)
            val totalSec = Duration.between(lastTime, nextT).seconds.coerceAtLeast(1L)
            val afterIsha = nextT.toLocalDate().isAfter(today)
            val prefix = if (afterIsha) "${getString(R.string.next)} (${getString(R.string.tomorrow)})" else getString(R.string.next)
            lblView.text = "$prefix: ${Names.of(this, nextI, nextT.toLocalDate())}  ${Widgets.fmt(nextT)}"
            cdView.text = String.format(Locale.ENGLISH, "%02d:%02d:%02d", remSec / 3600, (remSec % 3600) / 60, remSec % 60)
            bar.progress = (((totalSec - remSec) * 1000L) / totalSec).toInt().coerceIn(0, 1000)
        }
    }

    private fun render() {
        body.removeAllViews()
        heroCountdown = null; heroLabel = null; heroProgress = null
        renderNavBar()
        when (currentTab) {
            0 -> renderToday()
            1 -> AdhkarTab.render(this, body, dp, font, adhkarCat) { adhkarCat = it; render() }
            2 -> CalendarTab.render(this, body, prefs, dp, font, calMonth) { calMonth = it; render() }
            else -> renderSettings()
        }
    }

    private fun renderToday() {
        val ar = Names.isArabic(this)
        val now = ZonedDateTime.now(prefs.zone)
        val today = now.toLocalDate()
        val d = viewDate ?: today
        val isToday = d == today
        val (nextI, nextT) = prefs.next(now)
        val afterIsha = nextT.toLocalDate().isAfter(today)
        val loc = resources.configuration.locales[0]

        // Hero card with live countdown + progress bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(c(R.color.emerald), c(R.color.emerald_dark))).apply { cornerRadius = 22 * dp }
        }
        body.addView(header)
        header.addView(text(getString(R.string.app_name) + " · " + prefs.city.let { if (ar) it.ar else it.en }, 14f, c(R.color.gold), true))
        header.addView(text(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", loc)), 13f, 0xFFFFFFFF.toInt()))
        header.addView(text(prefs.hijriDate(today).format(DateTimeFormatter.ofPattern("d MMMM yyyy", loc)), 12f, 0xFFCFE3DC.toInt()))

        val hLbl = text("", 16f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        val hCd = text("", 32f, c(R.color.gold), true).apply { gravity = Gravity.CENTER }
        val hBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(c(R.color.gold))
            progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
            layoutParams = LinearLayout.LayoutParams(-1, (6 * dp).toInt()).apply { topMargin = (8 * dp).toInt() }
        }
        header.addView(hLbl)
        header.addView(hCd)
        header.addView(hBar)
        heroLabel = hLbl; heroCountdown = hCd; heroProgress = hBar
        updateLiveHero()

        // Quick links
        val links = LinearLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() } }
        links.addView(Button(this).apply { text = getString(R.string.qibla); setOnClickListener { startActivity(Qibla.intent(this@MainActivity)) } },
            LinearLayout.LayoutParams(0, -2, 1f))
        links.addView(Button(this).apply {
            text = getString(R.string.post_salah_short)
            setOnClickListener { currentTab = 1; adhkarCat = AdhkarTab.CAT_POST_SALAH; render() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        links.addView(Button(this).apply { text = getString(R.string.ruqyah); setOnClickListener { startActivity(Intent(this@MainActivity, RuqyahActivity::class.java)) } },
            LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(links)

        newer?.let { r ->
            val u = card()
            u.addView(text(getString(R.string.update_available, r.name), 16f, c(R.color.emerald), true))
            if (r.notes.isNotBlank()) u.addView(text(r.notes, 13f, c(R.color.sub)))
            u.addView(Button(this).apply {
                text = getString(R.string.install_update)
                setOnClickListener {
                    Updater.downloadAndInstall(this@MainActivity, r)
                    Toast.makeText(this@MainActivity, getString(R.string.downloading), Toast.LENGTH_LONG).show()
                }
            })
        }

        // Day timetable with prev/next arrows & calendar picker
        val times = prefs.times(d)
        val labels = listOf(R.string.fajr, R.string.sunrise, R.string.dhuhr, R.string.asr, R.string.maghrib, R.string.isha)
        val tCard = card()
        val nav = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, (4 * dp).toInt()) }
        val dayPrefix = when (d) {
            today -> getString(R.string.today) + " · "
            today.plusDays(1) -> getString(R.string.tomorrow) + " · "
            today.minusDays(1) -> getString(R.string.yesterday) + " · "
            else -> ""
        }
        val dateText = d.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", loc))
        nav.addView(Button(this).apply {
            text = if (ar) "→" else "←"
            setOnClickListener { viewDate = d.minusDays(1); render() }
        }, LinearLayout.LayoutParams((48 * dp).toInt(), -2))
        nav.addView(Button(this).apply {
            text = "📅 $dayPrefix$dateText"
            setOnClickListener {
                android.app.DatePickerDialog(this@MainActivity, { _, y, m, dom ->
                    viewDate = LocalDate.of(y, m + 1, dom); render()
                }, d.year, d.monthValue - 1, d.dayOfMonth).show()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        nav.addView(Button(this).apply {
            text = if (ar) "←" else "→"
            setOnClickListener { viewDate = d.plusDays(1); render() }
        }, LinearLayout.LayoutParams((48 * dp).toInt(), -2))
        tCard.addView(nav)
        if (!isToday) {
            val subNav = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, (6 * dp).toInt()) }
            subNav.addView(text(prefs.hijriDate(d).format(DateTimeFormatter.ofPattern("d MMMM yyyy", loc)), 12f, c(R.color.sub)),
                LinearLayout.LayoutParams(0, -2, 1f))
            subNav.addView(text(getString(R.string.today), 13f, c(R.color.emerald), true).apply {
                setOnClickListener { viewDate = null; render() }
            })
            tCard.addView(subNav)
        } else if (afterIsha) {
            tCard.addView(text(getString(R.string.after_isha_today), 12f, c(R.color.gold), true).apply {
                setPadding(0, 0, 0, (6 * dp).toInt())
                setOnClickListener { viewDate = today.plusDays(1); render() }
            })
        }
        times.forEachIndexed { k, t ->
            val fardIndex = when (k) { 0 -> 0; 2 -> 1; 3 -> 2; 4 -> 3; 5 -> 4; else -> -1 }
            val isNext = isToday && fardIndex == nextI && nextT.toLocalDate() == today
            val row = LinearLayout(this).apply { setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt()) }
            val color = if (isNext) c(R.color.emerald) else c(R.color.text)
            val name = if (k == 2) Names.of(this, 1, d) else getString(labels[k])
            row.addView(text(name, 17f, color, isNext), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text(Widgets.fmt(t), 17f, color, true))
            tCard.addView(row)
        }
        val dow = d.dayOfWeek
        if (dow == java.time.DayOfWeek.THURSDAY || dow == java.time.DayOfWeek.FRIDAY) {
            val fa = prefs.firstAdhan(d.atStartOfDay(prefs.zone))
            val row = LinearLayout(this).apply { setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt()) }
            row.addView(text(getString(R.string.first_adhan), 17f, c(R.color.gold), true), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text(Widgets.fmt(fa), 17f, c(R.color.gold), true))
            tCard.addView(row)
        }

        // Collapsible Sunnah & Night Times card
        val sunCard = card()
        val expanded = prefs.opt("sunnah_expanded")
        val sunHdr = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { prefs.setOpt("sunnah_expanded", !expanded); render() }
        }
        sunHdr.addView(text(getString(R.string.sunnah_times), 14f, c(R.color.gold), true), LinearLayout.LayoutParams(0, -2, 1f))
        sunHdr.addView(text(if (expanded) "▲" else "▼", 13f, c(R.color.sub)))
        sunCard.addView(sunHdr)
        if (expanded) {
            val st = prefs.sunnah(d)
            val rows = listOf(
                getString(R.string.t_imsak) to Widgets.fmt(st.imsak),
                getString(R.string.t_duha) to "${Widgets.fmt(st.duhaStart)} – ${Widgets.fmt(st.duhaEnd)}",
                getString(R.string.t_midnight) to Widgets.fmt(st.midnight),
                getString(R.string.t_last_third) to Widgets.fmt(st.lastThird),
            )
            for ((lbl, valStr) in rows) {
                val r = LinearLayout(this).apply { setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt()) }
                r.addView(text(lbl, 14f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(text(valStr, 14f, c(R.color.emerald), true))
                sunCard.addView(r)
            }
        }
    }

    private fun renderSettings() {
        val ar = Names.isArabic(this)
        val today = ZonedDateTime.now(prefs.zone).toLocalDate()
        val d = viewDate ?: today
        val goldHdr = if ((resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES) 0xFFF5C84C.toInt() else 0xFFB88922.toInt()

        // 1. Language
        val langCard = card()
        langCard.addView(text(getString(R.string.language), 14f, c(R.color.sub), true))
        val langs = listOf("ar", "en", "system")
        langCard.addView(spinner(listOf("العربية", "English", getString(R.string.lang_system)), langs.indexOf(prefs.lang).coerceAtLeast(0)) {
            prefs.lang = langs[it]; Widgets.updateAll(this); recreate()
        })

        // 2. Location & Official Sync
        val cityCard = card()
        cityCard.addView(text(getString(R.string.city), 14f, c(R.color.sub), true))
        val names = PrayerCalc.cities.map { if (ar) it.ar else it.en } + listOfNotNull(prefs.custom?.en)
        cityCard.addView(spinner(names, prefs.cityIndex.coerceIn(0, names.lastIndex)) {
            if (it < PrayerCalc.cities.size) prefs.setOpt("auto_location", false)
            prefs.cityIndex = it; Official.syncIfNeeded(this, force = true) { runOnUiThread { refreshAll() } }; refreshAll()
        })
        val locRow = LinearLayout(this)
        locRow.addView(Button(this).apply { text = getString(R.string.my_location); setOnClickListener { useGps() } }, LinearLayout.LayoutParams(0, -2, 1f))
        locRow.addView(Button(this).apply { text = getString(R.string.search_city); setOnClickListener { searchCity() } }, LinearLayout.LayoutParams(0, -2, 1f))
        cityCard.addView(locRow)
        cityCard.addView(Switch(this).apply {
            text = getString(R.string.auto_location); textSize = 14f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt("auto_location"); setPadding(0, (6 * dp).toInt(), 0, 0)
            setOnCheckedChangeListener { _, on ->
                prefs.setOpt("auto_location", on)
                AutoLocation.syncPassiveRegistration(this@MainActivity)
                Scheduler.scheduleLocationCheck(this@MainActivity)
                if (on) {
                    if (!AutoLocation.hasPermission(this@MainActivity)) {
                        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 21)
                    } else {
                        AutoLocation.checkIfNeeded(this@MainActivity, force = true, onUpdated = { runOnUiThread { render() } })
                    }
                }
                render()
            }
        })
        if (prefs.opt("auto_location")) {
            when {
                !AutoLocation.hasPermission(this) -> cityCard.addView(text(getString(R.string.need_loc), 13f, 0xFFC0392B.toInt(), true).apply {
                    setPadding(0, (4 * dp).toInt(), 0, 0)
                    setOnClickListener {
                        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 21)
                    }
                })
                Build.VERSION.SDK_INT >= 29 && !AutoLocation.hasBackgroundPermission(this) -> cityCard.addView(text(getString(R.string.need_bg_loc), 13f, 0xFFC0392B.toInt(), true).apply {
                    setPadding(0, (4 * dp).toInt(), 0, 0)
                    setOnClickListener {
                        requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 22)
                    }
                })
            }
        }
        cityCard.addView(Switch(this).apply {
            text = getString(R.string.official_sync); textSize = 14f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.officialSync; setPadding(0, (6 * dp).toInt(), 0, 0)
            setOnCheckedChangeListener { _, on -> prefs.officialSync = on; Official.syncIfNeeded(this@MainActivity, force = true) { runOnUiThread { refreshAll() } }; refreshAll() }
        })
        val srcText = when {
            prefs.isOfficial(d) -> getString(R.string.src_official)
            prefs.isOnlineTimetable(d) -> getString(R.string.src_online, if (ar) prefs.effectiveMethod().nameAr else prefs.effectiveMethod().name)
            prefs.officialSync && prefs.city.qch > 0 -> getString(R.string.src_pending)
            else -> getString(R.string.src_calc)
        }
        cityCard.addView(text(srcText, 12f, c(R.color.sub)))
        if (prefs.officialSync) {
            cityCard.addView(Button(this).apply {
                text = getString(R.string.fetch_official_now)
                setOnClickListener {
                    isEnabled = false
                    Official.syncIfNeeded(this@MainActivity, force = true) { ok ->
                        runOnUiThread {
                            isEnabled = true
                            Toast.makeText(
                                this@MainActivity,
                                getString(if (ok) R.string.official_fetched else R.string.official_fetch_fail),
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshAll()
                        }
                    }
                }
            })
        }

        // 3. Alerts & Smart Audio
        val aCard = card()
        aCard.addView(text(getString(R.string.alerts), 14f, c(R.color.sub), true))
        val modes = listOf(getString(R.string.alert_full), getString(R.string.alert_short), getString(R.string.alert_off))
        for (i in listOf(0, 5, 6, 1, 2, 3, 4)) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val label = when (i) { 5 -> getString(R.string.sunrise); 6 -> getString(R.string.first_adhan); else -> Names.of(this, i) }
            row.addView(text(label, 16f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(spinner(modes, prefs.alert(i)) { prefs.setAlert(i, it); refreshAll() })
            aCard.addView(row)
        }
        val nm = getSystemService(NotificationManager::class.java)
        val notifOk = nm.areNotificationsEnabled()
        val exactOk = Scheduler.canExact(this)
        val status = when {
            !notifOk -> text(getString(R.string.need_notif), 14f, 0xFFC0392B.toInt(), true).apply { setOnClickListener { askNotif() } }
            !exactOk -> text(getString(R.string.need_alarm), 14f, 0xFFC0392B.toInt(), true).apply {
                setOnClickListener { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) } }
            else -> text(getString(R.string.ready), 14f, c(R.color.emerald), true)
        }
        status.setPadding(0, (10 * dp).toInt(), 0, (6 * dp).toInt())
        aCard.addView(status)
        aCard.addView(Switch(this).apply {
            text = getString(R.string.banner_switch); textSize = 15f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.showBanner; setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.showBanner = on; Banner.update(this@MainActivity) }
        })
        for ((k, l) in listOf(
            "sound_in_silent" to R.string.sound_in_silent,
            "fade_in" to R.string.fade_in,
            "stop_volume" to R.string.stop_volume,
            "stop_flip" to R.string.stop_flip,
        )) aCard.addView(Switch(this).apply {
            text = getString(l); textSize = 15f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt(k); setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.setOpt(k, on) }
        })
        aCard.addView(Switch(this).apply {
            text = getString(R.string.custom_vol); textSize = 15f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt("custom_vol"); setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.setOpt("custom_vol", on); render() }
        })
        if (prefs.opt("custom_vol")) {
            val vols = (20..100 step 10).toList()
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(text(getString(R.string.adhan_vol_pct), 14f, c(R.color.sub)), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(spinner(vols.map { "$it%" }, vols.indexOf(prefs.adhanVolPct).coerceAtLeast(0)) {
                prefs.adhanVolPct = vols[it]
            })
            aCard.addView(row)
        }
        // Pre-adhan reminder
        aCard.addView(Switch(this).apply {
            text = getString(R.string.pre_adhan); textSize = 15f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt("pre_adhan"); setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.setOpt("pre_adhan", on); refreshAll() }
        })
        if (prefs.opt("pre_adhan")) {
            val mins = (5..60).toList()
            for (i in 0..4) {
                val enabled = prefs.preAdhanEnabled(i)
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(CheckBox(this).apply {
                    text = Names.of(this@MainActivity, i) + " · " + getString(R.string.pre_adhan_before)
                    textSize = 14f; setTextColor(if (enabled) c(R.color.sub) else 0x805E6B66.toInt())
                    font?.let { typeface = it }; isChecked = enabled
                    setOnCheckedChangeListener { _, on -> prefs.setPreAdhanEnabled(i, on); refreshAll() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(spinner(mins.map { "$it" }, mins.indexOf(prefs.preAdhanMin(i)).coerceAtLeast(0)) {
                    prefs.setPreAdhanMin(i, mins[it]); refreshAll()
                }.apply { isEnabled = enabled; alpha = if (enabled) 1f else 0.4f })
                aCard.addView(row)
            }
            soundPicker(aCard, R.string.sound_pre_adhan, Sounds.short, prefs.preAdhanSound, "custom_pre_adhan", 13) { prefs.preAdhanSound = it }
        }
        // Iqama
        aCard.addView(Switch(this).apply {
            text = getString(R.string.iqama); textSize = 15f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt("iqama"); setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.setOpt("iqama", on); refreshAll() }
        })
        if (prefs.opt("iqama")) {
            val mins = (5..45).toList()
            for (i in 0..4) {
                val enabled = prefs.iqamaEnabled(i)
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(CheckBox(this).apply {
                    text = Names.of(this@MainActivity, i) + " · " + getString(R.string.iqama_after)
                    textSize = 14f; setTextColor(if (enabled) c(R.color.sub) else 0x805E6B66.toInt())
                    font?.let { typeface = it }; isChecked = enabled
                    setOnCheckedChangeListener { _, on -> prefs.setIqamaEnabled(i, on); refreshAll() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(spinner(mins.map { "$it" }, mins.indexOf(prefs.iqamaMin(i)).coerceAtLeast(0)) {
                    prefs.setIqamaMin(i, mins[it]); refreshAll()
                }.apply { isEnabled = enabled; alpha = if (enabled) 1f else 0.4f })
                aCard.addView(row)
            }
            soundPicker(aCard, R.string.sound_iqama, Sounds.short, prefs.iqamaSound, "custom_iqama", 12) { prefs.iqamaSound = it }
        }
        soundPicker(aCard, R.string.sound_full, Sounds.full, prefs.fullSound, "custom_full", 10) { prefs.fullSound = it }
        soundPicker(aCard, R.string.sound_fajr, Sounds.fajr, prefs.fajrSound, "custom_fajr", 14) { prefs.fajrSound = it }
        soundPicker(aCard, R.string.sound_short, Sounds.short, prefs.shortSound, "custom_short", 11) { prefs.shortSound = it }
        aCard.addView(Button(this).apply { text = getString(R.string.test_full); setOnClickListener { test(ALERT_FULL) } })
        aCard.addView(Button(this).apply { text = getString(R.string.test_short); setOnClickListener { test(ALERT_SHORT) } })
        if (prefs.opt("pre_adhan")) aCard.addView(Button(this).apply { text = getString(R.string.test_pre_adhan); setOnClickListener { test(ALERT_PRE_ADHAN) } })
        if (prefs.opt("iqama")) aCard.addView(Button(this).apply { text = getString(R.string.test_iqama); setOnClickListener { test(ALERT_IQAMA) } })
        aCard.addView(text(getString(R.string.battery_tip), 12f, c(R.color.sub)).apply {
            setPadding(0, (6 * dp).toInt(), 0, 0)
            setOnClickListener { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        })

        // 4. Mosque Quiet Mode (Auto-DND)
        val dndCard = card()
        dndCard.addView(text(getString(R.string.dnd_title), 14f, c(R.color.sub), true))
        dndCard.addView(Switch(this).apply {
            text = getString(R.string.dnd_enable); textSize = 15f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt("auto_dnd"); setPadding(0, (6 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on ->
                prefs.setOpt("auto_dnd", on)
                if (on && !PrayerQuietMode.hasAccess(this@MainActivity)) PrayerQuietMode.openSettings(this@MainActivity)
                refreshAll()
            }
        })
        if (prefs.opt("auto_dnd")) {
            if (!PrayerQuietMode.hasAccess(this)) {
                dndCard.addView(text(getString(R.string.dnd_need_access), 13f, 0xFFC0392B.toInt(), true).apply {
                    setOnClickListener { PrayerQuietMode.openSettings(this@MainActivity) }
                })
            } else {
                dndCard.addView(Switch(this).apply {
                    text = getString(R.string.dnd_at_iqama); textSize = 14f; setTextColor(c(R.color.text)); font?.let { typeface = it }
                    isChecked = prefs.dndStartAtIqama
                    setOnCheckedChangeListener { _, on -> prefs.dndStartAtIqama = on; Scheduler.scheduleAll(this@MainActivity) }
                })
                val durs = listOf(10, 15, 20, 25, 30, 45)
                val r1 = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                r1.addView(text(getString(R.string.dnd_duration), 14f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
                r1.addView(spinner(durs.map { "$it min" }, durs.indexOf(prefs.dndDurationMin).coerceAtLeast(0)) {
                    prefs.dndDurationMin = durs[it]; Scheduler.scheduleAll(this@MainActivity)
                })
                dndCard.addView(r1)
                val jDurs = listOf(30, 40, 45, 60)
                val r2 = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                r2.addView(text(getString(R.string.dnd_jumuah_duration), 14f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
                r2.addView(spinner(jDurs.map { "$it min" }, jDurs.indexOf(prefs.dndJumuahMin).coerceAtLeast(0)) {
                    prefs.dndJumuahMin = jDurs[it]; Scheduler.scheduleAll(this@MainActivity)
                })
                dndCard.addView(r2)
                for (i in 0..4) {
                    dndCard.addView(CheckBox(this).apply {
                        text = Names.of(this@MainActivity, i); textSize = 14f; setTextColor(c(R.color.sub)); font?.let { typeface = it }
                        isChecked = prefs.dndEnabled(i)
                        setOnCheckedChangeListener { _, on -> prefs.setDndEnabled(i, on); Scheduler.scheduleAll(this@MainActivity) }
                    })
                }
            }
        }

        // 5. Sunnah, Adhkar & Fasting Reminders
        val remCard = card()
        remCard.addView(text(getString(R.string.reminders_title), 14f, c(R.color.sub), true))
        val imsakOpts = listOf(5, 10, 15, 20, 30)
        val imRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        imRow.addView(text(getString(R.string.imsak_before_fajr), 14f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
        imRow.addView(spinner(imsakOpts.map { "$it min" }, imsakOpts.indexOf(prefs.imsakMin).coerceAtLeast(0)) {
            prefs.imsakMin = imsakOpts[it]; Scheduler.scheduleAll(this)
        })
        remCard.addView(imRow)
        for ((k, l) in listOf(
            "suhoor_alert" to R.string.o_suhoor_alert,
            "tahajjud_alert" to R.string.o_tahajjud_alert,
            "adhkar_morning" to R.string.o_adhkar_morning,
            "adhkar_evening" to R.string.o_adhkar_evening,
            "fast_mon_thu" to R.string.o_fast_mon_thu,
            "fast_white_days" to R.string.o_fast_white_days,
        )) remCard.addView(Switch(this).apply {
            text = getString(l); textSize = 14f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt(k); setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.setOpt(k, on); Scheduler.scheduleAll(this@MainActivity) }
        })

        // 6. Widget and banner options
        val oCard = card()
        oCard.addView(text(getString(R.string.widget_options), 14f, c(R.color.sub), true))
        fun optSwitch(key: String, label: Int) = oCard.addView(Switch(this).apply {
            text = getString(label); textSize = 15f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt(key); setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.setOpt(key, on); Scheduler.scheduleAll(this@MainActivity); Widgets.updateAll(this@MainActivity) }
        })
        oCard.addView(Switch(this).apply {
            text = getString(R.string.h24); textSize = 15f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.h24; setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.h24 = on; refreshAll() }
        })
        Options.widget.forEach { (k, l) -> optSwitch(k, l) }
        oCard.addView(text(getString(R.string.banner_options), 14f, c(R.color.sub), true).apply { setPadding(0, (12 * dp).toInt(), 0, 0) })
        Options.banner.forEach { (k, l) -> optSwitch(k, l) }

        // 7. Calculation & Hijri Offset
        val sCard = card()
        sCard.addView(text(getString(R.string.settings), 14f, goldHdr, true))
        sCard.addView(Switch(this).apply {
            text = getString(R.string.auto_method); textSize = 14f; setTextColor(c(R.color.text)); font?.let { typeface = it }
            isChecked = prefs.opt("auto_method"); setPadding(0, (6 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on ->
                prefs.setOpt("auto_method", on)
                prefs.clearOnlineCache()
                Official.syncIfNeeded(this@MainActivity, force = true) { runOnUiThread { refreshAll() } }
                refreshAll()
            }
        })
        val effIdx = prefs.effectiveMethodIndex()
        if (prefs.opt("auto_method")) {
            val effName = if (ar) PrayerCalc.methods[effIdx].nameAr else PrayerCalc.methods[effIdx].name
            sCard.addView(text(getString(R.string.auto_method_active, effName), 12f, c(R.color.sub)))
        }
        sCard.addView(text(getString(R.string.method), 13f, c(R.color.text)))
        sCard.addView(spinner(PrayerCalc.methods.map { if (ar) it.nameAr else it.name }, effIdx) {
            prefs.setOpt("auto_method", false)
            prefs.methodIndex = it
            prefs.clearOnlineCache()
            Official.syncIfNeeded(this, force = true) { runOnUiThread { refreshAll() } }
            refreshAll()
        })
        sCard.addView(text(getString(R.string.asr_method), 13f, c(R.color.text)))
        sCard.addView(spinner(listOf(getString(R.string.asr_std), getString(R.string.asr_hanafi)), if (prefs.hanafi) 1 else 0) {
            prefs.hanafi = it == 1
            prefs.clearOnlineCache()
            Official.syncIfNeeded(this, force = true) { runOnUiThread { refreshAll() } }
            refreshAll()
        })
        val hOffsets = (-2..2).toList()
        val hRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        hRow.addView(text(getString(R.string.hijri_offset), 14f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
        hRow.addView(spinner(hOffsets.map { if (it > 0) "+$it" else "$it" }, hOffsets.indexOf(prefs.hijriOffset)) {
            prefs.hijriOffset = hOffsets[it]; refreshAll()
        })
        sCard.addView(hRow)
        sCard.addView(text(getString(R.string.adjust), 13f, c(R.color.text)).apply { setPadding(0, (8 * dp).toInt(), 0, 0) })
        val range = (-15..15).toList()
        for (i in 0..4) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(text(Names.of(this, i), 15f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(spinner(range.map { if (it > 0) "+$it" else "$it" }, range.indexOf(prefs.adj(i))) { prefs.setAdj(i, range[it]); refreshAll() })
            sCard.addView(row)
        }

        // 8. Version and updates
        val vCard = card()
        vCard.addView(text(getString(R.string.version, BuildConfig.VERSION_NAME), 14f, c(R.color.sub), true))
        updateMsg?.let { vCard.addView(text(it, 13f, c(R.color.text))) }
        vCard.addView(Button(this).apply { text = getString(R.string.check_updates); setOnClickListener { checkUpdates(true) } })
        val uCard = card()
        uCard.addView(text(if (ar) "اتحاد سهل" else "Sahl Union", 13f, goldHdr, true))
        uCard.addView(SahlUnionApps.strip(this, c(R.color.sub)))
    }

    private fun askNotif() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun test(mode: Int) {
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) { askNotif(); return }
        Scheduler.scheduleTest(this, mode)
        Toast.makeText(this, getString(R.string.test_set), Toast.LENGTH_LONG).show()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        AutoLocation.syncPassiveRegistration(this)
        Scheduler.scheduleLocationCheck(this)
        when {
            rc == 20 && r.any { it == PackageManager.PERMISSION_GRANTED } -> useGps()
            rc == 21 && r.any { it == PackageManager.PERMISSION_GRANTED } -> {
                AutoLocation.checkIfNeeded(this, force = true, onUpdated = { runOnUiThread { render() } })
                refreshAll()
            }
            rc == 22 && !AutoLocation.hasBackgroundPermission(this) -> {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            else -> refreshAll()
        }
    }
}
