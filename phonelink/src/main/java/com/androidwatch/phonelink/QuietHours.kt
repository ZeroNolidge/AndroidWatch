package com.androidwatch.phonelink

import android.content.Context
import java.util.Calendar
import java.util.Locale

/**
 * Automatic do-not-disturb for phone notifications on the watch: between the
 * start and end time they arrive silently (no vibration, no pop-up). Calls can
 * still ring. Times are minutes after midnight; the window may cross midnight.
 */
object QuietHours {
    private fun prefs(c: Context) = c.getSharedPreferences("quiet_hours", Context.MODE_PRIVATE)

    fun enabled(c: Context) = prefs(c).getBoolean("enabled", false)
    fun start(c: Context) = prefs(c).getInt("start", 22 * 60)   // 10:00 PM
    fun end(c: Context) = prefs(c).getInt("end", 7 * 60)        // 7:00 AM
    fun callsRing(c: Context) = prefs(c).getBoolean("calls", true)

    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("enabled", on).apply()
    fun setStart(c: Context, min: Int) = prefs(c).edit().putInt("start", norm(min)).apply()
    fun setEnd(c: Context, min: Int) = prefs(c).edit().putInt("end", norm(min)).apply()
    fun setCallsRing(c: Context, on: Boolean) = prefs(c).edit().putBoolean("calls", on).apply()

    /** True if [minuteOfDay] falls inside start..end (end exclusive, may wrap past midnight). */
    fun inWindow(minuteOfDay: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> minuteOfDay in start until end
        else -> minuteOfDay >= start || minuteOfDay < end
    }

    fun activeNow(c: Context): Boolean {
        if (!enabled(c)) return false
        val cal = Calendar.getInstance()
        return inWindow(cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE), start(c), end(c))
    }

    fun label(min: Int): String {
        val h = min / 60; val m = min % 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        return String.format(Locale.US, "%d:%02d %s", h12, m, if (h < 12) "AM" else "PM")
    }

    private fun norm(min: Int) = ((min % 1440) + 1440) % 1440
}
