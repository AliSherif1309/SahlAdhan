package com.sahl.adhan

import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.*

/** Offline prayer-time calculation (Jean Meeus solar ephemeris + regional authorities). */
object PrayerCalc {
    /** ishaMinutes > 0 means Isha = Maghrib + fixed minutes. */
    data class Method(
        val name: String,
        val nameAr: String,
        val fajr: Double,
        val isha: Double,
        val ishaMinutes: Int,
        /** built-in minute offsets: Fajr, Sunrise, Dhuhr, Asr, Maghrib, Isha */
        val off: IntArray = IntArray(6),
        val aladhanId: Int = 3,
    )

    val methods = listOf(
        Method("Qatar · Khatmah timetable", "قطر · مطابق لختمة", 18.0, 0.0, 90, intArrayOf(-2, -1, 0, 0, 2, 0), 10),
        Method("Qatar Calendar House (18°, Isha +90 min)", "دار التقويم القطري (١٨°، العشاء +٩٠ د)", 18.0, 0.0, 90, intArrayOf(-1, -1, 0, 1, 2, 0), 10),
        Method("Gulf (19.5°, Isha +90 min)", "الخليج (١٩٫٥°، العشاء +٩٠ د)", 19.5, 0.0, 90, aladhanId = 8),
        Method("Umm al-Qura (18.5°, Isha +90 min)", "أم القرى (١٨٫٥°، العشاء +٩٠ د)", 18.5, 0.0, 90, aladhanId = 4),
        Method("Muslim World League (18° / 17°)", "رابطة العالم الإسلامي (١٨° / ١٧°)", 18.0, 17.0, 0, aladhanId = 3),
        Method("Egyptian (19.5° / 17.5°)", "الهيئة المصرية (١٩٫٥° / ١٧٫٥°)", 19.5, 17.5, 0, aladhanId = 5),
        Method("Karachi (18° / 18°)", "كراتشي (١٨° / ١٨°)", 18.0, 18.0, 0, aladhanId = 1),
        Method("ISNA (15° / 15°)", "أمريكا الشمالية (١٥° / ١٥°)", 15.0, 15.0, 0, aladhanId = 2),
        Method("UAE · Dubai (18.2° / 18.2°)", "الإمارات · دبي (١٨٫٢° / ١٨٫٢°)", 18.2, 18.2, 0, aladhanId = 16),
        Method("Kuwait (18° / 17.5°)", "الكويت (١٨° / ١٧٫٥°)", 18.0, 17.5, 0, aladhanId = 9),
        Method("Turkey · Diyanet (18° / 17°)", "تركيا · الشؤون الدينية (١٨° / ١٧°)", 18.0, 17.0, 0, aladhanId = 13),
        Method("Morocco · Habous (19° / 17°)", "المغرب · الأوقاف (١٩° / ١٧°)", 19.0, 17.0, 0, aladhanId = 21),
        Method("Jordan · Awqaf (18° / 18°)", "الأردن · الأوقاف (١٨° / ١٨°)", 18.0, 18.0, 0, aladhanId = 23),
        Method("Tunisia (18° / 18°)", "تونس (١٨° / ١٨°)", 18.0, 18.0, 0, aladhanId = 18),
        Method("Algeria (18° / 17°)", "الجزائر (١٨° / ١٧°)", 18.0, 17.0, 0, aladhanId = 19),
        Method("Malaysia · JAKIM (20° / 18°)", "ماليزيا · جاكيم (٢٠° / ١٨°)", 20.0, 18.0, 0, aladhanId = 17),
        Method("Singapore · MUIS (20° / 18°)", "سنغافورة · مويس (٢٠° / ١٨°)", 20.0, 18.0, 0, aladhanId = 11),
        Method("Indonesia · KEMENAG (20° / 18°)", "إندونيسيا · وزارة الشؤون الدينية (٢٠° / ١٨°)", 20.0, 18.0, 0, aladhanId = 20),
        Method("France · UOIF (12° / 12°)", "فرنسا · اتحاد المنظمات الإسلامية (١٢° / ١٢°)", 12.0, 12.0, 0, aladhanId = 12),
    )

