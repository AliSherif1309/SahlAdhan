package com.sahl.adhan

import android.content.Context
import android.content.res.Configuration
import android.media.RingtoneManager
import android.net.Uri
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.chrono.HijrahDate
import java.util.Locale

/** Index into the 5 prayers: 0 Fajr, 1 Dhuhr, 2 Asr, 3 Maghrib, 4 Isha */
const val ALERT_FULL = 0
const val ALERT_SHORT = 1
const val ALERT_OFF = 2
const val ALERT_IQAMA = 3
const val ALERT_PRE_ADHAN = 4

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
    init {
        Widgets.h24 = p.getBoolean("h24", false)
        Widgets.arabicNumerals = useArabicNumerals
    }

    /** 24-hour clock */
    var h24: Boolean get() = p.getBoolean("h24", false); set(v) { p.edit().putBoolean("h24", v).apply(); Widgets.h24 = v }

    /** Iqama: enabled per prayer and minutes after the adhan (0 Fajr … 4 Isha). Qatar's usual waits by default. */
    fun iqamaEnabled(i: Int) = p.getBoolean("iq_on$i", true)
    fun setIqamaEnabled(i: Int, v: Boolean) = p.edit().putBoolean("iq_on$i", v).apply()
    fun iqamaMin(i: Int) = p.getInt("iq$i", intArrayOf(25, 20, 20, 10, 20)[i])
    fun setIqamaMin(i: Int, v: Int) = p.edit().putInt("iq$i", v).apply()

    /** Pre-adhan reminder: enabled per prayer and minutes before the adhan (0 Fajr … 4 Isha). */
    fun preAdhanEnabled(i: Int) = p.getBoolean("pre_on$i", true)
    fun setPreAdhanEnabled(i: Int, v: Boolean) = p.edit().putBoolean("pre_on$i", v).apply()
    fun preAdhanMin(i: Int) = p.getInt("pre$i", 15)
    fun setPreAdhanMin(i: Int, v: Int) = p.edit().putInt("pre$i", v).apply()

    /** What the widgets/banner show now: the next time, or "since" the last prayer for 30 minutes */
    data class Show(val row: Int, val time: ZonedDateTime, val since: Boolean)
    fun show(now: ZonedDateTime = ZonedDateTime.now(zone)): Show {
        if (opt("since")) {
            val all = times(now.toLocalDate())
            for (r in listOf(5, 4, 3, 2, 0)) {   // latest first; Sunrise isn't a prayer
                if (!all[r].isAfter(now) && now.isBefore(all[r].plusMinutes(30))) return Show(r, all[r], true)
            }
        }
        val (r, t) = nextRow(now)
        return Show(r, t, false)
    }

    var cityIndex: Int get() = p.getInt("city", 0); set(v) = p.edit().putInt("city", v).apply()
    var methodIndex: Int get() = p.getInt("method", 0); set(v) = p.edit().putInt("method", v).apply()
    var hanafi: Boolean get() = p.getBoolean("hanafi", false); set(v) = p.edit().putBoolean("hanafi", v).apply()
    /** "system", "ar" or "en" */
    var lang: String
        get() = p.getString("lang", "ar") ?: "ar"
        set(v) {
            p.edit().putString("lang", v).apply()
            Widgets.arabicNumerals = useArabicNumerals
        }
    /** "ar" (Eastern ١٢٣), "en" (Western 123), or null (auto from language) */
    var numeralStyle: String?
        get() = p.getString("numeral_style", null)
        set(v) {
            if (v == null) p.edit().remove("numeral_style").apply()
            else p.edit().putString("numeral_style", v).apply()
            Widgets.arabicNumerals = useArabicNumerals
        }
    /** Effective numeral style: explicit override if set, otherwise ١٢٣ for Arabic and 123 for English. */
    val useArabicNumerals: Boolean
        get() {
            val effectiveLang = if (lang == "system") Locale.getDefault().language else lang
            return NumeralFormatter.resolveArabicIndic(numeralStyle, effectiveLang)
        }
    var fullSound: String get() = p.getString("fullSound", "adhan_beautiful") ?: "adhan_beautiful"; set(v) = p.edit().putString("fullSound", v).apply()
    var fajrSound: String get() = p.getString("fajrSound", "same") ?: "same"; set(v) = p.edit().putString("fajrSound", v).apply()
    var shortSound: String get() = p.getString("shortSound", "takbir") ?: "takbir"; set(v) = p.edit().putString("shortSound", v).apply()
    var adhanVolPct: Int get() = p.getInt("adhanVolPct", 80).coerceIn(20, 100); set(v) = p.edit().putInt("adhanVolPct", v.coerceIn(20, 100)).apply()

    /** Hijri date adjustment (-2..+2 days) */
    var hijriOffset: Int get() = p.getInt("hijriOffset", 0).coerceIn(-2, 2); set(v) = p.edit().putInt("hijriOffset", v.coerceIn(-2, 2)).apply()
    fun hijriDate(day: LocalDate): HijrahDate = HijrahDate.from(day.plusDays(hijriOffset.toLong()))

    /** Adhkar & Ruqyah reader font size in sp (17..30) */
    var adhkarFontSp: Int get() = p.getInt("adhkar_font_sp", 21).coerceIn(17, 30); set(v) = p.edit().putInt("adhkar_font_sp", v.coerceIn(17, 30)).apply()

    /** Ruqyah restful Night Reading Mode */
    var ruqyahNightMode: Boolean get() = p.getBoolean("ruqyah_night_mode", false); set(v) = p.edit().putBoolean("ruqyah_night_mode", v).apply()

    /** Smart Car Mode (Feature #17) */
    var carTravelDua: Boolean get() = p.getBoolean(CarAdhkarEngine.PREF_TRAVEL_DUA, true); set(v) = p.edit().putBoolean(CarAdhkarEngine.PREF_TRAVEL_DUA, v).apply()
    var carAdhkarPrompt: Boolean get() = p.getBoolean(CarAdhkarEngine.PREF_ADHKAR_PROMPT, true); set(v) = p.edit().putBoolean(CarAdhkarEngine.PREF_ADHKAR_PROMPT, v).apply()
    var carIgnoreSilent: Boolean get() = p.getBoolean(CarAdhkarEngine.PREF_IGNORE_SILENT, false); set(v) = p.edit().putBoolean(CarAdhkarEngine.PREF_IGNORE_SILENT, v).apply()
    var carCooldownMin: Int get() = p.getInt(CarAdhkarEngine.PREF_COOLDOWN_MIN, CarAdhkarEngine.DEFAULT_COOLDOWN_MIN).coerceIn(5, 180); set(v) = p.edit().putInt(CarAdhkarEngine.PREF_COOLDOWN_MIN, v.coerceIn(5, 180)).apply()
    var carLastTriggerMs: Long get() = p.getLong(CarAdhkarEngine.PREF_LAST_TRIGGER_MS, 0L); set(v) = p.edit().putLong(CarAdhkarEngine.PREF_LAST_TRIGGER_MS, v).apply()

    /** Seasonal Worship / Friday Mode / Khatmah Tracker (Feature #18) */
    fun isFridayKahfDone(weekKey: String): Boolean = p.getBoolean("fri_kahf_$weekKey", false)
    fun setFridayKahfDone(weekKey: String, done: Boolean) = p.edit().putBoolean("fri_kahf_$weekKey", done).apply()
    fun getFridaySalawat(weekKey: String): Int = p.getInt("fri_salawat_$weekKey", 0)
    fun setFridaySalawat(weekKey: String, count: Int) = p.edit().putInt("fri_salawat_$weekKey", count.coerceAtLeast(0)).apply()
    fun isJumuahCheckDone(weekKey: String, itemKey: String): Boolean = p.getBoolean("fri_chk_${weekKey}_$itemKey", false)
    fun setJumuahCheckDone(weekKey: String, itemKey: String, done: Boolean) = p.edit().putBoolean("fri_chk_${weekKey}_$itemKey", done).apply()
    var khatmahTarget: Int get() = p.getInt("khatmah_target", 1).coerceIn(1, 3); set(v) = p.edit().putInt("khatmah_target", v.coerceIn(1, 3)).apply()
    var khatmahPagesRead: Int get() = p.getInt("khatmah_pages_read", 0).coerceAtLeast(0); set(v) = p.edit().putInt("khatmah_pages_read", v.coerceAtLeast(0)).apply()

    /** Sunnah & night times */
    var imsakMin: Int get() = p.getInt("imsakMin", 10).coerceIn(5, 30); set(v) = p.edit().putInt("imsakMin", v.coerceIn(5, 30)).apply()
    fun sunnah(date: LocalDate): PrayerCalc.SunnahTimes =
        PrayerCalc.sunnahTimes(times(date), times(date.plusDays(1))[0], imsakMin)

    /** Mosque Quiet Mode (Auto-DND) */
    fun dndEnabled(i: Int) = p.getBoolean("dnd_on$i", true)
    fun setDndEnabled(i: Int, v: Boolean) = p.edit().putBoolean("dnd_on$i", v).apply()
    var dndStartAtIqama: Boolean get() = p.getBoolean("dndStartAtIqama", false); set(v) = p.edit().putBoolean("dndStartAtIqama", v).apply()
    var dndDurationMin: Int get() = p.getInt("dndDurationMin", 20).coerceIn(5, 60); set(v) = p.edit().putInt("dndDurationMin", v.coerceIn(5, 60)).apply()
    var dndJumuahMin: Int get() = p.getInt("dndJumuahMin", 45).coerceIn(15, 90); set(v) = p.edit().putInt("dndJumuahMin", v.coerceIn(15, 90)).apply()

    var showBanner: Boolean get() = p.getBoolean("banner", true); set(v) = p.edit().putBoolean("banner", v).apply()

    /** Share prayer state & quiet periods locally with sister Sahl Union apps (default ON) */
    var gentleRemembranceEnabled: Boolean
        get() = opt("gentle_remembrance")
        set(v) = setOpt("gentle_remembrance", v)

    /** Show active prayer-time & pre-adhan alerts on Android Auto (default ON) */
    var androidAutoAlerts: Boolean
        get() = opt("android_auto_alerts")
        set(v) = setOpt("android_auto_alerts", v)

    /** Widget / banner display options (key → default) */
    fun opt(key: String) = p.getBoolean("opt_$key", Options.defaults[key] ?: true)
    fun setOpt(key: String, v: Boolean) = p.edit().putBoolean("opt_$key", v).apply()

    var iqamaSound: String get() = p.getString("iqamaSound", "chime_soft") ?: "chime_soft"; set(v) = p.edit().putString("iqamaSound", v).apply()
    var preAdhanSound: String get() = p.getString("preAdhanSound", "chime_soft") ?: "chime_soft"; set(v) = p.edit().putString("preAdhanSound", v).apply()

    fun adj(i: Int) = p.getInt("adj$i", 0)
    fun setAdj(i: Int, v: Int) = p.edit().putInt("adj$i", v).apply()
    /** i = 0..4 prayers, 5 = sunrise, 6 = first Friday adhan (default: short alert) */
    fun alert(i: Int) = p.getInt("alert$i", if (i >= 5) ALERT_SHORT else ALERT_FULL)
    fun setAlert(i: Int, v: Int) = p.edit().putInt("alert$i", v).apply()

    /** Use the official Qatar Calendar House times when available (needs internet once a day) */
    var officialSync: Boolean get() = p.getBoolean("officialSync", true); set(v) = p.edit().putBoolean("officialSync", v).apply()

    /** My location (GPS or search). Selected when cityIndex == cities.size */
    fun setCustom(name: String, lat: Double, lng: Double, tz: String, country: String = "", elev: Double = 0.0) {
        val cc = country.uppercase(Locale.ENGLISH).ifBlank { if (PrayerCalc.isInQatarBounds(lat, lng)) "QA" else "" }
        // If it's within 40 km of an official Qatar city, use that city's official QCH times
        val near = PrayerCalc.cities.filter { it.qch > 0 && it.country == "QA" }
            .minByOrNull { PrayerCalc.km(lat, lng, it.lat, it.lng) }
            ?.takeIf { PrayerCalc.km(lat, lng, it.lat, it.lng) <= 40.0 }
        val qch = if (cc == "QA" || (cc.isEmpty() && near != null)) near?.qch ?: 0 else 0
        val oldLat = p.getFloat("c_lat", 0f).toDouble()
        val oldLng = p.getFloat("c_lng", 0f).toDouble()
        val moved = p.contains("c_lat") && PrayerCalc.km(oldLat, oldLng, lat, lng) > 1.0
        val ed = p.edit().putString("c_name", name).putFloat("c_lat", lat.toFloat()).putFloat("c_lng", lng.toFloat())
            .putString("c_tz", tz).putInt("c_qch", qch)
            .putString("c_country", cc).putFloat("c_elev", elev.toFloat())
            .putLong("loc_updated_at", System.currentTimeMillis())
            .putInt("city", PrayerCalc.cities.size)
        if (moved) {
            for (k in p.all.keys) {
                if (k == "al_sig" || k.startsWith("al_sig_")) ed.remove(k)
            }
        }
        ed.apply()
    }
    val custom: PrayerCalc.City? get() = p.getString("c_name", null)?.let {
        PrayerCalc.City(it, it, p.getFloat("c_lat", 0f).toDouble(), p.getFloat("c_lng", 0f).toDouble(),
            p.getString("c_tz", "Asia/Qatar")!!, p.getInt("c_qch", 0),
            p.getString("c_country", "") ?: "", p.getFloat("c_elev", 0f).toDouble())
    }

    val city: PrayerCalc.City get() =
        if (cityIndex == PrayerCalc.cities.size) custom ?: PrayerCalc.cities[0]
        else PrayerCalc.cities[cityIndex.coerceIn(0, PrayerCalc.cities.lastIndex)]

    fun effectiveMethodIndex(): Int {
        if (opt("auto_method")) {
            val c = city
            if (c.country.isNotBlank()) return PrayerCalc.methodIndexForCountry(c.country)
            if (c.qch > 0) return 0
        }
        return methodIndex.coerceIn(0, PrayerCalc.methods.lastIndex)
    }

    fun effectiveMethod(): PrayerCalc.Method = PrayerCalc.methods[effectiveMethodIndex()]

    fun clearOnlineCache() {
        val ed = p.edit()
        for (k in p.all.keys) {
            if (k == "al_sig" || k.startsWith("al_sig_")) ed.remove(k)
        }
        ed.apply()
    }

    /** True when today's times come from the official Qatar Calendar House */
    fun isOfficial(date: LocalDate) = officialSync && city.qch > 0 && p.getString(Official.key(city.qch, date), null) != null

    /** True when today's times come from the authoritative AlAdhan online timetable */
    fun isOnlineTimetable(date: LocalDate): Boolean {
        val c = city
        if (!officialSync || c.qch > 0) return false
        val expectedSig = Official.aladhanSig(c, effectiveMethod().aladhanId, hanafi, "${date.year}-${date.monthValue}")
        return p.getString(Official.aladhanSigKey(date), "") == expectedSig && p.getString(Official.aladhanKey(date), null) != null
    }

    val zone: ZoneId get() = runCatching { ZoneId.of(city.tz) }.getOrElse { ZoneId.systemDefault() }

    /** Fajr, Sunrise, Dhuhr, Asr, Maghrib, Isha for a date */
    fun times(date: LocalDate): List<ZonedDateTime> {
        val c = city
        if (officialSync && c.qch > 0) {
            p.getString(Official.key(c.qch, date), null)?.let { s ->
                val mins = s.split(",").map { it.toInt() }
                if (mins.size == 6) {
                    val adjFor = intArrayOf(adj(0), 0, adj(1), adj(2), adj(3), adj(4))
                    // Official times are wall-clock local times (preserved across DST transitions)
                    return mins.mapIndexed { r, m -> wallClockTime(date, m + adjFor[r], zone) }
                }
            }
        }
        if (isOnlineTimetable(date)) {
            p.getString(Official.aladhanKey(date), null)?.let { s ->
                val mins = s.split(",").map { it.toInt() }
                if (mins.size == 6) {
                    val adjFor = intArrayOf(adj(0), 0, adj(1), adj(2), adj(3), adj(4))
                    return mins.mapIndexed { r, m -> wallClockTime(date, m + adjFor[r], zone) }
                }
            }
        }
        return PrayerCalc.compute(date, c, effectiveMethod(), hanafi, IntArray(5) { adj(it) })
    }

    fun fard(date: LocalDate) = times(date).let { listOf(it[0], it[2], it[3], it[4], it[5]) }

    /** Next prayer from now: (prayer index 0..4, time). After Isha → tomorrow's Fajr. */
    /** First Friday adhan (40 min before Dhuhr) of the next Friday on or after [from]'s date */
    fun firstAdhan(from: ZonedDateTime): ZonedDateTime {
        var d = from.toLocalDate()
        while (d.dayOfWeek != java.time.DayOfWeek.FRIDAY) d = d.plusDays(1)
        return fard(d)[1].minusMinutes(40)
    }

    /**
     * Next row of the six-line timetable (0 Fajr, 1 Sunrise, 2 Dhuhr, 3 Asr, 4 Maghrib, 5 Isha).
     * Includes Sunrise when the Sunrise option is on. Used for countdowns and highlights.
     */
    fun nextRow(now: ZonedDateTime = ZonedDateTime.now(zone)): Pair<Int, ZonedDateTime> {
        val all = times(now.toLocalDate())
        for (r in 0..5) {
            if (r == 1 && !opt("sunrise")) continue
            if (all[r].isAfter(now)) return r to all[r]
        }
        return 0 to times(now.toLocalDate().plusDays(1))[0]
    }

    fun next(now: ZonedDateTime = ZonedDateTime.now(zone)): Pair<Int, ZonedDateTime> {
        val today = fard(now.toLocalDate())
        today.forEachIndexed { i, t -> if (t.isAfter(now)) return i to t }
        return 0 to fard(now.toLocalDate().plusDays(1))[0]
    }

    companion object {
        /** Reconstructs minutes-since-midnight as wall-clock local time so DST transitions never shift prayers by ±1h. */
        fun wallClockTime(date: LocalDate, totalMinutes: Int, zone: ZoneId): ZonedDateTime {
            val dayOffset = Math.floorDiv(totalMinutes, 1440).toLong()
            val modMin = Math.floorMod(totalMinutes, 1440)
            return ZonedDateTime.of(date.plusDays(dayOffset), LocalTime.of(modMin / 60, modMin % 60), zone)
        }
    }
}

