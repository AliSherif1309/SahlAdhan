package com.sahl.adhan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Automatically keeps the prayer location up to date with high-precision location acquisition
 * and non-disturbing notifications (low-importance channel, cooldown, and distance/shift gating).
 */
object AutoLocation {
    const val ACTION_LOCATION = "com.sahl.adhan.LOCATION"
    const val ACTION_WIDGET_REFRESH = "com.sahl.adhan.WIDGET_REFRESH"

    private const val PREF_LAST = "lastAutoLoc"
    private const val PREF_NOTIF_TIME = "lastLocNotifTime"
    private const val PREF_NOTIF_LAT = "lastLocNotifLat"
    private const val PREF_NOTIF_LNG = "lastLocNotifLng"

    private const val CHANNEL_ID = "location_quiet"
    private const val NOTIF_ID = 501

    private const val MIN_CITY_CHECK_KM = 1.0
    private const val MIN_SILENT_UPDATE_KM = 3.0
    private const val NOTIFY_MIN_KM = 25.0
    private const val NOTIFY_COOLDOWN_MS = 6 * 60 * 60_000L
    private const val NOTIFY_MIN_SHIFT_MIN = 2L

    private const val MAX_ACCEPTABLE_ACC_M = 1500f
    private const val PASSIVE_MAX_ACC_M = 500f
    private const val GOOD_ACC_M = 500f
    private const val CITY_CHECK_ACC_M = 300f
    private const val HIGH_ACC_TARGET_M = 50f

    private const val PASSIVE_MIN_TIME_MS = 10 * 60_000L
    private const val PASSIVE_MIN_DIST_M = 1_000f
    private const val FG_INTERVAL_MS = 3 * 60_000L
    private const val BG_INTERVAL_MS = 15 * 60_000L
    private const val FIX_TIMEOUT_MS = 10_000L

    data class GeoInfo(val label: String, val countryCode: String)

    fun hasPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasFinePermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackgroundPermission(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 29 ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun markUpdated(ctx: Context) {
        ctx.applicationContext.getSharedPreferences("sahl", Context.MODE_PRIVATE)
            .edit().putLong(PREF_LAST, System.currentTimeMillis()).apply()
    }

    private fun passivePi(ctx: Context): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(
            ctx,
            40,
            Intent(ctx, LocationReceiver::class.java).setAction(ACTION_LOCATION),
            flags,
        )
    }

    /**
     * Registers (or unregisters) passive background location updates.
     * Uses 0% extra battery by receiving fixes whenever any app/OS service locates the device.
     */
    fun syncPassiveRegistration(ctx: Context) {
        val app = ctx.applicationContext
        val lm = app.getSystemService(LocationManager::class.java) ?: return
        val pi = passivePi(app)
        if (!Prefs(app).opt("auto_location") || !hasPermission(app) || !hasBackgroundPermission(app)) {
            try { lm.removeUpdates(pi) } catch (_: Exception) {}
            return
        }
        try {
            lm.removeUpdates(pi)
            lm.requestLocationUpdates(
                LocationManager.PASSIVE_PROVIDER,
                PASSIVE_MIN_TIME_MS,
                PASSIVE_MIN_DIST_M,
                pi,
            )
        } catch (_: SecurityException) {
        } catch (_: Exception) {}
    }

    /** Called by LocationReceiver when a passive background fix arrives. */
    fun onBackgroundLocation(ctx: Context, loc: Location, onDone: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        if (!Prefs(app).opt("auto_location") || (loc.hasAccuracy() && loc.accuracy > PASSIVE_MAX_ACC_M)) {
            onDone?.invoke()
            return
        }
        applyIfMoved(app, loc, silent = false, forceSave = false, onUpdated = null, onDone = onDone)
    }

