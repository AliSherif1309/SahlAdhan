package com.sahl.adhan

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import java.time.LocalDate

/**
 * Legacy Sahl Union endpoints delegated from [SahlPrayerStateProvider]:
 *   content://com.sahl.adhan.union/prayers  -> index (0 Fajr..4 Isha), name, time (epoch ms) for today and tomorrow
 *   content://com.sahl.adhan.union/location -> city, lat, lng, lon, tz, updated_at for Sahl Qibla
 * Sahl Phone uses /prayers to keep calls silent during prayer; Sahl Qibla uses /location to share synced location.
 */
class UnionProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val c = context ?: return null
        return when (uri.pathSegments.firstOrNull()) {
            "prayers" -> queryPrayers(c)
            "location" -> queryLocation(c)
            else -> null
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        internal fun queryPrayers(c: Context): Cursor? = try {
            val prefs = Prefs(c)
            val out = MatrixCursor(arrayOf("index", "name", "time"))
            val today = LocalDate.now(prefs.zone)
            for (d in listOf(today, today.plusDays(1))) {
                prefs.fard(d).forEachIndexed { i, t ->
                    out.addRow(arrayOf<Any>(i, Names.of(c.localized(), i, d), t.toInstant().toEpochMilli()))
                }
            }
            out
        } catch (_: Exception) {
            null
        }

        internal fun queryLocation(c: Context): Cursor? = try {
            val prefs = Prefs(c)
            val city = prefs.city
            val locCtx = c.localized()
            val label = if (Names.isArabic(locCtx)) city.ar else city.en
            val sp = c.getSharedPreferences("sahl", Context.MODE_PRIVATE)
            val updatedAt = maxOf(sp.getLong("loc_updated_at", 0L), sp.getLong("lastAutoLoc", 0L))
            MatrixCursor(arrayOf("city", "lat", "lng", "lon", "tz", "updated_at")).apply {
                addRow(arrayOf<Any>(label, city.lat, city.lng, city.lng, city.tz, updatedAt))
            }
        } catch (_: Exception) {
            null
        }
    }
}
