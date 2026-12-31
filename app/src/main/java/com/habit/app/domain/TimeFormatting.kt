package com.habit.app.domain

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object TimeFormatting {
    const val MINUTES_PER_DAY = 1440
    const val STEP_MINUTES = 5
    private val ShortDateFormatter = DateTimeFormatter.ofPattern("dd/MM/yy", Locale.US)

    /**
     * Formats a minute of day (`0..1439`) as a 12-hour clock string, e.g. `08:00 AM`, `10:00 PM`.
     */
    fun formatMinuteOfDay(minuteOfDay: Int): String {
        val normalized = ((minuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val hour24 = normalized / 60
        val minute = normalized % 60
        val period = if (hour24 < 12) "AM" else "PM"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return String.format(Locale.US, "%02d:%02d %s", hour12, minute, period)
    }

    /**
     * Formats a minute of day (`0..1439`) as compact 24-hour time without leading zero on hour,
     * e.g. `8:00`, `14:30`.
     */
    fun formatCompact24Hour(minuteOfDay: Int): String {
        val normalized = ((minuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val hour24 = normalized / 60
        val minute = normalized % 60
        return String.format(Locale.US, "%d:%02d", hour24, minute)
    }

    /**
     * Formats a minute of day (`0..1439`) as zero-padded 24-hour time `HH:mm`, e.g. `08:05`, `14:30`.
     */
    fun formatPadded24Hour(minuteOfDay: Int): String {
        val normalized = ((minuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val hour24 = normalized / 60
        val minute = normalized % 60
        return String.format(Locale.US, "%02d:%02d", hour24, minute)
    }

    /**
     * Formats a duration in minutes into concise human-readable text, e.g. `45m`, `1h`, `1h 30m`.
     */
    fun formatGapDuration(durationMinutes: Int): String {
        val safeMinutes = durationMinutes.coerceAtLeast(0)
        val hours = safeMinutes / 60
        val mins = safeMinutes % 60
        return when {
            hours == 0 -> "${mins}m"
            mins == 0 -> "${hours}h"
            else -> "${hours}h ${mins}m"
        }
    }

    /**
     * Formats a duration in minutes into spaced Inbox label text, e.g. `30 min`, `1 h`, `1 h 30 min`.
     */
    fun formatVerboseDuration(durationMinutes: Int): String {
        val safeMinutes = durationMinutes.coerceAtLeast(0)
        val hours = safeMinutes / 60
        val mins = safeMinutes % 60
        return when {
            hours == 0 -> "$mins min"
            mins == 0 -> "$hours h"
            else -> "$hours h $mins min"
        }
    }

    /**
     * 5-minute increments from 04:00 AM (240) through 12:00 PM (720) inclusive.
     */
    fun buildWakeUpTimeSlots(): List<Int> = (240..720 step STEP_MINUTES).toList()

    /**
     * 5-minute increments from 07:00 PM (1140) through midnight (0) to 03:00 AM (180) inclusive.
     */
    fun buildSleepTimeSlots(): List<Int> =
        (1140..1435 step STEP_MINUTES).toList() + (0..180 step STEP_MINUTES).toList()

    /**
     * 15-minute increments covering the entire day (`00:00` through `23:45`).
     */
    fun buildQuarterHourSlots(): List<Int> = (0 until MINUTES_PER_DAY step 15).toList()

    /**
     * Returns [baseSlots] sorted ascending, ensuring [exactMinute] (clamped to `0..1439`)
     * is present even if it falls off a 15-minute boundary (e.g., `07:35` or `10:10`).
     */
    fun buildSlotsIncluding(
        exactMinute: Int,
        baseSlots: List<Int> = buildQuarterHourSlots()
    ): List<Int> {
        val clamped = exactMinute.coerceIn(0, MINUTES_PER_DAY - 1)
        return if (clamped in baseSlots) {
            baseSlots
        } else {
            (baseSlots + clamped).distinct().sorted()
        }
    }

    /**
     * Snaps [minuteOfDay] to the nearest 15-minute slot within `0..1425`.
     */
    fun snapToNearest15Minutes(minuteOfDay: Int): Int {
        val clamped = minuteOfDay.coerceIn(0, MINUTES_PER_DAY - 1)
        val rounded = ((clamped + 7) / 15) * 15
        return rounded.coerceIn(0, 1425)
    }

    /**
     * Formats a [LocalDate] as `dd/MM/yy`.
     */
    fun formatShortDate(date: LocalDate): String = date.format(ShortDateFormatter)

    /**
     * Formats a timed block window, e.g. `8:00–8:30`.
     */
    fun formatTimeWindow(startMinute: Int, durationMinutes: Int): String {
        val safeStart = startMinute.coerceIn(0, MINUTES_PER_DAY - 1)
        val safeEnd = (safeStart + durationMinutes.coerceAtLeast(1))
            .coerceAtMost(MINUTES_PER_DAY)
        val endLabel = if (safeEnd == MINUTES_PER_DAY) "24:00" else formatCompact24Hour(safeEnd)
        return "${formatCompact24Hour(safeStart)}–$endLabel"
    }
}