    /**
     * Checks the current location if auto-location is enabled and throttled interval has elapsed.
     * Silently updates the saved city, reschedules alerts, refreshes widgets, and only notifies on major travel.
     */
    fun checkIfNeeded(
        ctx: Context,
        force: Boolean = false,
        background: Boolean = false,
        onUpdated: (() -> Unit)? = null,
        onDone: (() -> Unit)? = null,
    ) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        if (!prefs.opt("auto_location") || !hasPermission(app) || (background && !hasBackgroundPermission(app))) {
            onDone?.invoke()
            return
        }

        val p = app.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val interval = if (background) BG_INTERVAL_MS else FG_INTERVAL_MS
        if (!force && now - p.getLong(PREF_LAST, 0L) < interval) {
            onDone?.invoke()
            return
        }
        p.edit().putLong(PREF_LAST, now).apply()

        val lm = app.getSystemService(LocationManager::class.java)
        if (lm == null) {
            onDone?.invoke()
            return
        }
        val cached = bestLastKnown(lm)
        val maxCacheAge = if (force || !background) 2 * 60_000L else 10 * 60_000L
        val cachedAccurate = cached != null && (!cached.hasAccuracy() || cached.accuracy <= GOOD_ACC_M)
        if (cached != null && cachedAccurate && now - cached.time in 0..maxCacheAge) {
            applyIfMoved(app, cached, silent = false, forceSave = false, onUpdated = onUpdated, onDone = onDone)
            return
        }

