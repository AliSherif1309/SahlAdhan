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
    companion object {
        private const val STATE_TAB = "state_tab"
        private const val STATE_ADHKAR_CAT = "state_adhkar_cat"
        private const val STATE_VIEW_DATE = "state_view_date"
        private const val STATE_CAL_MONTH = "state_cal_month"
        private const val STATE_SCROLL_Y = "state_scroll_y"

        private var updateChecked = false
        private var updatePrompted = false
        private var cachedNewer: Updater.Release? = null
    }

    private lateinit var prefs: Prefs
    private val toolsHub by lazy { AdhanToolsHub(this) }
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
    private var pendingScrollY = 0
    private val font get() = SahlUi.font(this)

    private var backCallback: Any? = null
    private var backRegistered = false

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

    override fun attachBaseContext(newBase: Context) {
        runCatching { SahlCore.catchCrashes(newBase) }
        super.attachBaseContext(runCatching { newBase.localized() }.getOrDefault(newBase))
    }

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
        parent.addView(text(getString(title), 13f, c(R.color.text)).apply { setPadding(0, (10 * dp).toInt(), 0, (2 * dp).toInt()) })
        val avail = Sounds.available(this, list, customKey)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val sel = avail.indexOfFirst { it.key == current }.coerceAtLeast(0)
        row.addView(spinner(avail.map { fmtNum(getString(it.label)) }, sel) { save(avail[it].key); refreshAll() },
            LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(
            SahlUi.pillButton(this, getString(R.string.preview), iconRes = R.drawable.ic_play, compact = true) {
                play(avail[sel].key)
            },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = (6 * dp).toInt() },
        )
        row.addView(
            SahlUi.pillButton(this, getString(R.string.stop), iconRes = R.drawable.ic_stop, compact = true) {
                stopPreview()
            },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = (6 * dp).toInt() },
        )
        parent.addView(row)
        parent.addView(
            SahlUi.pillButton(this, getString(R.string.pick_file), iconRes = R.drawable.ic_folder, compact = true) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), pickCode)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * dp).toInt() },
        )
    }

    @Deprecated("Activity result")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (res != RESULT_OK) return
        if (req == AdhanToolsHub.EXPORT || req == AdhanToolsHub.IMPORT) {
            val previousLanguage = prefs.lang
            toolsHub.onDocument(req, uri) { applyRestoredSettings(previousLanguage) }
            return
        }
        if (req !in 10..14) return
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
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.custom_save_fail), Toast.LENGTH_SHORT).show()
        }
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
                else Toast.makeText(this, getString(R.string.loc_updated_title, label), Toast.LENGTH_SHORT).show()
                refreshAll()
            }
        }
    }

    /** Name the place (reverse geocode), then save it as "my location" */
    private fun saveLocation(lat: Double, lng: Double, name: String?, country: String = "") {
        Thread {
            val geo = if (name == null) AutoLocation.reverseGeocode(this, lat, lng)
            else AutoLocation.GeoInfo(name, country)
            prefs.setCustom(geo.label, lat, lng, java.time.ZoneId.systemDefault().id, geo.countryCode)
            if (name == null) AutoLocation.markUpdated(this)
            runOnUiThread {
                Official.syncIfNeeded(this, force = true, updateTzFromMeta = (name != null)) { runOnUiThread { refreshAll() } }
                refreshAll()
            }
        }.start()
    }

    private fun searchCity() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val input = EditText(this).apply {
            hint = getString(R.string.search_hint)
            setTextColor(c(R.color.text))
            setHintTextColor(c(R.color.sub))
            SahlUi.applyFont(this)
            setSingleLine(true)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(c(R.color.bg))
                cornerRadius = 14 * dp
                setStroke((1 * dp).toInt().coerceAtLeast(1), 0x440B5D4B)
            }
        }
        box.addView(input, LinearLayout.LayoutParams(-1, -2))
        box.addView(text(getString(R.string.search_offline_hint), 11.5f, c(R.color.sub)).apply {
            setPadding((4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt(), 0)
        })
        SahlUi.sahlDialog(
            ctx = this,
            title = getString(R.string.search_city),
            bodyView = box,
            positiveLabel = getString(R.string.search_action),
            negativeLabel = getString(android.R.string.cancel),
            onPositive = {
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) Thread {
                    val ar = Names.isArabic(this)
                    data class SearchHit(
                        val label: String,
                        val name: String,
                        val lat: Double,
                        val lng: Double,
                        val tz: String?,
                        val country: String,
                        val elev: Double,
                    )
                    val offlineHits = PrayerCalc.searchOfflineCities(q).map { city ->
                        val display = if (ar) "${city.ar} (${city.en})" else "${city.en} (${city.ar})"
                        SearchHit(display, if (ar) city.ar else city.en, city.lat, city.lng, city.tz, city.country, city.elev)
                    }
                    val geoHits = try {
                        @Suppress("DEPRECATION")
                        (android.location.Geocoder(this, resources.configuration.locales[0]).getFromLocationName(q, 8) ?: emptyList()).map { x ->
                            val lbl = listOfNotNull(x.locality ?: x.featureName, x.adminArea, x.countryName).distinct().joinToString("، ")
                            SearchHit(lbl, x.locality ?: x.featureName ?: lbl, x.latitude, x.longitude, null, x.countryCode ?: "", 0.0)
                        }
                    } catch (_: Exception) { emptyList() }
                    val combined = (offlineHits + geoHits).distinctBy { "${(it.lat * 10).toInt()}_${(it.lng * 10).toInt()}" }.take(10)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (combined.isEmpty()) Toast.makeText(this, getString(R.string.no_results), Toast.LENGTH_LONG).show()
                        else {
                            val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                            lateinit var sheet: android.app.Dialog
                            combined.forEach { hit ->
                                listBox.addView(
                                    text(hit.label, 15f, c(R.color.text), false).apply {
                                        setPadding((12 * dp).toInt(), (13 * dp).toInt(), (12 * dp).toInt(), (13 * dp).toInt())
                                        background = SahlUi.rippleSurface(
                                            bgColor = android.graphics.Color.TRANSPARENT,
                                            rippleColor = 0x1A0B5D4B,
                                            cornerRadiusPx = 12 * dp,
                                        )
                                        setOnClickListener {
                                            sheet.dismiss()
                                            prefs.setOpt("auto_location", false)
                                            if (hit.tz != null) {
                                                prefs.setCustom(hit.name, hit.lat, hit.lng, hit.tz, hit.country, hit.elev)
                                                Official.syncIfNeeded(this@MainActivity, force = true) { runOnUiThread { refreshAll() } }
                                                refreshAll()
                                            } else {
                                                saveLocation(hit.lat, hit.lng, hit.name, hit.country)
                                            }
                                        }
                                    },
                                    LinearLayout.LayoutParams(-1, -2),
                                )
                            }
                            sheet = SahlUi.sahlBottomSheet(
                                ctx = this,
                                title = getString(R.string.search_city),
                                bodyView = listBox,
                                negativeLabel = getString(android.R.string.cancel),
                            )
                        }
                    }
                }.start()
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        SahlCore.catchCrashes(this)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        calMonth = YearMonth.now(prefs.zone)
        Scheduler.ensureChannels(this)
        newer = cachedNewer

        if (savedInstanceState != null) {
            currentTab = savedInstanceState.getInt(STATE_TAB, 0).coerceIn(0, 3)
            adhkarCat = savedInstanceState.getString(STATE_ADHKAR_CAT) ?: AdhkarTab.CAT_MORNING
            viewDate = savedInstanceState.getString(STATE_VIEW_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            calMonth = savedInstanceState.getString(STATE_CAL_MONTH)?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
                ?: YearMonth.now(prefs.zone)
            pendingScrollY = savedInstanceState.getInt(STATE_SCROLL_Y, 0)
        } else {
            handleIntentExtras(intent)
        }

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
        SahlUi.applySystemBarAppearance(this)
        root.post { SahlUi.applySystemBarAppearance(this) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, currentTab)
        outState.putString(STATE_ADHKAR_CAT, adhkarCat)
        viewDate?.let { outState.putString(STATE_VIEW_DATE, it.toString()) }
        if (::calMonth.isInitialized) outState.putString(STATE_CAL_MONTH, calMonth.toString())
        if (::scroll.isInitialized) outState.putInt(STATE_SCROLL_Y, scroll.scrollY)
    }

    override fun onDestroy() {
        toolsHub.dismissPermissions()
        if (backRegistered) {
            SahlUi.unregisterBackCallback(this, backCallback)
            backCallback = null
            backRegistered = false
        }
        super.onDestroy()
    }

    private fun shouldInterceptBack(): Boolean = currentTab != 0 || viewDate != null

    private fun handleBackAction(): Boolean {
        if (currentTab != 0) {
            currentTab = 0
            scroll.scrollTo(0, 0)
            render()
            return true
        }
        if (viewDate != null) {
            viewDate = null
            render()
            return true
        }
        return false
    }

    private fun syncBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return
        val want = shouldInterceptBack()
        if (want && !backRegistered) {
            backCallback = SahlUi.registerBackCallback(this) { handleBackAction() }
            backRegistered = backCallback != null
        } else if (!want && backRegistered) {
            SahlUi.unregisterBackCallback(this, backCallback)
            backCallback = null
            backRegistered = false
        }
    }

    @Deprecated("Back navigation")
    override fun onBackPressed() {
        if (!handleBackAction()) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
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
            if (it in listOf(AdhkarTab.CAT_MORNING, AdhkarTab.CAT_EVENING, AdhkarTab.CAT_POST_SALAH, AdhkarTab.CAT_SLEEP, AdhkarTab.CAT_DUAS, AdhkarTab.CAT_TASBIH)) {
                adhkarCat = it
            }
        }
    }

    private var newer: Updater.Release? = null
    private var updateMsg: String? = null

    override fun onResume() {
        super.onResume()
        toolsHub.refreshPermissions()
        Widgets.arabicNumerals = prefs.useArabicNumerals
        prefsRev++; heroCache = null
        Scheduler.scheduleAll(this); Widgets.updateAll(this); render()
        if (pendingScrollY > 0) {
            val targetY = pendingScrollY
            pendingScrollY = 0
            scroll.post { scroll.scrollTo(0, targetY) }
        }
        Official.syncIfNeeded(this) { ok -> if (ok) runOnUiThread { prefsRev++; heroCache = null; Widgets.updateAll(this); render() } }
        AutoLocation.syncPassiveRegistration(this)
        AutoLocation.checkIfNeeded(this, onUpdated = { runOnUiThread { prefsRev++; heroCache = null; Widgets.updateAll(this); render() } })
        if (!updateChecked) { updateChecked = true; checkUpdates(false) }
        tickerHandler.removeCallbacks(ticker)
        tickerHandler.post(ticker)
    }

    private fun checkUpdates(manual: Boolean) {
        if (manual) { updateMsg = getString(R.string.checking); render() }
        Thread {
            val r = Updater.fetchNewer()
            runOnUiThread {
                newer = r
                cachedNewer = r
                updateMsg = if (r == null && manual) getString(R.string.up_to_date) else null
                render()
                if (r != null && (manual || !updatePrompted) && !isFinishing && !isDestroyed) {
                    updatePrompted = true
                    SahlUi.sahlDialog(
                        ctx = this,
                        title = getString(R.string.update_available, r.name),
                        message = r.notes.ifBlank { getString(R.string.install_update) },
                        positiveLabel = getString(R.string.install_update),
                        negativeLabel = getString(android.R.string.cancel),
                        onPositive = {
                            Updater.downloadAndInstall(this, r)
                            Toast.makeText(this, getString(R.string.downloading), Toast.LENGTH_LONG).show()
                        },
                    )
                }
                if (manual) {
                    Toast.makeText(this, if (r != null) getString(R.string.update_available, r.name)
                                         else getString(R.string.up_to_date), Toast.LENGTH_LONG).show()
                    if (r != null) scroll.post { scroll.smoothScrollTo(0, 0) }
                }
            }
        }.start()
    }

    private fun refreshAll() {
        Widgets.arabicNumerals = prefs.useArabicNumerals
        prefsRev++; heroCache = null
        Scheduler.scheduleAll(this)
        Widgets.updateAll(this)
        SahlPrayerStateProvider.notifyStateChanged(this)
        render()
    }

    private fun fmtNum(s: String): String = NumeralFormatter.formatDigits(s, prefs.useArabicNumerals)

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
        background = GradientDrawable().apply { setColor(c(R.color.card)); cornerRadius = 18 * dp }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * dp).toInt() }
        body.addView(this)
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = SahlUi.text(this, s, size, color, bold)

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
            Triple(0, R.drawable.ic_mosque, R.string.tab_today),
            Triple(1, R.drawable.ic_adhkar, R.string.tab_adhkar),
            Triple(2, R.drawable.ic_calendar, R.string.tab_calendar),
            Triple(3, R.drawable.ic_settings, R.string.tab_settings),
        )
        for ((idx, iconRes, labelId) in tabs) {
            val active = idx == currentTab
            val tint = if (active) c(R.color.emerald) else c(R.color.sub)
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, (6 * dp).toInt(), 0, (4 * dp).toInt())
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
            item.addView(
                SahlUi.iconView(this, iconRes, 21, tint).apply {
                    layoutParams = LinearLayout.LayoutParams((21 * dp).toInt(), (21 * dp).toInt()).apply {
                        bottomMargin = (2 * dp).toInt()
                    }
                },
            )
            item.addView(text(getString(labelId), 11f, tint, active).apply {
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
            cdView.text = fmtNum(String.format(Locale.ENGLISH, "%02d:%02d", remSec / 60, remSec % 60))
            bar.progress = (((totalSec - remSec) * 1000L) / totalSec).toInt().coerceIn(0, 1000)
        } else {
            val remSec = Duration.between(now, nextT).seconds.coerceAtLeast(0L)
            val totalSec = Duration.between(lastTime, nextT).seconds.coerceAtLeast(1L)
            val afterIsha = nextT.toLocalDate().isAfter(today)
            val prefix = if (afterIsha) "${getString(R.string.next)} (${getString(R.string.tomorrow)})" else getString(R.string.next)
            lblView.text = "$prefix: ${Names.of(this, nextI, nextT.toLocalDate())}  ${Widgets.fmt(nextT, prefs.useArabicNumerals)}"
            cdView.text = fmtNum(String.format(Locale.ENGLISH, "%02d:%02d:%02d", remSec / 3600, (remSec % 3600) / 60, remSec % 60))
            bar.progress = (((totalSec - remSec) * 1000L) / totalSec).toInt().coerceIn(0, 1000)
        }
    }

    private fun render() {
        body.removeAllViews()
        heroCountdown = null; heroLabel = null; heroProgress = null
        renderNavBar()
        syncBackCallback()
        when (currentTab) {
            0 -> renderToday()
            1 -> AdhkarTab.render(this, body, dp, font, adhkarCat) { adhkarCat = it; render() }
            2 -> CalendarTab.render(
                this, body, prefs, dp, font, calMonth,
                onChangeMonth = { calMonth = it; render() },
                onSelectDay = { selected ->
                    val today = ZonedDateTime.now(prefs.zone).toLocalDate()
                    viewDate = if (selected == today) null else selected
                    currentTab = 0
                    scroll.scrollTo(0, 0)
                    render()
                },
            )
            else -> renderSettings()
        }
    }

    private fun shareTodayTimes(day: LocalDate, times: List<ZonedDateTime>) {
        val ar = Names.isArabic(this)
        val loc = resources.configuration.locales[0]
        val cityName = prefs.city.let { if (ar) it.ar else it.en }
        val labels = listOf(R.string.fajr, R.string.sunrise, R.string.dhuhr, R.string.asr, R.string.maghrib, R.string.isha)
        val sb = StringBuilder()
        sb.append(getString(R.string.app_name)).append(" — ").append(cityName).append("\n")
        sb.append(fmtNum(day.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", loc)))).append(" · ")
        sb.append(fmtNum(prefs.hijriDate(day).format(DateTimeFormatter.ofPattern("d MMMM yyyy", loc)))).append("\n\n")
        times.forEachIndexed { k, t ->
            val name = if (k == 2) Names.of(this, 1, day) else getString(labels[k])
            sb.append(name).append(": ").append(Widgets.fmt(t, prefs.useArabicNumerals)).append("\n")
        }
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sb.toString().trim()),
                getString(R.string.share_today),
            )
        )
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
        val city = prefs.city
        val todaySunnah = prefs.sunnah(today)

        // Live Adhan Playing banner -> one tap to silence from inside the app
        if (AdhanService.isPlaying()) {
            val stopBar = SahlUi.pillButton(
                this,
                getString(R.string.stop_adhan_now),
                iconRes = R.drawable.ic_stop,
                primary = true,
            ) {
                AdhanService.stopNow(this@MainActivity)
                render()
            }
            body.addView(stopBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).toInt() })
        }

        // Actionable Readiness Warning banner if core alert permissions are missing
        val nm = getSystemService(NotificationManager::class.java)
        val notifOk = nm.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        val exactOk = Scheduler.canExact(this)
        if (!notifOk || !exactOk) {
            val warnCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                background = GradientDrawable().apply {
                    setColor(if (SahlUi.isNight(this@MainActivity)) 0x339B6912 else 0x1FD4AF37)
                    cornerRadius = 16 * dp
                    setStroke((1 * dp).toInt().coerceAtLeast(1), 0x88D4AF37.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).toInt() }
                setOnClickListener { toolsHub.showPermissions() }
            }
            warnCard.addView(
                text(getString(R.string.readiness_banner_title), 13f, c(R.color.text), true),
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (8 * dp).toInt() },
            )
            warnCard.addView(
                SahlUi.pillButton(this, getString(R.string.readiness_banner_cta), primary = true, compact = true) {
                    toolsHub.showPermissions()
                },
                LinearLayout.LayoutParams(-2, -2),
            )
            body.addView(warnCard)
        }

        // Hero card with live countdown, Qibla bearing & contextual spiritual pill
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(c(R.color.emerald), c(R.color.emerald_dark))).apply {
                cornerRadius = 22 * dp
                setStroke((1 * dp).toInt().coerceAtLeast(1), 0x44F5C84C)
            }
        }
        body.addView(header)
        header.addView(text(getString(R.string.app_name) + " · " + city.let { if (ar) it.ar else it.en }, 14.5f, c(R.color.gold), true))
        header.addView(text(fmtNum(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", loc))), 13f, 0xFFFFFFFF.toInt()))
        header.addView(text(fmtNum(prefs.hijriDate(today).format(DateTimeFormatter.ofPattern("d MMMM yyyy", loc))), 12f, 0xFFCFE3DC.toInt()))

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

        // Contextual hero status chips: Qibla bearing + active Sunnah/Spiritual badge
        val heroMetaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() }
        }
        val bearingDeg = kotlin.math.round(PrayerCalc.qiblaBearing(city.lat, city.lng)).toInt() % 360
        val distKm = kotlin.math.round(PrayerCalc.qiblaDistanceKm(city.lat, city.lng)).toInt()
        val qiblaText = if (distKm >= 20) {
            fmtNum(getString(R.string.qibla_bearing_short, bearingDeg) + " · " + getString(R.string.qibla_distance_km, distKm))
        } else {
            fmtNum(getString(R.string.qibla_bearing_short, bearingDeg))
        }
        val qiblaChip = SahlUi.statusPill(this, qiblaText, 0x29FFFFFF, 0xFFF5C84C.toInt(), R.drawable.ic_qibla).apply {
            setOnClickListener { startActivity(Qibla.intent(this@MainActivity)) }
        }
        heroMetaRow.addView(qiblaChip)
        header.addView(heroMetaRow)

        val hDayToday = prefs.hijriDate(today).get(java.time.temporal.ChronoField.DAY_OF_MONTH)
        val contextBadgeRes: Int? = when {
            !now.isBefore(todaySunnah.duhaStart) && now.isBefore(todaySunnah.duhaEnd) -> R.string.sunnah_badge_duha
            !now.isBefore(todaySunnah.lastThird) || now.isBefore(prefs.times(today)[0]) &&
                !now.isBefore(prefs.sunnah(today.minusDays(1)).lastThird) -> R.string.sunnah_badge_last_third
            today.dayOfWeek == java.time.DayOfWeek.FRIDAY -> R.string.sunnah_badge_jumuah
            hDayToday in 13..15 -> R.string.sunnah_badge_fast_white
            today.dayOfWeek == java.time.DayOfWeek.MONDAY || today.dayOfWeek == java.time.DayOfWeek.THURSDAY -> R.string.sunnah_badge_fast_mon_thu
            else -> null
        }
        if (contextBadgeRes != null) {
            header.addView(
                SahlUi.statusPill(this, getString(contextBadgeRes), 0x33F5C84C, 0xFFFFFFFF.toInt()).apply {
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = (6 * dp).toInt() }
                },
            )
        }

        // Quick links
        val links = LinearLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() } }
        links.addView(
            SahlUi.pillButton(this, getString(R.string.qibla), iconRes = R.drawable.ic_qibla, outlined = true, compact = true) {
                startActivity(Qibla.intent(this@MainActivity))
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
        )
        links.addView(
            SahlUi.pillButton(this, getString(R.string.post_salah_short), iconRes = R.drawable.ic_adhkar, outlined = true, compact = true) {
                currentTab = 1; adhkarCat = AdhkarTab.CAT_POST_SALAH; render()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
        )
        links.addView(
            SahlUi.pillButton(this, getString(R.string.ruqyah), iconRes = R.drawable.ic_ruqyah, outlined = true, compact = true) {
                startActivity(Intent(this@MainActivity, RuqyahActivity::class.java))
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        body.addView(links)
        body.addView(
            SahlUi.pillButton(this, getString(R.string.season_sheet_title), iconRes = R.drawable.ic_moon, outlined = true, compact = true) {
                SeasonalWorship.showSheet(this@MainActivity)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * dp).toInt() },
        )

        newer?.let { r ->
            val u = card()
            u.addView(text(getString(R.string.update_available, r.name), 16f, c(R.color.emerald), true))
            if (r.notes.isNotBlank()) u.addView(text(r.notes, 13f, c(R.color.sub)))
            u.addView(
                SahlUi.pillButton(this, getString(R.string.install_update), primary = true) {
                    Updater.downloadAndInstall(this@MainActivity, r)
                    Toast.makeText(this@MainActivity, getString(R.string.downloading), Toast.LENGTH_LONG).show()
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * dp).toInt() },
            )
        }

        // Interactive Day timetable with prev/next arrows, prayer check-off, inline iqama & quick alert toggle
        val times = prefs.times(d)
        val labels = listOf(R.string.fajr, R.string.sunrise, R.string.dhuhr, R.string.asr, R.string.maghrib, R.string.isha)
        val tCard = card()
        val nav = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, (6 * dp).toInt()) }
        val dayPrefix = when (d) {
            today -> getString(R.string.today) + " · "
            today.plusDays(1) -> getString(R.string.tomorrow) + " · "
            today.minusDays(1) -> getString(R.string.yesterday) + " · "
            else -> ""
        }
        val dateText = fmtNum(d.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", loc)))
        nav.addView(
            SahlUi.iconButton(this, R.drawable.ic_arrow_back, getString(R.string.prev_day)) {
                viewDate = d.minusDays(1); render()
            },
            LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()),
        )
        nav.addView(
            SahlUi.pillButton(this, "$dayPrefix$dateText", iconRes = R.drawable.ic_calendar, compact = true) {
                android.app.DatePickerDialog(this@MainActivity, R.style.SahlDatePickerTheme, { _, y, m, dom ->
                    viewDate = LocalDate.of(y, m + 1, dom); render()
                }, d.year, d.monthValue - 1, d.dayOfMonth).show()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = (6 * dp).toInt()
                marginEnd = (6 * dp).toInt()
            },
        )
        nav.addView(
            SahlUi.iconButton(this, R.drawable.ic_arrow_forward, getString(R.string.next_day)) {
                viewDate = d.plusDays(1); render()
            },
            LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()),
        )
        tCard.addView(nav)
        if (!isToday) {
            val subNav = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, (6 * dp).toInt()) }
            subNav.addView(text(fmtNum(prefs.hijriDate(d).format(DateTimeFormatter.ofPattern("d MMMM yyyy", loc))), 12f, c(R.color.sub)),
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
        val canTrackDay = !d.isAfter(today)
        val showIqama = prefs.opt("iqama")
        times.forEachIndexed { k, t ->
            val fardIndex = when (k) { 0 -> 0; 2 -> 1; 3 -> 2; 4 -> 3; 5 -> 4; else -> -1 }
            val isNext = isToday && fardIndex == nextI && nextT.toLocalDate() == today
            val isPassed = isToday && t.isBefore(now) && !isNext
            val prayed = fardIndex in 0..4 && canTrackDay && PrayerTracker.isPrayed(this, d, fardIndex)
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
                if (isNext) {
                    background = GradientDrawable().apply {
                        setColor(if (SahlUi.isNight(this@MainActivity)) 0x261E8A70 else 0x160B5D4B)
                        cornerRadius = 12 * dp
                        setStroke((1 * dp).toInt().coerceAtLeast(1), 0x440B5D4B)
                    }
                }
            }

            // Prayer tracker circle for the 5 Fard prayers on today & past days
            if (fardIndex in 0..4 && canTrackDay) {
                val circleSize = (24 * dp).toInt()
                val checkCircle = FrameLayout(this).apply {
                    isClickable = true
                    isFocusable = true
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (prayed) c(R.color.emerald) else android.graphics.Color.TRANSPARENT)
                        setStroke((1.5f * dp).toInt().coerceAtLeast(2), if (prayed) c(R.color.emerald) else c(R.color.sub))
                    }
                    layoutParams = LinearLayout.LayoutParams(circleSize, circleSize).apply {
                        marginEnd = (10 * dp).toInt()
                    }
                    if (prayed) {
                        addView(
                            SahlUi.iconView(this@MainActivity, R.drawable.ic_check, 14, 0xFFFFFFFF.toInt()),
                            FrameLayout.LayoutParams((14 * dp).toInt(), (14 * dp).toInt(), Gravity.CENTER),
                        )
                    }
                    setOnClickListener {
                        val nowPrayed = PrayerTracker.toggle(this@MainActivity, d, fardIndex)
                        if (nowPrayed && PrayerTracker.count(this@MainActivity, d) == 5) {
                            AdhkarTab.vibrateMilestone(this@MainActivity)
                        } else {
                            AdhkarTab.vibrateTick(this@MainActivity)
                        }
                        render()
                    }
                }
                row.addView(checkCircle)
            }

            val color = when {
                isNext -> c(R.color.emerald)
                isPassed -> c(R.color.sub)
                else -> c(R.color.text)
            }
            val name = if (k == 2) Names.of(this, 1, d) else getString(labels[k])
            val nameCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            nameCol.addView(text(name, 16.5f, color, isNext || prayed))
            if (fardIndex in 0..4 && showIqama && prefs.iqamaEnabled(fardIndex)) {
                val iqTime = Widgets.fmt(t.plusMinutes(prefs.iqamaMin(fardIndex).toLong()), prefs.useArabicNumerals)
                nameCol.addView(text(getString(R.string.iqama_inline, iqTime), 11.5f, c(R.color.sub)))
            }
            row.addView(nameCol, LinearLayout.LayoutParams(0, -2, 1f))

            row.addView(text(Widgets.fmt(t), 16.5f, color, true))

            // Quick one-tap alert mode chip for the 5 Fard prayers
            if (fardIndex in 0..4) {
                val mode = prefs.alert(fardIndex)
                val (chipLabelRes, chipBg, chipFg) = when (mode) {
                    ALERT_FULL -> Triple(R.string.alert_chip_full, 0x200B5D4B, c(R.color.emerald))
                    ALERT_SHORT -> Triple(R.string.alert_chip_short, 0x24D4AF37, if (SahlUi.isNight(this)) 0xFFF5C84C.toInt() else 0xFF8A6510.toInt())
                    else -> Triple(R.string.alert_chip_off, 0x186C8279, c(R.color.sub))
                }
                val chip = text(getString(chipLabelRes), 11f, chipFg, true).apply {
                    isSingleLine = true
                    setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
                    background = GradientDrawable().apply { setColor(chipBg); cornerRadius = 999 * dp }
                    setOnClickListener {
                        val nextMode = (mode + 1) % 3
                        prefs.setAlert(fardIndex, nextMode)
                        val modeName = when (nextMode) {
                            ALERT_FULL -> getString(R.string.alert_full)
                            ALERT_SHORT -> getString(R.string.alert_short)
                            else -> getString(R.string.alert_off)
                        }
                        Toast.makeText(this@MainActivity, getString(R.string.alert_cycled_toast, name, modeName), Toast.LENGTH_SHORT).show()
                        refreshAll()
                    }
                }
                row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * dp).toInt() })
            }
            tCard.addView(row)
        }
        val dow = d.dayOfWeek
        if (dow == java.time.DayOfWeek.THURSDAY || dow == java.time.DayOfWeek.FRIDAY) {
            val fa = prefs.firstAdhan(d.atStartOfDay(prefs.zone))
            val row = LinearLayout(this).apply { setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt()) }
            row.addView(text(getString(R.string.first_adhan), 16f, c(R.color.gold), true), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text(Widgets.fmt(fa), 16f, c(R.color.gold), true))
            tCard.addView(row)
        }
        tCard.addView(
            SahlUi.pillButton(this, getString(R.string.share_today), iconRes = R.drawable.ic_share, compact = true) {
                shareTodayTimes(d, times)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * dp).toInt() },
        )

        // Daily Prayer Tracker & 7-day Streak Card
        if (canTrackDay) {
            val trCard = card()
            val logged = PrayerTracker.count(this, d)
            val streak = PrayerTracker.streak(this, today)
            val trHdr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            trHdr.addView(text(getString(R.string.tracker_title), 14f, c(R.color.emerald), true), LinearLayout.LayoutParams(0, -2, 1f))
            if (streak > 0) {
                trHdr.addView(
                    SahlUi.statusPill(
                        this,
                        fmtNum(getString(R.string.tracker_streak, streak)),
                        0x26D4AF37,
                        if (SahlUi.isNight(this)) 0xFFF5C84C.toInt() else 0xFF8A6510.toInt(),
                    )
                )
            }
            trCard.addView(trHdr)
            val statusStr = if (logged == 5) getString(R.string.tracker_all_done) else fmtNum(getString(R.string.tracker_progress, logged))
            trCard.addView(text(statusStr, 13f, if (logged == 5) c(R.color.emerald) else c(R.color.text), logged == 5).apply {
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            })
            val trBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 5
                progress = logged
                progressTintList = ColorStateList.valueOf(if (logged == 5) c(R.color.gold) else c(R.color.emerald))
                layoutParams = LinearLayout.LayoutParams(-1, (6 * dp).toInt()).apply { bottomMargin = (8 * dp).toInt() }
            }
            trCard.addView(trBar)

            // 7-day history row
            val histRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val recent = PrayerTracker.recentCounts(this, today, 7)
            for ((hd, cnt) in recent) {
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setOnClickListener {
                        viewDate = if (hd == today) null else hd
                        render()
                    }
                }
                val dotBg = when {
                    cnt == 5 -> c(R.color.emerald)
                    cnt > 0 -> 0x99D4AF37.toInt()
                    else -> if (SahlUi.isNight(this)) 0x26FFFFFF else 0x1A1B2A26
                }
                val dot = text(fmtNum("$cnt"), 11f, if (cnt == 5) 0xFFFFFFFF.toInt() else c(R.color.text), cnt == 5).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(dotBg)
                        if (hd == d) setStroke((1.5f * dp).toInt().coerceAtLeast(2), c(R.color.gold))
                    }
                }
                cell.addView(dot, LinearLayout.LayoutParams((26 * dp).toInt(), (26 * dp).toInt()))
                val dayShort = hd.format(DateTimeFormatter.ofPattern("EE", loc)).take(3)
                cell.addView(text(dayShort, 10f, if (hd == d) c(R.color.emerald) else c(R.color.sub), hd == d).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, (2 * dp).toInt(), 0, 0)
                })
                histRow.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            trCard.addView(histRow)
            if (logged == 0) {
                trCard.addView(text(getString(R.string.tracker_tap_hint), 11.5f, c(R.color.sub)).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, (6 * dp).toInt(), 0, 0)
                })
            }
        }

        // Collapsible Sunnah & Night Times card with active-window highlight
        val sunCard = card()
        val expanded = prefs.opt("sunnah_expanded")
        val sunHdr = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { prefs.setOpt("sunnah_expanded", !expanded); render() }
        }
        sunHdr.addView(text(getString(R.string.sunnah_times), 14f, c(R.color.gold), true), LinearLayout.LayoutParams(0, -2, 1f))
        sunHdr.addView(SahlUi.iconView(this, if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down, 20, c(R.color.sub)))
        sunCard.addView(sunHdr)
        if (expanded) {
            val st = prefs.sunnah(d)
            val duhaActive = isToday && !now.isBefore(st.duhaStart) && now.isBefore(st.duhaEnd)
            val lastThirdActive = isToday && (
                !now.isBefore(st.lastThird) ||
                    (now.isBefore(times[0]) && !now.isBefore(prefs.sunnah(today.minusDays(1)).lastThird))
            )
            val rows = listOf(
                Triple(getString(R.string.t_imsak), Widgets.fmt(st.imsak), false),
                Triple(getString(R.string.t_duha), "${Widgets.fmt(st.duhaStart)} – ${Widgets.fmt(st.duhaEnd)}", duhaActive),
                Triple(getString(R.string.t_midnight), Widgets.fmt(st.midnight), false),
                Triple(getString(R.string.t_last_third), Widgets.fmt(st.lastThird), lastThirdActive),
            )
            for ((lbl, valStr, active) in rows) {
                val r = LinearLayout(this).apply {
                    setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
                    if (active) {
                        background = GradientDrawable().apply {
                            setColor(0x1FD4AF37)
                            cornerRadius = 10 * dp
                        }
                    }
                }
                r.addView(text(lbl, 14f, if (active) c(R.color.gold) else c(R.color.text), active), LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(text(valStr, 14f, if (active) c(R.color.gold) else c(R.color.emerald), true))
                sunCard.addView(r)
            }
        }
    }

    private fun applyRestoredSettings(previousLanguage: String) {
        val ctx = applicationContext
        prefs = Prefs(ctx)
        prefsRev++
        heroCache = null
        Scheduler.scheduleAll(ctx)
        Banner.update(ctx)
        Widgets.updateAll(ctx)
        AutoLocation.syncPassiveRegistration(ctx)
        SahlPrayerStateProvider.notifyStateChanged(ctx)
        if (isDestroyed || isFinishing) return
        if (prefs.lang != previousLanguage) recreate() else render()
    }

    private fun renderSettings() {
        val ar = Names.isArabic(this)
        val today = ZonedDateTime.now(prefs.zone).toLocalDate()
        val d = viewDate ?: today
        val goldHdr = if (SahlUi.isNight(this)) 0xFFF5C84C.toInt() else 0xFFB88922.toInt()

        val toolsCard = card()
        toolsCard.addView(SahlUi.pillButton(
            this, getString(R.string.tools_setup), iconRes = R.drawable.ic_settings, primary = true,
        ) { toolsHub.showPermissions() }, LinearLayout.LayoutParams(-1, -2))

        val backupCard = card()
        backupCard.addView(text(getString(R.string.tools_backup), 14f, c(R.color.sub), true))
        for ((label, request) in listOf(
            R.string.tools_export to AdhanToolsHub.EXPORT,
            R.string.tools_import to AdhanToolsHub.IMPORT,
        )) {
            backupCard.addView(SahlUi.pillButton(this, getString(label), compact = true) {
                toolsHub.pickBackup(request)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * dp).toInt() })
        }

        // 1. Language & Numeral Style
        val langCard = card()
        langCard.addView(text(getString(R.string.language), 14f, c(R.color.sub), true))
        val langs = listOf("ar", "en", "system")
        langCard.addView(spinner(listOf("العربية", "English", getString(R.string.lang_system)), langs.indexOf(prefs.lang).coerceAtLeast(0)) {
            prefs.lang = langs[it]; Widgets.updateAll(this); recreate()
        })
        langCard.addView(text(getString(R.string.numeral_style), 14f, c(R.color.sub), true).apply {
            setPadding(0, (10 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val useArabicNow = prefs.useArabicNumerals
        val segContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(c(R.color.bg))
                cornerRadius = 14 * dp
                setStroke((1 * dp).toInt().coerceAtLeast(1), 0x330B5D4B)
            }
        }
        val numOptions = listOf(
            NumeralFormatter.STYLE_ARABIC to getString(R.string.numerals_arabic),
            NumeralFormatter.STYLE_WESTERN to getString(R.string.numerals_western),
        )
        for ((styleKey, label) in numOptions) {
            val active = (styleKey == NumeralFormatter.STYLE_ARABIC) == useArabicNow
            val segBtn = text(label, 15f, if (active) 0xFFFFFFFF.toInt() else c(R.color.text), active).apply {
                gravity = Gravity.CENTER
                minimumHeight = (40 * dp).toInt()
                setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                isClickable = true
                isFocusable = true
                background = if (active) {
                    GradientDrawable().apply {
                        setColor(c(R.color.emerald))
                        cornerRadius = 11 * dp
                    }
                } else {
                    SahlUi.rippleSurface(
                        bgColor = android.graphics.Color.TRANSPARENT,
                        rippleColor = 0x1A0B5D4B,
                        cornerRadiusPx = 11 * dp,
                    )
                }
                setOnClickListener {
                    if (prefs.numeralStyle != styleKey) {
                        prefs.numeralStyle = styleKey
                        refreshAll()
                    }
                }
            }
            segContainer.addView(segBtn, LinearLayout.LayoutParams(0, -2, 1f))
        }
        langCard.addView(segContainer, LinearLayout.LayoutParams(-1, -2))

        // 2. Location & Official Sync
        val cityCard = card()
        cityCard.addView(text(getString(R.string.city), 14f, c(R.color.sub), true))
        val names = PrayerCalc.cities.map { if (ar) it.ar else it.en } + listOfNotNull(prefs.custom?.en)
        cityCard.addView(spinner(names, prefs.cityIndex.coerceIn(0, names.lastIndex)) {
            if (it < PrayerCalc.cities.size) prefs.setOpt("auto_location", false)
            prefs.cityIndex = it; Official.syncIfNeeded(this, force = true) { runOnUiThread { refreshAll() } }; refreshAll()
        })
        val locRow = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * dp).toInt(); bottomMargin = (4 * dp).toInt() }
        }
        locRow.addView(
            SahlUi.pillButton(this, getString(R.string.my_location), iconRes = R.drawable.ic_location, compact = true) { useGps() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
        )
        locRow.addView(
            SahlUi.pillButton(this, getString(R.string.search_city), iconRes = R.drawable.ic_search, compact = true) { searchCity() },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        cityCard.addView(locRow)
        cityCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.auto_location), prefs.opt("auto_location"), 14f) { on ->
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
        })
        cityCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.official_sync), prefs.officialSync, 14f) { on ->
            prefs.officialSync = on
            Official.syncIfNeeded(this@MainActivity, force = true) { runOnUiThread { refreshAll() } }
            refreshAll()
        })
        val isVerifiedSrc = prefs.isOfficial(d) || prefs.isOnlineTimetable(d)
        val srcText = when {
            prefs.isOfficial(d) -> getString(R.string.src_official)
            prefs.isOnlineTimetable(d) -> getString(R.string.src_online, if (ar) prefs.effectiveMethod().nameAr else prefs.effectiveMethod().name)
            prefs.officialSync && prefs.city.qch > 0 -> getString(R.string.src_pending)
            else -> getString(R.string.src_calc)
        }
        val srcRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, (2 * dp).toInt())
        }
        if (isVerifiedSrc) {
            srcRow.addView(
                SahlUi.iconView(this, R.drawable.ic_check, 15, c(R.color.emerald)).apply {
                    layoutParams = LinearLayout.LayoutParams((15 * dp).toInt(), (15 * dp).toInt()).apply {
                        marginEnd = (6 * dp).toInt()
                    }
                },
            )
        }
        srcRow.addView(text(srcText, 12f, if (isVerifiedSrc) c(R.color.emerald) else c(R.color.sub)), LinearLayout.LayoutParams(0, -2, 1f))
        cityCard.addView(srcRow)
        if (prefs.officialSync) {
            lateinit var refreshBtn: LinearLayout
            refreshBtn = SahlUi.pillButton(this, getString(R.string.fetch_official_now), iconRes = R.drawable.ic_refresh, compact = true) {
                refreshBtn.isEnabled = false
                refreshBtn.alpha = 0.55f
                Official.syncIfNeeded(this@MainActivity, force = true) { ok ->
                    runOnUiThread {
                        refreshBtn.isEnabled = true
                        refreshBtn.alpha = 1f
                        Toast.makeText(
                            this@MainActivity,
                            getString(if (ok) R.string.official_fetched else R.string.official_fetch_fail),
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshAll()
                    }
                }
            }
            cityCard.addView(refreshBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * dp).toInt() })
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
        aCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.banner_switch), prefs.showBanner, 15f) { on ->
            prefs.showBanner = on; Banner.update(this@MainActivity)
        })
        for ((k, l) in listOf(
            "sound_in_silent" to R.string.sound_in_silent,
            "fade_in" to R.string.fade_in,
            "stop_volume" to R.string.stop_volume,
            "stop_flip" to R.string.stop_flip,
        )) aCard.addView(SahlUi.SahlToggleRow(this, getString(l), prefs.opt(k), 15f) { on ->
            prefs.setOpt(k, on)
        })
        aCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.custom_vol), prefs.opt("custom_vol"), 15f) { on ->
            prefs.setOpt("custom_vol", on); render()
        })
        if (prefs.opt("custom_vol")) {
            val vols = (20..100 step 10).toList()
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(text(getString(R.string.adhan_vol_pct), 14f, c(R.color.sub)), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(spinner(vols.map { fmtNum("$it%") }, vols.indexOf(prefs.adhanVolPct).coerceAtLeast(0)) {
                prefs.adhanVolPct = vols[it]
            })
            aCard.addView(row)
        }
        // Pre-adhan reminder
        aCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.pre_adhan), prefs.opt("pre_adhan"), 15f) { on ->
            prefs.setOpt("pre_adhan", on); refreshAll()
        })
        if (prefs.opt("pre_adhan")) {
            val mins = (5..60).toList()
            for (i in 0..4) {
                val enabled = prefs.preAdhanEnabled(i)
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(CheckBox(this).apply {
                    text = Names.of(this@MainActivity, i) + " · " + getString(R.string.pre_adhan_before)
                    textSize = 14f; setTextColor(if (enabled) c(R.color.sub) else 0x805E6B66.toInt())
                    SahlUi.applyFont(this); isChecked = enabled
                    setOnCheckedChangeListener { _, on -> prefs.setPreAdhanEnabled(i, on); refreshAll() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(spinner(mins.map { fmtNum("$it") }, mins.indexOf(prefs.preAdhanMin(i)).coerceAtLeast(0)) {
                    prefs.setPreAdhanMin(i, mins[it]); refreshAll()
                }.apply { isEnabled = enabled; alpha = if (enabled) 1f else 0.4f })
                aCard.addView(row)
            }
            soundPicker(aCard, R.string.sound_pre_adhan, Sounds.short, prefs.preAdhanSound, "custom_pre_adhan", 13) { prefs.preAdhanSound = it }
        }
        // Iqama
        aCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.iqama), prefs.opt("iqama"), 15f) { on ->
            prefs.setOpt("iqama", on); refreshAll()
        })
        if (prefs.opt("iqama")) {
            val mins = (5..45).toList()
            for (i in 0..4) {
                val enabled = prefs.iqamaEnabled(i)
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(CheckBox(this).apply {
                    text = Names.of(this@MainActivity, i) + " · " + getString(R.string.iqama_after)
                    textSize = 14f; setTextColor(if (enabled) c(R.color.sub) else 0x805E6B66.toInt())
                    SahlUi.applyFont(this); isChecked = enabled
                    setOnCheckedChangeListener { _, on -> prefs.setIqamaEnabled(i, on); refreshAll() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(spinner(mins.map { fmtNum("$it") }, mins.indexOf(prefs.iqamaMin(i)).coerceAtLeast(0)) {
                    prefs.setIqamaMin(i, mins[it]); refreshAll()
                }.apply { isEnabled = enabled; alpha = if (enabled) 1f else 0.4f })
                aCard.addView(row)
            }
            soundPicker(aCard, R.string.sound_iqama, Sounds.short, prefs.iqamaSound, "custom_iqama", 12) { prefs.iqamaSound = it }
        }
        soundPicker(aCard, R.string.sound_full, Sounds.full, prefs.fullSound, "custom_full", 10) { prefs.fullSound = it }
        soundPicker(aCard, R.string.sound_fajr, Sounds.fajr, prefs.fajrSound, "custom_fajr", 14) { prefs.fajrSound = it }
        soundPicker(aCard, R.string.sound_short, Sounds.short, prefs.shortSound, "custom_short", 11) { prefs.shortSound = it }
        val testLp = { LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * dp).toInt() } }
        aCard.addView(SahlUi.pillButton(this, getString(R.string.test_full), compact = true) { test(ALERT_FULL) }, testLp())
        aCard.addView(SahlUi.pillButton(this, getString(R.string.test_short), compact = true) { test(ALERT_SHORT) }, testLp())
        if (prefs.opt("pre_adhan")) aCard.addView(SahlUi.pillButton(this, getString(R.string.test_pre_adhan), compact = true) { test(ALERT_PRE_ADHAN) }, testLp())
        if (prefs.opt("iqama")) aCard.addView(SahlUi.pillButton(this, getString(R.string.test_iqama), compact = true) { test(ALERT_IQAMA) }, testLp())
        aCard.addView(
            SahlUi.SahlToggleRow(
                ctx = this,
                label = getString(R.string.android_auto_alerts),
                checked = prefs.androidAutoAlerts,
                textSizeSp = 15f,
                subtitle = getString(R.string.android_auto_alerts_sub),
            ) { on ->
                prefs.androidAutoAlerts = on
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() },
        )
        aCard.addView(SahlUi.pillButton(this, getString(R.string.test_car_alert), compact = true) {
            if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                askNotif()
            } else if (AlarmReceiver.postCarTestAlert(this)) {
                Toast.makeText(this, getString(R.string.test_car_alert_sent), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, getString(R.string.android_auto_disabled_hint), Toast.LENGTH_SHORT).show()
            }
        }, testLp())
        aCard.addView(SahlUi.pillButton(this, getString(R.string.car_mode_sheet_title), iconRes = R.drawable.ic_play, compact = true) {
            CarAdhkarEngine.showSettingsSheet(this@MainActivity)
        }, testLp())

        // 4. Mosque Quiet Mode (Auto-DND)
        val dndCard = card()
        dndCard.addView(text(getString(R.string.dnd_title), 14f, c(R.color.sub), true))
        dndCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.dnd_enable), prefs.opt("auto_dnd"), 15f) { on ->
            prefs.setOpt("auto_dnd", on)
            if (on && !PrayerQuietMode.hasAccess(this@MainActivity)) PrayerQuietMode.openSettings(this@MainActivity)
            refreshAll()
        })
        if (prefs.opt("auto_dnd") && PrayerQuietMode.hasAccess(this)) {
            dndCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.dnd_at_iqama), prefs.dndStartAtIqama, 14f) { on ->
                prefs.dndStartAtIqama = on; Scheduler.scheduleAll(this@MainActivity)
            })
            val durs = listOf(10, 15, 20, 25, 30, 45)
            val r1 = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            r1.addView(text(getString(R.string.dnd_duration), 14f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
            r1.addView(spinner(durs.map { fmtNum(getString(R.string.minutes_short, it)) }, durs.indexOf(prefs.dndDurationMin).coerceAtLeast(0)) {
                prefs.dndDurationMin = durs[it]; Scheduler.scheduleAll(this@MainActivity)
            })
            dndCard.addView(r1)
            val jDurs = listOf(30, 40, 45, 60)
            val r2 = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            r2.addView(text(getString(R.string.dnd_jumuah_duration), 14f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
            r2.addView(spinner(jDurs.map { fmtNum(getString(R.string.minutes_short, it)) }, jDurs.indexOf(prefs.dndJumuahMin).coerceAtLeast(0)) {
                prefs.dndJumuahMin = jDurs[it]; Scheduler.scheduleAll(this@MainActivity)
            })
            dndCard.addView(r2)
            for (i in 0..4) {
                dndCard.addView(CheckBox(this).apply {
                    text = Names.of(this@MainActivity, i); textSize = 14f; setTextColor(c(R.color.sub)); SahlUi.applyFont(this)
                    isChecked = prefs.dndEnabled(i)
                    setOnCheckedChangeListener { _, on -> prefs.setDndEnabled(i, on); Scheduler.scheduleAll(this@MainActivity) }
                })
            }
        }

        // 5. Sunnah, Adhkar & Fasting Reminders
        val remCard = card()
        remCard.addView(text(getString(R.string.reminders_title), 14f, c(R.color.sub), true))
        val imsakOpts = listOf(5, 10, 15, 20, 30)
        val imRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        imRow.addView(text(getString(R.string.imsak_before_fajr), 14f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
        imRow.addView(spinner(imsakOpts.map { fmtNum(getString(R.string.minutes_short, it)) }, imsakOpts.indexOf(prefs.imsakMin).coerceAtLeast(0)) {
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
        )) remCard.addView(SahlUi.SahlToggleRow(this, getString(l), prefs.opt(k), 14f) { on ->
            prefs.setOpt(k, on); Scheduler.scheduleAll(this@MainActivity)
        })

        // 6. Widget and banner options
        val oCard = card()
        oCard.addView(text(getString(R.string.widget_options), 14f, c(R.color.sub), true))
        fun optToggle(key: String, label: Int) = oCard.addView(SahlUi.SahlToggleRow(this, getString(label), prefs.opt(key), 15f) { on ->
            prefs.setOpt(key, on); Scheduler.scheduleAll(this@MainActivity); Widgets.updateAll(this@MainActivity)
        })
        oCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.h24), prefs.h24, 15f) { on ->
            prefs.h24 = on; refreshAll()
        })
        Options.widget.forEach { (k, l) -> optToggle(k, l) }
        oCard.addView(text(getString(R.string.banner_options), 14f, c(R.color.sub), true).apply { setPadding(0, (12 * dp).toInt(), 0, 0) })
        Options.banner.forEach { (k, l) -> optToggle(k, l) }

        // 7. Calculation & Hijri Offset
        val sCard = card()
        sCard.addView(text(getString(R.string.settings), 14f, goldHdr, true))
        sCard.addView(SahlUi.SahlToggleRow(this, getString(R.string.auto_method), prefs.opt("auto_method"), 14f) { on ->
            prefs.setOpt("auto_method", on)
            prefs.clearOnlineCache()
            Official.syncIfNeeded(this@MainActivity, force = true) { runOnUiThread { refreshAll() } }
            refreshAll()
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
        hRow.addView(spinner(hOffsets.map { fmtNum(if (it > 0) "+$it" else "$it") }, hOffsets.indexOf(prefs.hijriOffset)) {
            prefs.hijriOffset = hOffsets[it]; refreshAll()
        })
        sCard.addView(hRow)
        sCard.addView(text(getString(R.string.adjust), 13f, c(R.color.text)).apply { setPadding(0, (8 * dp).toInt(), 0, 0) })
        val range = (-15..15).toList()
        for (i in 0..4) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(text(Names.of(this, i), 15f, c(R.color.text)), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(spinner(range.map { fmtNum(if (it > 0) "+$it" else "$it") }, range.indexOf(prefs.adj(i))) { prefs.setAdj(i, range[it]); refreshAll() })
            sCard.addView(row)
        }

        // 8. Version and updates
        val vCard = card()
        vCard.addView(text(fmtNum(getString(R.string.version, BuildConfig.VERSION_NAME)), 14f, c(R.color.sub), true))
        updateMsg?.let { vCard.addView(text(it, 13f, c(R.color.text))) }
        vCard.addView(
            SahlUi.pillButton(this, getString(R.string.check_updates), compact = true) { checkUpdates(true) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * dp).toInt() },
        )
        val uCard = card()
        uCard.addView(text(getString(R.string.union_title), 13f, goldHdr, true))
        uCard.addView(
            SahlUi.SahlToggleRow(
                ctx = this,
                label = getString(R.string.gentle_remembrance_title),
                checked = prefs.gentleRemembranceEnabled,
                textSizeSp = 14.5f,
                subtitle = getString(R.string.gentle_remembrance_subtitle),
            ) { on ->
                prefs.gentleRemembranceEnabled = on
                SahlPrayerStateProvider.notifyStateChanged(this@MainActivity)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * dp).toInt() },
        )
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
        super.onRequestPermissionsResult(rc, p, r)
        AutoLocation.syncPassiveRegistration(this)
        Scheduler.scheduleLocationCheck(this)
        toolsHub.onPermissionsResult(rc, r)
        when {
            rc == 20 && r.any { it == PackageManager.PERMISSION_GRANTED } -> useGps()
            rc == 21 && r.any { it == PackageManager.PERMISSION_GRANTED } -> {
                AutoLocation.checkIfNeeded(this, force = true, onUpdated = { runOnUiThread { render() } })
                refreshAll()
            }
            else -> refreshAll()
        }
    }
}