    /** qch = city id on the official Qatar Calendar House site (0 = not published there) */
    data class City(
        val en: String,
        val ar: String,
        val lat: Double,
        val lng: Double,
        val tz: String,
        val qch: Int = 0,
        val country: String = "",
        val elev: Double = 0.0,
    )

    val cities = listOf(
        City("Doha", "الدوحة", 25.2854, 51.5310, "Asia/Qatar", 3, "QA", elev = 10.0),
        City("Al Wakrah", "الوكرة", 25.1659, 51.6038, "Asia/Qatar", country = "QA", elev = 5.0),
        City("Al Khor", "الخور", 25.6839, 51.5058, "Asia/Qatar", country = "QA", elev = 5.0),
        City("Al Shamal", "الشمال", 26.1293, 51.2009, "Asia/Qatar", 6, "QA", elev = 5.0),
        City("Mesaieed", "مسيعيد", 24.9909, 51.5493, "Asia/Qatar", 13, "QA", elev = 5.0),
        City("Dukhan", "دخان", 25.4250, 50.7820, "Asia/Qatar", 14, "QA", elev = 30.0),
        City("Abu Samra", "أبو سمرة", 24.7469, 50.8325, "Asia/Qatar", 15, "QA", elev = 15.0),
        City("Halul", "حالول", 25.6750, 52.4100, "Asia/Qatar", 16, "QA", elev = 10.0),
        City("Makkah", "مكة المكرمة", 21.4225, 39.8262, "Asia/Riyadh", 8, "SA", elev = 277.0),
        City("Madinah", "المدينة المنورة", 24.4672, 39.6111, "Asia/Riyadh", 10, "SA", elev = 608.0),
        City("Riyadh", "الرياض", 24.7136, 46.6753, "Asia/Riyadh", 5, "SA", elev = 612.0),
        City("Dubai", "دبي", 25.2048, 55.2708, "Asia/Dubai", country = "AE", elev = 5.0),
        City("Abu Dhabi", "أبوظبي", 24.4539, 54.3773, "Asia/Dubai", 9, "AE", elev = 6.0),
        City("Kuwait City", "الكويت", 29.3759, 47.9774, "Asia/Kuwait", 7, "KW", elev = 16.0),
        City("Manama", "المنامة", 26.2285, 50.5860, "Asia/Bahrain", 11, "BH", elev = 5.0),
        City("Muscat", "مسقط", 23.5880, 58.3829, "Asia/Muscat", 12, "OM", elev = 15.0),
        City("Cairo", "القاهرة", 30.0444, 31.2357, "Africa/Cairo", country = "EG", elev = 23.0),
    )

    fun isInQatarBounds(lat: Double, lng: Double): Boolean = lat in 24.4..26.3 && lng in 50.6..52.5

    fun methodIndexForCountry(countryCode: String): Int = when (countryCode.uppercase()) {
        "QA" -> 0
        "SA" -> 3
        "AE" -> 8
        "KW" -> 9
        "BH", "OM" -> 2
        "EG", "SD", "LY", "SY", "LB", "IQ", "PS" -> 5
        "JO" -> 12
        "TR" -> 10
        "MA" -> 11
        "DZ" -> 14
        "TN" -> 13
        "PK", "IN", "BD", "AF" -> 6
        "MY" -> 15
        "SG" -> 16
        "ID" -> 17
        "US", "CA" -> 7
        "FR" -> 18
        else -> 4
    }

    private const val KAABA_LAT = 21.422487
    private const val KAABA_LNG = 39.826206

    /** Great-circle Qibla bearing in degrees clockwise from true North [0, 360). */
    fun qiblaBearing(lat: Double, lng: Double): Double {
        val phi1 = rad(lat)
        val phi2 = rad(KAABA_LAT)
        val dLambda = rad(KAABA_LNG - lng)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        return fix(deg(atan2(y, x)), 360.0)
    }