        acquireFix(app, lm, highPrecision = !background, fallback = cached) { loc ->
            if (loc != null) applyIfMoved(app, loc, silent = false, forceSave = false, onUpdated = onUpdated, onDone = onDone)
            else onDone?.invoke()
        }
    }

    /** Manual high-precision refresh (used by "My location" button and Widget refresh icon). */
    fun refreshManual(ctx: Context, onResult: (String?) -> Unit) {
        val app = ctx.applicationContext
        if (!hasPermission(app)) {
            onResult(null)
            return
        }
        val lm = app.getSystemService(LocationManager::class.java)
        if (lm == null) {
            onResult(null)
            return
        }
        acquireFix(app, lm, highPrecision = true, fallback = null) { fix ->
            val loc = fix ?: bestLastKnown(lm)?.takeIf { System.currentTimeMillis() - it.time <= 10 * 60_000L }
            if (loc == null) {
                onResult(null)
                return@acquireFix
            }
            markUpdated(app)
            applyIfMoved(app, loc, silent = true, forceSave = true, onUpdated = null, onDone = null, onLabelReady = onResult)
        }
    }

    private fun isBetterFix(candidate: Location, current: Location?): Boolean {
        if (current == null) return true
        val timeDelta = candidate.time - current.time
        if (abs(timeDelta) <= 5 * 60_000L) {
            val cAcc = if (candidate.hasAccuracy()) candidate.accuracy else Float.MAX_VALUE
            val bAcc = if (current.hasAccuracy()) current.accuracy else Float.MAX_VALUE
            if (cAcc != bAcc) return cAcc < bAcc
        }
        return timeDelta > 0
    }

    private fun bestLastKnown(lm: LocationManager): Location? {
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER)) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        var best: Location? = null
        for (prov in providers) {
            val loc = try { lm.getLastKnownLocation(prov) } catch (_: SecurityException) { null } catch (_: Exception) { null } ?: continue
            if (loc.hasAccuracy() && loc.accuracy > MAX_ACCEPTABLE_ACC_M) continue
            if (isBetterFix(loc, best)) best = loc
        }
        return best
    }

    private fun acquireFix(
        app: Context,
        lm: LocationManager,
        highPrecision: Boolean,
        fallback: Location?,
        onResult: (Location?) -> Unit,
    ) {
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER)) {
                add(LocationManager.FUSED_PROVIDER)
            }
            if (highPrecision && hasFinePermission(app) && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                add(LocationManager.GPS_PROVIDER)
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                add(LocationManager.NETWORK_PROVIDER)
            }
            if (isEmpty() && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                add(LocationManager.GPS_PROVIDER)
            }
        }
        if (providers.isEmpty()) {
            onResult(fallback)
            return
        }

        val done = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())
        val lock = Any()
        var best: Location? = null
        var remaining = providers.size
        val cancels = mutableListOf<CancellationSignal>()
        val listeners = mutableListOf<LocationListener>()

        fun finish() {
            if (done.compareAndSet(false, true)) {
                cancels.forEach { try { it.cancel() } catch (_: Exception) {} }
                listeners.forEach { try { lm.removeUpdates(it) } catch (_: Exception) {} }
                val res = synchronized(lock) { best } ?: fallback
                onResult(res)
            }
        }

        val timeout = Runnable { finish() }
        mainHandler.postDelayed(timeout, FIX_TIMEOUT_MS)

        fun onCandidate(loc: Location?) {
            var finishNow = false
            synchronized(lock) {
                if (loc != null && (!loc.hasAccuracy() || loc.accuracy <= MAX_ACCEPTABLE_ACC_M)) {
                    if (isBetterFix(loc, best)) best = loc
                    if (loc.hasAccuracy() && loc.accuracy <= HIGH_ACC_TARGET_M) finishNow = true
                }
                remaining--
                if (remaining <= 0) finishNow = true
            }
            if (finishNow) {
                mainHandler.removeCallbacks(timeout)
                finish()
            }
        }

        for (prov in providers) {
            try {
                if (Build.VERSION.SDK_INT >= 31 && prov == LocationManager.FUSED_PROVIDER) {
                    val cancel = CancellationSignal()
                    cancels.add(cancel)
                    val req = LocationRequest.Builder(0)
                        .setQuality(if (highPrecision) LocationRequest.QUALITY_HIGH_ACCURACY else LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
                        .setDurationMillis(FIX_TIMEOUT_MS)
                        .setMaxUpdates(1)
                        .build()
                    lm.getCurrentLocation(prov, req, cancel, app.mainExecutor) { loc -> onCandidate(loc) }
                } else if (Build.VERSION.SDK_INT >= 30) {
                    val cancel = CancellationSignal()
                    cancels.add(cancel)
                    lm.getCurrentLocation(prov, cancel, app.mainExecutor) { loc -> onCandidate(loc) }
                } else {
                    lateinit var listener: LocationListener
                    listener = LocationListener { loc -> onCandidate(loc) }
                    listeners.add(listener)
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(prov, listener, Looper.getMainLooper())
                }
            } catch (_: SecurityException) {
                onCandidate(null)
            } catch (_: Exception) {
                onCandidate(null)
            }
        }
    }

    fun reverseGeocode(ctx: Context, lat: Double, lng: Double): GeoInfo {
        val c = ctx.localized()
        val addr = try {
            @Suppress("DEPRECATION")
            Geocoder(c, c.resources.configuration.locales[0]).getFromLocation(lat, lng, 1)?.firstOrNull()
        } catch (_: Exception) { null }
        val label = addr?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
            ?: String.format(Locale.ENGLISH, "%.3f, %.3f", lat, lng)
        val cc = addr?.countryCode?.uppercase(Locale.ENGLISH) ?: ""
        return GeoInfo(label, cc)
    }

    private fun maxPrayerShiftMinutes(oldTimes: List<ZonedDateTime>, newTimes: List<ZonedDateTime>): Long {
        if (oldTimes.size != newTimes.size) return Long.MAX_VALUE
        var maxShift = 0L
        for (i in oldTimes.indices) {
            val diff = abs(Duration.between(oldTimes[i], newTimes[i]).toMinutes())
            if (diff > maxShift) maxShift = diff
        }
        return maxShift
    }

    private fun applyIfMoved(
        app: Context,
        loc: Location,
        silent: Boolean,
        forceSave: Boolean,
        onUpdated: (() -> Unit)?,
        onDone: (() -> Unit)? = null,
        onLabelReady: ((String?) -> Unit)? = null,
    ) {
        Thread {
            var resolvedLabel: String? = null
            try {
                val prefs = Prefs(app)
                val cur = prefs.city
                val oldTz = cur.tz
                val oldCountry = cur.country
                val oldTimes = prefs.fard(LocalDate.now(prefs.zone))
                val newTz = ZoneId.systemDefault().id
                val distKm = PrayerCalc.km(cur.lat, cur.lng, loc.latitude, loc.longitude)
                if (!forceSave && distKm < MIN_CITY_CHECK_KM && oldTz == newTz) return@Thread

                val geo = reverseGeocode(app, loc.latitude, loc.longitude)
                val newName = geo.label
                if (!forceSave && distKm < MIN_SILENT_UPDATE_KM && oldTz == newTz) {
                    val accurateForCity = !loc.hasAccuracy() || loc.accuracy <= CITY_CHECK_ACC_M
                    if (!accurateForCity || newName == cur.en) return@Thread
                }

                val elev = if (loc.hasAltitude() && loc.altitude > 0.0) loc.altitude else 0.0
                prefs.setCustom(newName, loc.latitude, loc.longitude, newTz, geo.countryCode, elev)
                resolvedLabel = geo.label

                val newTimes = prefs.fard(LocalDate.now(prefs.zone))
                Official.syncIfNeeded(app, force = true) { onUpdated?.invoke() }
                Scheduler.scheduleAll(app)
                Widgets.updateAll(app)
                SahlPrayerStateProvider.notifyStateChanged(app)

                if (!silent) {
                    val p = app.getSharedPreferences("sahl", Context.MODE_PRIVATE)
                    val now = System.currentTimeMillis()
                    val lastNotifTime = p.getLong(PREF_NOTIF_TIME, 0L)
                    val lastLat = p.getFloat(PREF_NOTIF_LAT, cur.lat.toFloat()).toDouble()
                    val lastLng = p.getFloat(PREF_NOTIF_LNG, cur.lng.toFloat()).toDouble()
                    val distFromLastNotifKm = PrayerCalc.km(lastLat, lastLng, loc.latitude, loc.longitude)
                    val tzChanged = oldTz != newTz
                    val countryChanged = geo.countryCode.isNotBlank() && oldCountry.isNotBlank() && geo.countryCode != oldCountry
                    val shiftMin = maxPrayerShiftMinutes(oldTimes, newTimes)
                    val shouldNotify = tzChanged || countryChanged ||
                        (distFromLastNotifKm >= NOTIFY_MIN_KM &&
                            now - lastNotifTime >= NOTIFY_COOLDOWN_MS &&
                            shiftMin >= NOTIFY_MIN_SHIFT_MIN)
                    if (shouldNotify) {
                        p.edit()
                            .putLong(PREF_NOTIF_TIME, now)
                            .putFloat(PREF_NOTIF_LAT, loc.latitude.toFloat())
                            .putFloat(PREF_NOTIF_LNG, loc.longitude.toFloat())
                            .apply()
                        notifyUpdated(app, geo.label)
                    }
                }
                onUpdated?.invoke()
            } finally {
                onLabelReady?.invoke(resolvedLabel)
                onDone?.invoke()
            }
        }.start()
    }

    private fun notifyUpdated(app: Context, label: String) {
        try {
            val nm = app.getSystemService(NotificationManager::class.java) ?: return
            if (!nm.areNotificationsEnabled()) return
            val c = app.localized()
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, c.getString(R.string.loc_channel), NotificationManager.IMPORTANCE_LOW)
            )
            val open = PendingIntent.getActivity(
                app, 6, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            val n = SahlNotif.apply(app, Notification.Builder(app, CHANNEL_ID))
                .setContentTitle(c.getString(R.string.loc_updated_title, label))
                .setContentText(c.getString(R.string.loc_updated_body))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID, n)
        } catch (_: Exception) {}
    }
}
