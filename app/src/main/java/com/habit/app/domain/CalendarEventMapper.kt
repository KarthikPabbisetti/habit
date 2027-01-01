package com.habit.app.domain

import android.provider.CalendarContract
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

data class ExternalCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val colorHex: String,
    val isVisible: Boolean
)

data class ExternalCalendarEvent(
    val eventId: Long,
    val instanceId: Long,
    val calendarId: Long,
    val calendarName: String,
    val title: String,
    val colorHex: String,
    val dateEpochDay: Long,
    val startMinuteOfDay: Int?,
    val durationMinutes: Int,
    val isAllDay: Boolean,
    val location: String,
    val description: String,
    val beginMillis: Long,
    val endMillis: Long
)

data class RawCalendarInstance(
    val eventId: Long,
    val instanceId: Long,
    val calendarId: Long,
    val calendarName: String,
    val title: String,
    val colorHex: String,
    val beginMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    val location: String = "",
    val description: String = "",
    val status: Int = CalendarContract.Events.STATUS_CONFIRMED,
    val selfAttendeeStatus: Int = CalendarContract.Attendees.ATTENDEE_STATUS_NONE
)

/**
 * Pure mapper converting raw `CalendarContract.Instances` rows into day-scoped
 * [ExternalCalendarEvent] overlays with UTC-accurate all-day handling.
 */
object CalendarEventMapper {
    const val DEFAULT_CALENDAR_COLOR_HEX = "#6685A4"
    private const val MILLIS_PER_MINUTE = 60_000L

    fun formatColorHex(colorInt: Int?): String {
        if (colorInt == null || colorInt == 0) return DEFAULT_CALENDAR_COLOR_HEX
        return String.format(Locale.US, "#%06X", colorInt and 0xFFFFFF)
    }

    fun mapRawInstancesToDayEvents(
        rawInstances: List<RawCalendarInstance>,
        targetDate: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ExternalCalendarEvent> {
        if (rawInstances.isEmpty()) return emptyList()

        val targetEpochDay = targetDate.toEpochDay()
        val dayStartMillis = targetDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMillis = targetDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        val seenKeys = HashSet<Pair<Long, Long>>()
        val mapped = ArrayList<ExternalCalendarEvent>()

        for (raw in rawInstances) {
            if (raw.status == CalendarContract.Events.STATUS_CANCELED) continue
            if (raw.selfAttendeeStatus == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue

            val dedupeKey = raw.eventId to raw.beginMillis
            if (!seenKeys.add(dedupeKey)) continue

            val cleanTitle = raw.title.trim().ifBlank { "(No title)" }
            val cleanColor = TaskValidator.sanitizeColorHex(raw.colorHex, DEFAULT_CALENDAR_COLOR_HEX)

            if (raw.allDay) {
                // CRITICAL: All-day events are stored in UTC midnight boundaries by CalendarContract.
                // Never convert them with the local zoneId or UTC+ timezones shift them into timed events.
                val startDate = Instant.ofEpochMilli(raw.beginMillis)
                    .atZone(ZoneOffset.UTC)
                    .toLocalDate()
                val rawEndDate = Instant.ofEpochMilli(raw.endMillis)
                    .atZone(ZoneOffset.UTC)
                    .toLocalDate()
                val exclusiveEndDate = if (rawEndDate.isAfter(startDate)) {
                    rawEndDate
                } else {
                    startDate.plusDays(1)
                }

                if (!targetDate.isBefore(startDate) && targetDate.isBefore(exclusiveEndDate)) {
                    mapped.add(
                        ExternalCalendarEvent(
                            eventId = raw.eventId,
                            instanceId = raw.instanceId,
                            calendarId = raw.calendarId,
                            calendarName = raw.calendarName.ifBlank { "Calendar" },
                            title = cleanTitle,
                            colorHex = cleanColor,
                            dateEpochDay = targetEpochDay,
                            startMinuteOfDay = null,
                            durationMinutes = TimeFormatting.MINUTES_PER_DAY,
                            isAllDay = true,
                            location = raw.location.trim(),
                            description = raw.description.trim(),
                            beginMillis = raw.beginMillis,
                            endMillis = raw.endMillis
                        )
                    )
                }
            } else {
                val effectiveEndMillis = if (raw.endMillis > raw.beginMillis) {
                    raw.endMillis
                } else {
                    raw.beginMillis + MILLIS_PER_MINUTE
                }

                if (effectiveEndMillis <= dayStartMillis || raw.beginMillis >= dayEndMillis) {
                    continue
                }

                val clippedStartMillis = maxOf(raw.beginMillis, dayStartMillis)
                val clippedEndMillis = minOf(effectiveEndMillis, dayEndMillis)

                val startMinute = if (clippedStartMillis <= dayStartMillis) {
                    0
                } else {
                    val startZdt = Instant.ofEpochMilli(clippedStartMillis).atZone(zoneId)
                    (startZdt.hour * 60 + startZdt.minute)
                        .coerceIn(0, TimeFormatting.MINUTES_PER_DAY - 1)
                }

                val maxDurationForDay = (TimeFormatting.MINUTES_PER_DAY - startMinute).coerceAtLeast(1)
                val rawDurationMinutes = ((clippedEndMillis - clippedStartMillis) / MILLIS_PER_MINUTE).toInt()
                val durationMinutes = rawDurationMinutes.coerceIn(1, maxDurationForDay)

                mapped.add(
                    ExternalCalendarEvent(
                        eventId = raw.eventId,
                        instanceId = raw.instanceId,
                        calendarId = raw.calendarId,
                        calendarName = raw.calendarName.ifBlank { "Calendar" },
                        title = cleanTitle,
                        colorHex = cleanColor,
                        dateEpochDay = targetEpochDay,
                        startMinuteOfDay = startMinute,
                        durationMinutes = durationMinutes,
                        isAllDay = false,
                        location = raw.location.trim(),
                        description = raw.description.trim(),
                        beginMillis = raw.beginMillis,
                        endMillis = raw.endMillis
                    )
                )
            }
        }

        return mapped.sortedWith(
            compareBy<ExternalCalendarEvent>(
                { !it.isAllDay },
                { it.startMinuteOfDay ?: -1 },
                { it.durationMinutes },
                { it.title.lowercase(Locale.getDefault()) },
                { it.eventId }
            )
        )
    }
}