    /** Great-circle distance to the Kaaba in kilometers. */
    fun qiblaDistanceKm(lat: Double, lng: Double): Double = km(lat, lng, KAABA_LAT, KAABA_LNG)

    /** Extended offline world city directory for instant offline search (keeps [cities] fixed at 17). */
    val worldCities = listOf(
        City("Lusail", "لوسيل", 25.4300, 51.4900, "Asia/Qatar", 3, "QA", 5.0),
        City("Al Rayyan", "الريان", 25.2919, 51.4244, "Asia/Qatar", 3, "QA", 15.0),
        City("Jeddah", "جدة", 21.4858, 39.1925, "Asia/Riyadh", 0, "SA", 12.0),
        City("Dammam", "الدمام", 26.4207, 50.0888, "Asia/Riyadh", 0, "SA", 10.0),
        City("Khobar", "الخبر", 26.2172, 50.1971, "Asia/Riyadh", 0, "SA", 5.0),
        City("Sharjah", "الشارقة", 25.3463, 55.4209, "Asia/Dubai", 0, "AE", 6.0),
        City("Amman", "عمّان", 31.9454, 35.9284, "Asia/Amman", 0, "JO", 773.0),
        City("Jerusalem", "القدس", 31.7683, 35.2137, "Asia/Jerusalem", 0, "PS", 754.0),
        City("Beirut", "بيروت", 33.8938, 35.5018, "Asia/Beirut", 0, "LB", 40.0),
        City("Damascus", "دمشق", 33.5138, 36.2765, "Asia/Damascus", 0, "SY", 680.0),
        City("Baghdad", "بغداد", 33.3152, 44.3661, "Asia/Baghdad", 0, "IQ", 34.0),
        City("Alexandria", "الإسكندرية", 31.2001, 29.9187, "Africa/Cairo", 0, "EG", 5.0),
        City("Casablanca", "الدار البيضاء", 33.5731, -7.5898, "Africa/Casablanca", 0, "MA", 27.0),
        City("Rabat", "الرباط", 34.0209, -6.8416, "Africa/Casablanca", 0, "MA", 50.0),
        City("Algiers", "الجزائر", 36.7538, 3.0588, "Africa/Algiers", 0, "DZ", 25.0),
        City("Tunis", "تونس", 36.8065, 10.1815, "Africa/Tunis", 0, "TN", 10.0),
        City("Khartoum", "الخرطوم", 15.5007, 32.5599, "Africa/Khartoum", 0, "SD", 381.0),
        City("Istanbul", "إسطنبول", 41.0082, 28.9784, "Europe/Istanbul", 0, "TR", 40.0),
        City("Ankara", "أنقرة", 39.9334, 32.8597, "Europe/Istanbul", 0, "TR", 938.0),
        City("London", "لندن", 51.5074, -0.1278, "Europe/London", 0, "GB", 11.0),
        City("Paris", "باريس", 48.8566, 2.3522, "Europe/Paris", 0, "FR", 35.0),
        City("Berlin", "برلين", 52.5200, 13.4050, "Europe/Berlin", 0, "DE", 34.0),
        City("Amsterdam", "أمستردام", 52.3676, 4.9041, "Europe/Amsterdam", 0, "NL", 2.0),
        City("Madrid", "مدريد", 40.4168, -3.7038, "Europe/Madrid", 0, "ES", 667.0),
        City("Rome", "روما", 41.9028, 12.4964, "Europe/Rome", 0, "IT", 21.0),
        City("Geneva", "جنيف", 46.2044, 6.1432, "Europe/Zurich", 0, "CH", 375.0),
        City("New York", "نيويورك", 40.7128, -74.0060, "America/New_York", 0, "US", 10.0),
        City("Washington", "واشنطن", 38.9072, -77.0369, "America/New_York", 0, "US", 15.0),
        City("Chicago", "شيكاغو", 41.8781, -87.6298, "America/Chicago", 0, "US", 181.0),
        City("Houston", "هيوستن", 29.7604, -95.3698, "America/Chicago", 0, "US", 15.0),
        City("Los Angeles", "لوس أنجلوس", 34.0522, -118.2437, "America/Los_Angeles", 0, "US", 89.0),
        City("Toronto", "تورنتو", 43.6532, -79.3832, "America/Toronto", 0, "CA", 76.0),
        City("Kuala Lumpur", "كوالالمبور", 3.1390, 101.6869, "Asia/Kuala_Lumpur", 0, "MY", 66.0),
        City("Jakarta", "جاكرتا", -6.2088, 106.8456, "Asia/Jakarta", 0, "ID", 8.0),
        City("Singapore", "سنغافورة", 1.3521, 103.8198, "Asia/Singapore", 0, "SG", 15.0),
        City("Karachi", "كراتشي", 24.8607, 67.0011, "Asia/Karachi", 0, "PK", 10.0),
        City("Lahore", "لاهور", 31.5204, 74.3587, "Asia/Karachi", 0, "PK", 217.0),
        City("Islamabad", "إسلام آباد", 33.6844, 73.0479, "Asia/Karachi", 0, "PK", 507.0),
        City("Dhaka", "دكا", 23.8103, 90.4125, "Asia/Dhaka", 0, "BD", 4.0),
        City("Mumbai", "مومباي", 19.0760, 72.8777, "Asia/Kolkata", 0, "IN", 14.0),
        City("Tokyo", "طوكيو", 35.6762, 139.6503, "Asia/Tokyo", 0, "JP", 40.0),
        City("Sydney", "سيدني", -33.8688, 151.2093, "Australia/Sydney", 0, "AU", 19.0),
        City("Melbourne", "ملبورن", -37.8136, 144.9631, "Australia/Melbourne", 0, "AU", 31.0),
    )

