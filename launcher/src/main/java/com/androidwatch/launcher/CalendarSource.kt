package com.androidwatch.launcher

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** The next thing on your calendar (from the Google calendars synced on the watch). */
data class NextEvent(
    val id: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val location: String?,
) {
    /** "NOW", "2:30 PM", "TOMORROW 9:00 AM", "TODAY" (all day). */
    fun whenLabel(now: Long = System.currentTimeMillis()): String {
        val fmt = DateFormat.getTimeInstance(DateFormat.SHORT)
        val tomorrow = isTomorrow(begin, now)
        return when {
            allDay -> if (tomorrow) "TOMORROW" else "TODAY"
            begin <= now -> "NOW · until ${fmt.format(Date(end))}"
            tomorrow -> "TOMORROW ${fmt.format(Date(begin))}"
            else -> fmt.format(Date(begin))
        }
    }

    private fun isTomorrow(t: Long, now: Long): Boolean {
        val a = Calendar.getInstance().apply { timeInMillis = now }
        val b = Calendar.getInstance().apply { timeInMillis = t }
        a.add(Calendar.DAY_OF_YEAR, 1)
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }
}

object CalendarSource {
    val PERMISSION = Manifest.permission.READ_CALENDAR

    /**
     * Next event in the coming 24 hours: something happening now or the next
     * one to start. Timed events win over all-day ones. Null if none or no permission.
     */
    fun next(context: Context, now: Long = System.currentTimeMillis()): NextEvent? {
        if (!context.hasPermission(PERMISSION)) return null
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - 12 * 3_600_000L) // catch all-day events that began at midnight
            ContentUris.appendId(it, now + 24 * 3_600_000L)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val events = mutableListOf<NextEvent>()
        runCatching {
            context.contentResolver.query(
                uri, cols,
                "${CalendarContract.Instances.VISIBLE} = 1",
                null, "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val end = c.getLong(3)
                    // Skip finished events and ones you declined.
                    if (end <= now || c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    events += NextEvent(
                        id = c.getLong(0),
                        title = c.getString(1)?.takeIf { it.isNotBlank() } ?: "(No title)",
                        begin = c.getLong(2),
                        end = end,
                        allDay = c.getInt(4) == 1,
                        location = c.getString(5)?.takeIf { it.isNotBlank() },
                    )
                }
            }
        }
        return events.firstOrNull { !it.allDay } ?: events.firstOrNull()
    }

    /** Opens the event in the calendar app (or the calendar app itself). */
    fun open(context: Context, event: NextEvent?) {
        val intent = if (event != null) {
            Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id))
        } else {
            Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build())
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
