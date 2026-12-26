package com.sahl.adhan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Online timetable synchronization:
 * 1. Qatar Calendar House (qatarch.com/cal) for Qatar & Gulf cities with a QCH id.
 * 2. AlAdhan monthly calendar API for all other locations worldwide using the country's authoritative method.
 */
object Official {
    private const val URL_CAL = "https://www.qatarch.com/cal"
    private const val URL_ALADHAN = "https://api.aladhan.com/v1/calendar"
    val QATAR: ZoneId = ZoneId.of("Asia/Qatar")

    fun key(qch: Int, date: LocalDate) = "qch_${qch}_$date"
    fun aladhanKey(date: LocalDate) = "al_$date"
    fun aladhanSigKey(year: Int, month: Int) = "al_sig_${year}_$month"
    fun aladhanSigKey(date: LocalDate) = aladhanSigKey(date.year, date.monthValue)

    fun aladhanSig(city: PrayerCalc.City, methodId: Int, hanafi: Boolean, ym: String): String =
        String.format(Locale.ENGLISH, "%.2f_%.2f_%d_%d_%s", city.lat, city.lng, methodId, if (hanafi) 1 else 0, ym)

    /** Site shows 12-hour times without am/pm: convert to minutes after midnight */
    private fun toMin(s: String, row: Int): Int {
        val (h0, m) = s.trim().split(":").map { it.toInt() }
        var h = h0
        when (row) {
            0, 1 -> if (h == 12) h = 0                 // Fajr, Sunrise: morning
            2 -> if (h < 10) h += 12                   // Dhuhr: 11:xx / 12:xx / 1:xx
            else -> if (h < 12) h += 12                // Asr, Maghrib, Isha: afternoon/evening
        }
        return h * 60 + m
    }

    private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")

    private fun pruneOldKeys(
        p: android.content.SharedPreferences,
        ed: android.content.SharedPreferences.Editor,
        prefix: String,
        cutoff: LocalDate,
    ) {
        for (k in p.all.keys) {
            if (!k.startsWith(prefix)) continue
            val dateStr = k.substringAfterLast('_')
            if (!ISO_DATE.matches(dateStr)) continue
            try {
                if (LocalDate.parse(dateStr).isBefore(cutoff)) ed.remove(k)
            } catch (_: Exception) {}
        }
    }