/** App language independent of the phone language */
fun Context.localized(): Context {
    val lang = Prefs(this).lang
    if (lang == "system") return this
    val cfg = Configuration(resources.configuration)
    cfg.setLocale(Locale(lang))
    return createConfigurationContext(cfg)
}

object Names {
    val ids = intArrayOf(R.string.fajr, R.string.dhuhr, R.string.asr, R.string.maghrib, R.string.isha)
    fun of(ctx: Context, i: Int) = ctx.getString(ids[i])
    /** Same as [of] but Dhuhr becomes الجمعة on Fridays */
    fun of(ctx: Context, i: Int, day: java.time.LocalDate) =
        if (i == 1 && day.dayOfWeek == java.time.DayOfWeek.FRIDAY) ctx.getString(R.string.jumuah) else of(ctx, i)
    /** Name of a six-line row (Sunrise included; Dhuhr → Jumuah on Fridays) */
    fun row(ctx: Context, r: Int, day: java.time.LocalDate): String = when (r) {
        0 -> of(ctx, 0); 1 -> ctx.getString(R.string.sunrise); else -> of(ctx, r - 1, day)
    }
    fun isArabic(ctx: Context) = ctx.resources.configuration.locales[0].language == "ar"
}

/** Sound catalogue. Raw files are only listed if they exist in the build. */
object Sounds {
    data class Sound(val key: String, val label: Int)
    val full = listOf(
        Sound("adhan_beautiful", R.string.s_adhan_beautiful),
        Sound("adhan_classic", R.string.s_adhan_classic),
        Sound("alarm", R.string.s_alarm),
    )
    val fajr = listOf(Sound("same", R.string.s_same_as_full)) + full
    val short = listOf(
        Sound("takbir", R.string.s_takbir),
        Sound("chime_soft", R.string.s_chime_soft),
        Sound("chime_double", R.string.s_chime_double),
        Sound("system", R.string.s_system),
    )
    private fun rawId(ctx: Context, key: String) = ctx.resources.getIdentifier(key, "raw", ctx.packageName)
    fun isCustom(key: String) = key.startsWith("custom_")
    fun customFile(ctx: Context, key: String) = java.io.File(ctx.filesDir, key)
    fun available(ctx: Context, list: List<Sound>, customKey: String) =
        list.filter { it.key == "alarm" || it.key == "system" || rawId(ctx, it.key) != 0 } +
            (if (customFile(ctx, customKey).exists()) listOf(Sound(customKey, R.string.s_custom)) else emptyList())

