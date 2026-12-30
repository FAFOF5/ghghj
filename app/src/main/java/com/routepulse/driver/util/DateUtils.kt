package com.routepulse.driver.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object DateUtils {
    /**
     * Delivery work-day rollover at 2:00 AM:
     * Anything between 00:00 and 01:59 belongs to the previous day's shift.
     * At 02:00 AM a brand new work-day key starts automatically without deleting old data.
     */
    fun currentWorkDayKey(cutoffHour: Int = 2): String = workDayKeyFor(System.currentTimeMillis(), cutoffHour)

    fun workDayKeyFor(timestampMs: Long, cutoffHour: Int = 2): String {
        val cal = Calendar.getInstance().apply {
            timeInMillis = timestampMs
            add(Calendar.HOUR_OF_DAY, -cutoffHour)
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    fun formatWorkDayLabel(dayKey: String, isArabic: Boolean): String {
        val today = currentWorkDayKey()
        val cal = Calendar.getInstance().apply {
            add(Calendar.HOUR_OF_DAY, -2)
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val yesterday = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)

        return when (dayKey) {
            today -> if (isArabic) "اليوم ($dayKey)" else "Today ($dayKey)"
            yesterday -> if (isArabic) "أمس ($dayKey)" else "Yesterday ($dayKey)"
            else -> dayKey
        }
    }
}
