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

    private val EVENT_COMPARATOR = compareBy<ExternalCalendarEvent>(
        { !it.isAllDay },
        { it.startMinuteOfDay ?: -1 },
        { it.durationMinutes },
        { it.title.lowercase(Locale.getDefault()) },
        { it.eventId }
    )

    fun mapRawInstancesToDayEvents(
        rawInstances: List<RawCalendarInstance>,
        targetDate: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ExternalCalendarEvent> =
        mapRawInstancesToDateRange(
            rawInstances = rawInstances,
            startDate = targetDate,
            endDate = targetDate,
            zoneId = zoneId
        )[targetDate].orEmpty()

    fun mapRawInstancesToDateRange(
        rawInstances: List<RawCalendarInstance>,
        startDate: LocalDate,
        endDate: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Map<LocalDate, List<ExternalCalendarEvent>> {
        if (rawInstances.isEmpty() || endDate.isBefore(startDate)) return emptyMap()

        val startEpochDay = startDate.toEpochDay()
        val endEpochDay = endDate.toEpochDay()
        val dayCount = (endEpochDay - startEpochDay + 1L).toInt()

        val dayBoundaryMillis = LongArray(dayCount + 1)
        for (i in 0..dayCount) {
            dayBoundaryMillis[i] = startDate.plusDays(i.toLong())
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli()
        }
        val rangeStartMillis = dayBoundaryMillis[0]
        val rangeEndMillis = dayBoundaryMillis[dayCount]

        val buckets = arrayOfNulls<ArrayList<ExternalCalendarEvent>>(dayCount)
        val seenKeys = HashSet<Pair<Long, Long>>(rawInstances.size)

        for (raw in rawInstances) {
            if (raw.status == CalendarContract.Events.STATUS_CANCELED) continue
            if (raw.selfAttendeeStatus == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue

            val dedupeKey = raw.eventId to raw.beginMillis
            if (!seenKeys.add(dedupeKey)) continue

            if (raw.allDay) {
                // CRITICAL: All-day events are stored in UTC midnight boundaries by CalendarContract.
                // Never convert them with the local zoneId or UTC+ timezones shift them into timed events.
                val eventStartDate = Instant.ofEpochMilli(raw.beginMillis)
                    .atZone(ZoneOffset.UTC)
                    .toLocalDate()
                val rawEndDate = Instant.ofEpochMilli(raw.endMillis)
                    .atZone(ZoneOffset.UTC)
                    .toLocalDate()
                val exclusiveEndDate = if (rawEndDate.isAfter(eventStartDate)) {
                    rawEndDate
                } else {
                    eventStartDate.plusDays(1)
                }

                val firstEpochDay = maxOf(startEpochDay, eventStartDate.toEpochDay())
                val lastEpochDay = minOf(endEpochDay, exclusiveEndDate.toEpochDay() - 1L)
                if (firstEpochDay > lastEpochDay) continue

                val cleanTitle = raw.title.trim().ifBlank { "(No title)" }
                val cleanColor = TaskValidator.sanitizeColorHex(raw.colorHex, DEFAULT_CALENDAR_COLOR_HEX)
                val cleanCalendarName = raw.calendarName.ifBlank { "Calendar" }
                val cleanLocation = raw.location.trim()
                val cleanDescription = raw.description.trim()

                var epochDay = firstEpochDay
                while (epochDay <= lastEpochDay) {
                    val dayIdx = (epochDay - startEpochDay).toInt()
                    val bucket = buckets[dayIdx] ?: ArrayList<ExternalCalendarEvent>().also {
                        buckets[dayIdx] = it
                    }
                    bucket.add(
                        ExternalCalendarEvent(
                            eventId = raw.eventId,
                            instanceId = raw.instanceId,
                            calendarId = raw.calendarId,
                            calendarName = cleanCalendarName,
                            title = cleanTitle,
                            colorHex = cleanColor,
                            dateEpochDay = epochDay,
                            startMinuteOfDay = null,
                            durationMinutes = TimeFormatting.MINUTES_PER_DAY,
                            isAllDay = true,
                            location = cleanLocation,
                            description = cleanDescription,
                            beginMillis = raw.beginMillis,
                            endMillis = raw.endMillis
                        )
                    )
                    epochDay++
                }
            } else {
                val effectiveEndMillis = if (raw.endMillis > raw.beginMillis) {
                    raw.endMillis
                } else {
                    raw.beginMillis + MILLIS_PER_MINUTE
                }

                if (effectiveEndMillis <= rangeStartMillis || raw.beginMillis >= rangeEndMillis) {
                    continue
                }

                val clampedStartMillis = maxOf(raw.beginMillis, rangeStartMillis)
                val clampedEndMillis = minOf(effectiveEndMillis, rangeEndMillis)
                val firstStartZdt = Instant.ofEpochMilli(clampedStartMillis).atZone(zoneId)
                val firstIdx = (firstStartZdt.toLocalDate().toEpochDay() - startEpochDay)
                    .toInt()
                    .coerceIn(0, dayCount - 1)
                val lastDate = Instant.ofEpochMilli(clampedEndMillis - 1L)
                    .atZone(zoneId)
                    .toLocalDate()
                val lastIdx = (lastDate.toEpochDay() - startEpochDay)
                    .toInt()
                    .coerceIn(firstIdx, dayCount - 1)

                val cleanTitle = raw.title.trim().ifBlank { "(No title)" }
                val cleanColor = TaskValidator.sanitizeColorHex(raw.colorHex, DEFAULT_CALENDAR_COLOR_HEX)
                val cleanCalendarName = raw.calendarName.ifBlank { "Calendar" }
                val cleanLocation = raw.location.trim()
                val cleanDescription = raw.description.trim()

                for (dayIdx in firstIdx..lastIdx) {
                    val dayStartMillis = dayBoundaryMillis[dayIdx]
                    val dayEndMillis = dayBoundaryMillis[dayIdx + 1]
                    if (effectiveEndMillis <= dayStartMillis || raw.beginMillis >= dayEndMillis) {
                        continue
                    }

                    val clippedStartMillis = maxOf(raw.beginMillis, dayStartMillis)
                    val clippedEndMillis = minOf(effectiveEndMillis, dayEndMillis)

                    val startMinute = if (clippedStartMillis <= dayStartMillis) {
                        0
                    } else if (dayIdx == firstIdx) {
                        (firstStartZdt.hour * 60 + firstStartZdt.minute)
                            .coerceIn(0, TimeFormatting.MINUTES_PER_DAY - 1)
                    } else {
                        val startZdt = Instant.ofEpochMilli(clippedStartMillis).atZone(zoneId)
                        (startZdt.hour * 60 + startZdt.minute)
                            .coerceIn(0, TimeFormatting.MINUTES_PER_DAY - 1)
                    }

                    val maxDurationForDay = (TimeFormatting.MINUTES_PER_DAY - startMinute).coerceAtLeast(1)
                    val rawDurationMinutes = ((clippedEndMillis - clippedStartMillis) / MILLIS_PER_MINUTE).toInt()
                    val durationMinutes = rawDurationMinutes.coerceIn(1, maxDurationForDay)

                    val bucket = buckets[dayIdx] ?: ArrayList<ExternalCalendarEvent>().also {
                        buckets[dayIdx] = it
                    }
                    bucket.add(
                        ExternalCalendarEvent(
                            eventId = raw.eventId,
                            instanceId = raw.instanceId,
                            calendarId = raw.calendarId,
                            calendarName = cleanCalendarName,
                            title = cleanTitle,
                            colorHex = cleanColor,
                            dateEpochDay = startEpochDay + dayIdx,
                            startMinuteOfDay = startMinute,
                            durationMinutes = durationMinutes,
                            isAllDay = false,
                            location = cleanLocation,
                            description = cleanDescription,
                            beginMillis = raw.beginMillis,
                            endMillis = raw.endMillis
                        )
                    )
                }
            }
        }

        val byDate = LinkedHashMap<LocalDate, List<ExternalCalendarEvent>>(dayCount)
        for (dayIdx in 0 until dayCount) {
            val bucket = buckets[dayIdx] ?: continue
            if (bucket.isNotEmpty()) {
                bucket.sortWith(EVENT_COMPARATOR)
                byDate[startDate.plusDays(dayIdx.toLong())] = bucket
            }
        }
        return byDate
    }
}