    fun uri(ctx: Context, key: String): Uri {
        if (isCustom(key) && customFile(ctx, key).exists()) return Uri.fromFile(customFile(ctx, key))
        val id = rawId(ctx, key)
        return when {
            id != 0 -> Uri.parse("android.resource://${ctx.packageName}/$id")
            key == "system" || key == "takbir" || key.startsWith("chime") ->
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        }
    }

    /** Safe URI for NotificationChannel.setSound — never exposes private file:// URIs to SystemUI. */
    fun channelUri(ctx: Context, key: String): Uri {
        if (!isCustom(key)) {
            val id = rawId(ctx, key)
            if (id != 0) return Uri.parse("android.resource://${ctx.packageName}/$id")
        }
        val fallbackId = rawId(ctx, "chime_soft").takeIf { it != 0 } ?: rawId(ctx, "sahl_chime")
        return if (key != "system" && fallbackId != 0) {
            Uri.parse("android.resource://${ctx.packageName}/$fallbackId")
        } else {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }
    }
}

/** What the widgets and banner can show. Order = order on the settings screen. */
object Options {
    val widget = listOf(
        "hijri" to R.string.o_hijri, "date" to R.string.o_date, "city" to R.string.o_city, "since" to R.string.o_since,
        "countdown" to R.string.o_countdown, "sunrise" to R.string.o_sunrise, "qibla" to R.string.o_qibla,
        "refresh_loc" to R.string.o_refresh_loc,
    )
    val banner = listOf(
        "b_times" to R.string.o_b_times, "b_hijri" to R.string.o_hijri, "b_after" to R.string.o_b_after,
    )
    val defaults = mapOf("auto_location" to true, "auto_method" to true, "sound_in_silent" to false, "stop_volume" to true, "stop_flip" to true,
        "fade_in" to true, "custom_vol" to false, "auto_dnd" to false,
        "suhoor_alert" to false, "tahajjud_alert" to false, "adhkar_morning" to false, "adhkar_evening" to false,
        "fast_mon_thu" to false, "fast_white_days" to false, "fast_seasons" to true, "sunnah_expanded" to true,
        "since" to true, "pre_adhan" to false, "iqama" to false, "hijri" to true, "date" to false, "city" to false, "countdown" to true,
        "sunrise" to true, "qibla" to true, "refresh_loc" to true, "b_times" to true, "b_hijri" to true, "b_after" to true,
        "gentle_remembrance" to true, "android_auto_alerts" to true)
}