    fun searchOfflineCities(query: String): List<City> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return (cities + worldCities).filter {
            it.en.lowercase().contains(q) || it.ar.contains(q)
        }.distinctBy { it.en.lowercase() }.take(8)
    }

    /** Distance in km between two points (haversine) */
    fun km(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = rad(lat2 - lat1); val dLng = rad(lng2 - lng1)
        val a = (sin(dLat / 2).pow(2) + cos(rad(lat1)) * cos(rad(lat2)) * sin(dLng / 2).pow(2))
            .coerceIn(0.0, 1.0)
        return 6371.0 * 2 * atan2(sqrt(a), sqrt(1.0 - a))
    }

    /** Umm al-Qura uses +120 min for Isha during Ramadan (Hijri month 9), +90 min otherwise. */
    fun effectiveIshaMinutes(date: LocalDate, m: Method): Int {
        if (m.aladhanId == 4 && m.ishaMinutes > 0) {
            val isRamadan = try {
                java.time.chrono.HijrahDate.from(date).get(java.time.temporal.ChronoField.MONTH_OF_YEAR) == 9
            } catch (_: Exception) {
                false
            }
            if (isRamadan) return 120
        }
        return m.ishaMinutes
    }

    data class SunnahTimes(
        val imsak: ZonedDateTime,
        val duhaStart: ZonedDateTime,
        val duhaEnd: ZonedDateTime,
        val midnight: ZonedDateTime,
        val lastThird: ZonedDateTime,
    )

    /** Computes Imsak, Duha window, Islamic Midnight, and Last Third of the Night. */
    fun sunnahTimes(todayTimes: List<ZonedDateTime>, tomorrowFajr: ZonedDateTime, imsakBeforeFajrMin: Int): SunnahTimes {
        val fajr = todayTimes[0]
        val sunrise = todayTimes[1]
        val dhuhr = todayTimes[2]
        val maghrib = todayTimes[4]
        val nightSec = Duration.between(maghrib, tomorrowFajr).seconds.coerceAtLeast(0L)
        return SunnahTimes(
            imsak = fajr.minusMinutes(imsakBeforeFajrMin.toLong()),
            duhaStart = sunrise.plusMinutes(15),
            duhaEnd = dhuhr.minusMinutes(10),
            midnight = maghrib.plusSeconds(nightSec / 2),
            lastThird = tomorrowFajr.minusSeconds(nightSec / 3),
        )
    }

    private val computeCache = object : LinkedHashMap<String, List<ZonedDateTime>>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ZonedDateTime>>?): Boolean = size > 128
    }

    /** Returns 6 times: Fajr, Sunrise, Dhuhr, Asr, Maghrib, Isha. adj = 5 values (no sunrise). */
    fun compute(date: LocalDate, city: City, m: Method, hanafi: Boolean, adj: IntArray): List<ZonedDateTime> {
        val cacheKey = "${date}|${city.lat}|${city.lng}|${city.tz}|${city.elev}|${m.name}|${m.fajr}|${m.isha}|${m.ishaMinutes}|${m.aladhanId}|$hanafi|${adj.contentToString()}"
        synchronized(computeCache) {
            computeCache[cacheKey]?.let { return it }
        }
        val jd = julian(date)
        val lat = city.lat
        val lngHours = city.lng / 15.0

        fun noonUtc(t: Double): Double {
            val eqt = sun(jd + t / 24.0).second
            return 12.0 - eqt - lngHours
        }
        // Time (UTC hours) when the sun is at altitude `alt` degrees; before noon if `morning`.
        fun atAltitude(alt: Double, guess: Double, morning: Boolean): Double {
            var t = guess
            repeat(3) {
                if (!t.isFinite()) return Double.NaN
                val decl = sun(jd + t / 24.0).first
                val denom = cos(rad(lat)) * cos(rad(decl))
                if (denom == 0.0 || !denom.isFinite()) return Double.NaN
                val cosH = (sin(rad(alt)) - sin(rad(lat)) * sin(rad(decl))) / denom
                if (!cosH.isFinite() || cosH < -1.0 || cosH > 1.0) return Double.NaN   // sun never reaches this angle today
                val h = deg(acos(cosH)) / 15.0
                val noon = noonUtc(t)
                t = if (morning) noon - h else noon + h
            }
            return if (t.isFinite()) t else Double.NaN
        }

        val dhuhr = noonUtc(12.0 - lngHours).let { if (it.isFinite()) it else 12.0 - lngHours }
        val fajr = atAltitude(-m.fajr, 5.0 - lngHours, true)
        val sunAlt = -0.8333 - 0.0347 * sqrt(max(0.0, city.elev))
        var sunrise = atAltitude(sunAlt, 6.0 - lngHours, true)
        var maghrib = atAltitude(sunAlt, 18.0 - lngHours, false)
        // Guard polar summer (midnight sun) & polar winter (polar night) with symmetric solar-noon anchors.
        if (!sunrise.isFinite()) sunrise = if (maghrib.isFinite()) (2.0 * dhuhr - maghrib) else (dhuhr - 6.0)
        if (!maghrib.isFinite()) maghrib = if (sunrise.isFinite()) (2.0 * dhuhr - sunrise) else (dhuhr + 6.0)
        if (sunrise >= dhuhr) sunrise = dhuhr - 6.0
        if (maghrib <= dhuhr) maghrib = dhuhr + 6.0

        var asr = run {
            var t = 15.0 - lngHours
            repeat(3) {
                if (!t.isFinite()) return@run Double.NaN
                val decl = sun(jd + t / 24.0).first
                val factor = if (hanafi) 2.0 else 1.0
                val alt = deg(atan(1.0 / (factor + tan(rad(abs(lat - decl))))))
                t = atAltitude(alt, t, false)
            }
            t
        }
        if (!asr.isFinite() || asr <= dhuhr || asr >= maghrib) {
            asr = dhuhr + (maghrib - dhuhr) * 0.5
        }

        val ishaMin = effectiveIshaMinutes(date, m)
        var isha = if (ishaMin > 0) maghrib + ishaMin / 60.0
                   else atAltitude(-m.isha, 19.5 - lngHours, false)
        // Far north/south in summer or polar latitudes: fall back to angle-based / 1/7th-of-day share.
        var fajrT = fajr
        val rawNight = 24.0 - (maghrib - sunrise)
        val night = if (rawNight.isFinite() && rawNight > 0.0) rawNight else 24.0 / 7.0
        if (!fajrT.isFinite() || fajrT >= sunrise) {
            val share = if (m.fajr > 0.0) m.fajr / 60.0 else (1.0 / 7.0)
            fajrT = sunrise - share * night
        }
        if (!isha.isFinite() || isha <= maghrib) {
            val share = if (m.isha > 0.0) m.isha / 60.0 else (1.0 / 7.0)
            isha = maghrib + share * night
        }

        val zone = ZoneId.of(city.tz)
        val base = date.atStartOfDay(ZoneOffset.UTC)
        fun toZ(h: Double, adjMin: Int): ZonedDateTime {
            val safeH = if (h.isFinite()) h else dhuhr
            val secs = (safeH * 3600.0).roundToLong() + adjMin * 60L
            return if (m.aladhanId == 10) {
                // Preserve exact Qatar timetable ceiling rounding
                val z = base.plusSeconds(secs).withZoneSameInstant(zone)
                (if (z.second > 0) z.plusMinutes(1) else z).withSecond(0).withNano(0)
            } else {
                // Standard nearest-minute rounding for global methods (floorDiv handles negative UTC secs accurately)
                base.plusSeconds(Math.floorDiv(secs + 30L, 60L) * 60L).withZoneSameInstant(zone).withSecond(0).withNano(0)
            }
        }
        val o = m.off
        // with a fixed Isha interval, Isha follows Maghrib's offset too
        val ishaOff = o[5] + (if (ishaMin > 0) o[4] else 0)
        val result = listOf(
            toZ(fajrT, o[0] + adj[0]), toZ(sunrise, o[1]), toZ(dhuhr, o[2] + adj[1]),
            toZ(asr, o[3] + adj[2]), toZ(maghrib, o[4] + adj[3]), toZ(isha, ishaOff + adj[4])
        )
        synchronized(computeCache) {
            computeCache[cacheKey] = result
        }
        return result
    }

    private fun julian(d: LocalDate): Double {
        var y = d.year; var mo = d.monthValue
        if (mo <= 2) { y -= 1; mo += 12 }
        val a = floor(y / 100.0); val b = 2 - a + floor(a / 4.0)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (mo + 1)) + d.dayOfMonth + b - 1524.5
    }

    /** Jean Meeus solar position: (declination degrees, equation of time hours) */
    private fun sun(jd: Double): Pair<Double, Double> {
        val t = (jd - 2451545.0) / 36525.0
        val t2 = t * t
        val l0 = fix(280.46646 + 36000.76983 * t + 0.0003032 * t2, 360.0)
        val m = fix(357.52911 + 35999.05029 * t - 0.0001537 * t2, 360.0)
        val c = (1.914602 - 0.004817 * t - 0.000014 * t2) * sin(rad(m)) +
            (0.019993 - 0.000101 * t) * sin(rad(2 * m)) +
            0.000289 * sin(rad(3 * m))
        val trueLng = l0 + c
        val omega = 125.04 - 1934.136 * t
        val appLng = trueLng - 0.00569 - 0.00478 * sin(rad(omega))
        val e0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val e = e0 + 0.00256 * cos(rad(omega))
        val ra = fix(deg(atan2(cos(rad(e)) * sin(rad(appLng)), cos(rad(appLng)))) / 15.0, 24.0)
        var eqt = l0 / 15.0 - ra
        eqt -= 24.0 * round(eqt / 24.0)
        val decl = deg(asin(sin(rad(e)) * sin(rad(appLng))))
        return decl to eqt
    }

    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI
    private fun fix(a: Double, b: Double): Double { val r = a - b * floor(a / b); return if (r < 0) r + b else r }
}
