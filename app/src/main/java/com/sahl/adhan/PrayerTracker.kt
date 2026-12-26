package com.sahl.adhan

import android.content.Context
import java.time.LocalDate

/**
 * Lightweight, offline-only daily prayer tracker & streak calculator.
 * Stores a 5-bit mask per calendar day (bit 0 = Fajr .. bit 4 = Isha) in SharedPreferences.
 */
object PrayerTracker {
    private const val PREF_PREFIX = "prayed_"
    private const val MAX_RETAIN_DAYS = 120L

    private fun key(date: LocalDate) = "$PREF_PREFIX$date"

    fun mask(ctx: Context, date: LocalDate): Int =
        ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE).getInt(key(date), 0) and 0x1F

    fun isPrayed(ctx: Context, date: LocalDate, prayerIndex: Int): Boolean {
        if (prayerIndex !in 0..4) return false
        return (mask(ctx, date) and (1 shl prayerIndex)) != 0
    }

    fun toggle(ctx: Context, date: LocalDate, prayerIndex: Int): Boolean {
        if (prayerIndex !in 0..4) return false
        val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        val cur = p.getInt(key(date), 0) and 0x1F
        val bit = 1 shl prayerIndex
        val next = cur xor bit
        val ed = p.edit().putInt(key(date), next)
        pruneOld(p, ed, date.minusDays(MAX_RETAIN_DAYS))
        ed.apply()
        return (next and bit) != 0
    }

    fun setPrayed(ctx: Context, date: LocalDate, prayerIndex: Int, prayed: Boolean) {
        if (prayerIndex !in 0..4) return
        val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        val cur = p.getInt(key(date), 0) and 0x1F
        val bit = 1 shl prayerIndex
        val next = if (prayed) cur or bit else cur and bit.inv()
        val ed = p.edit().putInt(key(date), next)
        pruneOld(p, ed, date.minusDays(MAX_RETAIN_DAYS))
        ed.apply()
    }

    fun count(ctx: Context, date: LocalDate): Int = Integer.bitCount(mask(ctx, date))

    /**
     * Consecutive full-5-prayer days ending at [today] (or [today].minusDays(1) if today is still in progress).
     */
    fun streak(ctx: Context, today: LocalDate): Int {
        val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        var d = if ((p.getInt(key(today), 0) and 0x1F) == 0x1F) today else today.minusDays(1)
        var days = 0
        while (days < MAX_RETAIN_DAYS) {
            if ((p.getInt(key(d), 0) and 0x1F) != 0x1F) break
            days++
            d = d.minusDays(1)
        }
        return days
    }

    /** Returns counts (0..5) for the last [days] days ending on [today], oldest first. */
    fun recentCounts(ctx: Context, today: LocalDate, days: Int = 7): List<Pair<LocalDate, Int>> {
        val p = ctx.getSharedPreferences("sahl", Context.MODE_PRIVATE)
        return (days - 1 downTo 0).map { offset ->
            val d = today.minusDays(offset.toLong())
            d to Integer.bitCount(p.getInt(key(d), 0) and 0x1F)
        }
    }

    private fun pruneOld(
        p: android.content.SharedPreferences,
        ed: android.content.SharedPreferences.Editor,
        cutoff: LocalDate,
    ) {
        for (k in p.all.keys) {
            if (!k.startsWith(PREF_PREFIX)) continue
            val d = runCatching { LocalDate.parse(k.removePrefix(PREF_PREFIX)) }.getOrNull() ?: continue
            if (d.isBefore(cutoff)) ed.remove(k)
        }
    }
}