    /** Blocking. Returns true if today's official Qatar Calendar House times were saved. */
    fun fetchQch(ctx: Context): Boolean {
        var con: HttpURLConnection? = null
        return try {
            con = (URL(URL_CAL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000; readTimeout = 15000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) SahlAdhan")
            }
            if (con.responseCode !in 200..299) return false
            val html = con.inputStream.bufferedReader().use { it.readText() }
            val json = Regex("prayData\\s*=\\s*(\\[.*?\\]);", RegexOption.DOT_MATCHES_ALL).find(html)!!.groupValues[1]
            val arr = JSONArray(json)
            val today = LocalDate.now(QATAR)
            val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
            val ed = p.edit()
            pruneOldKeys(p, ed, "qch_", today.minusDays(2))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val mins = listOf("fajr", "shrouq", "thahr", "aser", "moghreb", "ishaa")
                    .mapIndexed { r, k -> toMin(o.getString(k), r) }
                ed.putString(key(o.getInt("cityId"), today), mins.joinToString(","))
            }
            ed.putString("qch_last", today.toString()).apply()
            true
        } catch (_: Exception) {
            false
        } finally {
            con?.disconnect()
        }
    }

    fun fetch(ctx: Context): Boolean = fetchQch(ctx)

    private fun parse24hMin(s: String): Int {
        val clean = s.substringBefore(" ").trim()
        val parts = clean.split(":")
        return parts[0].toInt() * 60 + parts[1].toInt()
    }

    private fun fetchAlAdhanMonth(
        ctx: Context,
        city: PrayerCalc.City,
        method: PrayerCalc.Method,
        hanafi: Boolean,
        year: Int,
        month: Int,
        updateTzFromMeta: Boolean = false,
    ): Boolean {
        var con: HttpURLConnection? = null
        return try {
            val school = if (hanafi) 1 else 0
            val urlStr = String.format(
                Locale.ENGLISH,
                "%s/%d/%d?latitude=%.5f&longitude=%.5f&method=%d&school=%d&latitudeAdjustmentMethod=3",
                URL_ALADHAN, year, month, city.lat, city.lng, method.aladhanId, school
            )
            con = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000; readTimeout = 15000
                setRequestProperty("User-Agent", "SahlAdhan")
            }
            if (con.responseCode !in 200..299) return false
            val body = con.inputStream.bufferedReader().use { it.readText() }
            val data = JSONObject(body).getJSONArray("data")
            if (data.length() == 0) return false
            val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
            val ed = p.edit()
            val zone = runCatching { ZoneId.of(city.tz) }.getOrElse { ZoneId.systemDefault() }
            pruneOldKeys(p, ed, "al_", LocalDate.now(zone).minusDays(7))
            var metaTz: String? = null
            var metaMethodName: String? = null
            for (i in 0 until data.length()) {
                val item = data.getJSONObject(i)
                val gregStr = item.getJSONObject("date").getJSONObject("gregorian").getString("date") // DD-MM-YYYY
                val dp = gregStr.split("-")
                val d = LocalDate.of(dp[2].toInt(), dp[1].toInt(), dp[0].toInt())
                val timings = item.getJSONObject("timings")
                val mins = listOf("Fajr", "Sunrise", "Dhuhr", "Asr", "Maghrib", "Isha").map { parse24hMin(timings.getString(it)) }
                ed.putString(aladhanKey(d), mins.joinToString(","))
                if (i == 0 && item.has("meta")) {
                    val meta = item.getJSONObject("meta")
                    metaTz = meta.optString("timezone", "").takeIf { it.isNotBlank() }
                    metaMethodName = meta.optJSONObject("method")?.optString("name", "")?.takeIf { it.isNotBlank() }
                }
            }
            if (updateTzFromMeta && metaTz != null) {
                try {
                    ZoneId.of(metaTz)
                    ed.putString("c_tz", metaTz)
                } catch (_: Exception) {}
            }
            ed.putString(aladhanSigKey(year, month), aladhanSig(city, method.aladhanId, hanafi, "$year-$month"))
            ed.putString("al_method_name", metaMethodName ?: method.name)
            ed.apply()
            true
        } catch (_: Exception) {
            false
        } finally {
            con?.disconnect()
        }
    }

    /** Blocking. Fetches current month (and next month if >= 27th) from AlAdhan API. */
    fun fetchAlAdhan(
        ctx: Context,
        city: PrayerCalc.City,
        method: PrayerCalc.Method,
        hanafi: Boolean,
        date: LocalDate,
        updateTzFromMeta: Boolean = false,
    ): Boolean {
        val ok = fetchAlAdhanMonth(ctx, city, method, hanafi, date.year, date.monthValue, updateTzFromMeta)
        if (ok && date.dayOfMonth >= 27) {
            val next = date.plusMonths(1)
            fetchAlAdhanMonth(ctx, city, method, hanafi, next.year, next.monthValue, false)
        }
        return ok
    }

    /** Fetch in the background if today's times are missing, then refresh everything. */
    fun syncIfNeeded(ctx: Context, force: Boolean = false, updateTzFromMeta: Boolean = false, done: ((Boolean) -> Unit)? = null) {
        val prefs = Prefs(ctx)
        val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        if (!prefs.officialSync) { done?.invoke(false); return }
        val c = prefs.city
        val app = ctx.applicationContext
        if (c.qch > 0) {
            if (!force && p.getString("qch_last", "") == LocalDate.now(QATAR).toString()) { done?.invoke(true); return }
            Thread {
                val ok = fetchQch(app)
                if (ok) { Scheduler.scheduleAll(app); Widgets.updateAll(app); SahlPrayerStateProvider.notifyStateChanged(app) }
                done?.invoke(ok)
            }.start()
        } else {
            val today = LocalDate.now(prefs.zone)
            val m = prefs.effectiveMethod()
            val sig = aladhanSig(c, m.aladhanId, prefs.hanafi, "${today.year}-${today.monthValue}")
            val hasToday = p.getString(aladhanSigKey(today), "") == sig && p.getString(aladhanKey(today), null) != null
            val needsNextMonth = today.dayOfMonth >= 27 && run {
                val next = today.plusMonths(1)
                val nextSig = aladhanSig(c, m.aladhanId, prefs.hanafi, "${next.year}-${next.monthValue}")
                p.getString(aladhanSigKey(next), "") != nextSig
            }
            if (!force && hasToday && !needsNextMonth) {
                done?.invoke(true)
                return
            }
            Thread {
                val ok = fetchAlAdhan(app, c, m, prefs.hanafi, today, updateTzFromMeta)
                if (ok) { Scheduler.scheduleAll(app); Widgets.updateAll(app); SahlPrayerStateProvider.notifyStateChanged(app) }
                done?.invoke(ok)
            }.start()
        }
    }
}
