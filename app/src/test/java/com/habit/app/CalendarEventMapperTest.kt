package com.habit.app

import android.provider.CalendarContract
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.CalendarEventMapper
import com.habit.app.domain.ExternalCalendarEvent
import com.habit.app.domain.RawCalendarInstance
import com.habit.app.domain.TimelineBuilder
import com.habit.app.domain.TimelineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class CalendarEventMapperTest {

    private val jan1 = LocalDate.of(2027, 1, 1)
    private val dec31 = LocalDate.of(2026, 12, 31)
    private val jan2 = LocalDate.of(2027, 1, 2)
    private val jan3 = LocalDate.of(2027, 1, 3)

    private fun utcMillis(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun localMillis(date: LocalDate, hour: Int, minute: Int, zoneId: ZoneId): Long =
        date.atTime(hour, minute).atZone(zoneId).toInstant().toEpochMilli()

    private fun task(
        id: Long,
        title: String,
        date: LocalDate,
        startMinute: Int,
        durationMinutes: Int
    ): TaskWithDetails = TaskWithDetails(
        task = TaskEntity(
            id = id,
            title = title,
            dateEpochDay = date.toEpochDay(),
            startMinuteOfDay = startMinute,
            durationMinutes = durationMinutes,
            createdAtMillis = id * 100L
        ),
        subtasks = emptyList(),
        alerts = emptyList()
    )

    @Test
    fun allDayEventStaysAllDayStrictlyOnUtcDateAcrossPositiveAndNegativeTimezones() {
        val raw = listOf(
            RawCalendarInstance(
                eventId = 10L,
                instanceId = 100L,
                calendarId = 1L,
                calendarName = "Holidays",
                title = "New Year's Day",
                colorHex = "#1A8B64",
                beginMillis = utcMillis(jan1),
                endMillis = utcMillis(jan2),
                allDay = true
            )
        )

        val zones = listOf(
            ZoneId.of("Asia/Kolkata"),     // +05:30
            ZoneId.of("America/New_York"), // -05:00
            ZoneOffset.UTC
        )

        for (zone in zones) {
            assertTrue(
                "Must not leak to 2026-12-31 in $zone",
                CalendarEventMapper.mapRawInstancesToDayEvents(raw, dec31, zone).isEmpty()
            )
            assertTrue(
                "Must not leak to 2027-01-02 in $zone",
                CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan2, zone).isEmpty()
            )

            val jan1Events = CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan1, zone)
            assertEquals("Expected 1 event on 2027-01-01 in $zone", 1, jan1Events.size)
            val mapped = jan1Events.single()
            assertTrue(mapped.isAllDay)
            assertNull("All-day event must have null startMinuteOfDay in $zone", mapped.startMinuteOfDay)
            assertEquals(jan1.toEpochDay(), mapped.dateEpochDay)
            assertEquals("New Year's Day", mapped.title)
        }
    }

    @Test
    fun multiDayAllDayEventEmitsOnEachInclusiveDayOnly() {
        val raw = listOf(
            RawCalendarInstance(
                eventId = 11L,
                instanceId = 101L,
                calendarId = 1L,
                calendarName = "Travel",
                title = "Conference",
                colorHex = "#6685A4",
                beginMillis = utcMillis(jan1),
                endMillis = utcMillis(jan3), // exclusive: covers Jan 1 and Jan 2
                allDay = true
            )
        )
        val kolkata = ZoneId.of("Asia/Kolkata")

        assertTrue(CalendarEventMapper.mapRawInstancesToDayEvents(raw, dec31, kolkata).isEmpty())
        assertEquals(1, CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan1, kolkata).size)
        assertEquals(1, CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan2, kolkata).size)
        assertTrue(CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan3, kolkata).isEmpty())
    }

    @Test
    fun timedMultiDayEventClipsAccuratelyToEachDayBounds() {
        val zone = ZoneId.of("Asia/Kolkata")
        val raw = listOf(
            RawCalendarInstance(
                eventId = 20L,
                instanceId = 200L,
                calendarId = 2L,
                calendarName = "Work",
                title = "On-Call Shift",
                colorHex = "#2E5278",
                beginMillis = localMillis(jan1, 22, 0, zone),  // 2027-01-01 22:00
                endMillis = localMillis(jan3, 3, 30, zone),    // 2027-01-03 03:30
                allDay = false,
                location = "Remote"
            )
        )

        assertTrue(CalendarEventMapper.mapRawInstancesToDayEvents(raw, dec31, zone).isEmpty())

        val day1 = CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan1, zone).single()
        assertFalse(day1.isAllDay)
        assertEquals(1320, day1.startMinuteOfDay) // 22:00
        assertEquals(120, day1.durationMinutes)   // 22:00 -> 24:00

        val day2 = CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan2, zone).single()
        assertEquals(0, day2.startMinuteOfDay)    // 00:00
        assertEquals(1440, day2.durationMinutes)  // 00:00 -> 24:00

        val day3 = CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan3, zone).single()
        assertEquals(0, day3.startMinuteOfDay)    // 00:00
        assertEquals(210, day3.durationMinutes)   // 00:00 -> 03:30

        assertTrue(CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan3.plusDays(1), zone).isEmpty())
    }

    @Test
    fun canceledAndDeclinedEventsAreExcludedAndDuplicatesAreCollapsed() {
        val zone = ZoneOffset.UTC
        val begin = Instant.parse("2027-01-01T10:00:00Z").toEpochMilli()
        val end = Instant.parse("2027-01-01T11:00:00Z").toEpochMilli()

        val raw = listOf(
            RawCalendarInstance(
                eventId = 1L,
                instanceId = 10L,
                calendarId = 1L,
                calendarName = "Work",
                title = "Canceled Sync",
                colorHex = "#6685A4",
                beginMillis = begin,
                endMillis = end,
                allDay = false,
                status = CalendarContract.Events.STATUS_CANCELED
            ),
            RawCalendarInstance(
                eventId = 2L,
                instanceId = 20L,
                calendarId = 1L,
                calendarName = "Work",
                title = "Declined Meeting",
                colorHex = "#6685A4",
                beginMillis = begin,
                endMillis = end,
                allDay = false,
                selfAttendeeStatus = CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
            ),
            RawCalendarInstance(
                eventId = 3L,
                instanceId = 30L,
                calendarId = 1L,
                calendarName = "Work",
                title = "Accepted Standup",
                colorHex = "#1A8B64",
                beginMillis = begin,
                endMillis = end,
                allDay = false,
                status = CalendarContract.Events.STATUS_CONFIRMED,
                selfAttendeeStatus = CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED
            ),
            RawCalendarInstance(
                eventId = 3L,
                instanceId = 31L,
                calendarId = 1L,
                calendarName = "Work",
                title = "Accepted Standup (Duplicate)",
                colorHex = "#1A8B64",
                beginMillis = begin,
                endMillis = end,
                allDay = false
            )
        )

        val mapped = CalendarEventMapper.mapRawInstancesToDayEvents(raw, jan1, zone)
        assertEquals(1, mapped.size)
        assertEquals(3L, mapped.single().eventId)
        assertEquals("Accepted Standup", mapped.single().title)
    }

    @Test
    fun timelineBuilderMergesCalendarEventsChronologicallyAndCountsThemInGaps() {
        val tasks = listOf(
            task(id = 1L, title = "Morning Plan", date = jan1, startMinute = 540, durationMinutes = 30), // 09:00-09:30
            task(id = 2L, title = "Lunch", date = jan1, startMinute = 720, durationMinutes = 60)         // 12:00-13:00
        )

        val calendarEvents = listOf(
            ExternalCalendarEvent(
                eventId = 50L,
                instanceId = 500L,
                calendarId = 2L,
                calendarName = "Google",
                title = "Design Review",
                colorHex = "#6685A4",
                dateEpochDay = jan1.toEpochDay(),
                startMinuteOfDay = 600, // 10:00-11:00
                durationMinutes = 60,
                isAllDay = false,
                location = "Room A",
                description = "",
                beginMillis = utcMillis(jan1) + 600 * 60_000L,
                endMillis = utcMillis(jan1) + 660 * 60_000L
            ),
            ExternalCalendarEvent(
                eventId = 51L,
                instanceId = 501L,
                calendarId = 2L,
                calendarName = "Google",
                title = "All-Day Holiday",
                colorHex = "#1A8B64",
                dateEpochDay = jan1.toEpochDay(),
                startMinuteOfDay = null,
                durationMinutes = 1440,
                isAllDay = true,
                location = "",
                description = "",
                beginMillis = utcMillis(jan1),
                endMillis = utcMillis(jan2)
            )
        )

        val items = TimelineBuilder.build(
            selectedDate = jan1,
            tasks = tasks,
            currentMinuteOfDay = 500,
            today = jan1,
            externalEvents = calendarEvents
        )

        // Expected: Morning Plan (09:00-09:30), Gap (09:30-10:00, 30m), Design Review (10:00-11:00),
        //           Gap (11:00-12:00, 60m), Lunch (12:00-13:00). All-day excluded from timed rows.
        assertEquals(5, items.size)
        assertTrue(items[0] is TimelineItem.TaskItem)
        val gap1 = items[1] as TimelineItem.FreeGapItem
        assertEquals(570, gap1.startMinute)
        assertEquals(600, gap1.endMinute)
        assertEquals(30, gap1.durationMinutes)

        val calItem = items[2] as TimelineItem.CalendarEventItem
        assertEquals("Design Review", calItem.event.title)
        assertEquals(600, calItem.startMinute)
        assertEquals(660, calItem.endMinute)
        assertTrue(calItem.isUpcoming)

        val gap2 = items[3] as TimelineItem.FreeGapItem
        assertEquals(660, gap2.startMinute)
        assertEquals(720, gap2.endMinute)
        assertEquals(60, gap2.durationMinutes)

        assertTrue(items[4] is TimelineItem.TaskItem)

        // findNextOpenSlot should not schedule over the 10:00-11:00 calendar meeting
        val nextSlot = TimelineBuilder.findNextOpenSlot(
            selectedDate = jan1,
            tasks = tasks,
            currentMinuteOfDay = 590, // 09:50
            desiredDurationMinutes = 30,
            today = jan1,
            externalEvents = calendarEvents
        )
        assertEquals(660, nextSlot) // 11:00
    }

    @Test
    fun timelineBuilderHandlesTaskAndCalendarOverlapWithoutNegativeGaps() {
        val tasks = listOf(
            task(id = 1L, title = "Focus Block", date = jan1, startMinute = 600, durationMinutes = 90) // 10:00-11:30
        )
        val events = listOf(
            ExternalCalendarEvent(
                eventId = 60L,
                instanceId = 600L,
                calendarId = 1L,
                calendarName = "Work",
                title = "Standup",
                colorHex = "#6685A4",
                dateEpochDay = jan1.toEpochDay(),
                startMinuteOfDay = 630, // 10:30-11:00 inside Focus Block
                durationMinutes = 30,
                isAllDay = false,
                location = "",
                description = "",
                beginMillis = utcMillis(jan1) + 630 * 60_000L,
                endMillis = utcMillis(jan1) + 660 * 60_000L
            ),
            ExternalCalendarEvent(
                eventId = 61L,
                instanceId = 601L,
                calendarId = 1L,
                calendarName = "Work",
                title = "After Lunch",
                colorHex = "#1A8B64",
                dateEpochDay = jan1.toEpochDay(),
                startMinuteOfDay = 750, // 12:30-13:00 (60m after 11:30)
                durationMinutes = 30,
                isAllDay = false,
                location = "",
                description = "",
                beginMillis = utcMillis(jan1) + 750 * 60_000L,
                endMillis = utcMillis(jan1) + 780 * 60_000L
            )
        )

        val items = TimelineBuilder.build(
            selectedDate = jan1,
            tasks = tasks,
            currentMinuteOfDay = 500,
            today = jan1,
            externalEvents = events
        )

        assertEquals(4, items.size)
        val taskItem = items[0] as TimelineItem.TaskItem
        val overlapCal = items[1] as TimelineItem.CalendarEventItem
        assertEquals(taskItem.overlapGroupId, overlapCal.overlapGroupId)
        assertEquals(2, taskItem.overlapGroupSize)
        assertEquals(2, overlapCal.overlapGroupSize)

        val gap = items[2] as TimelineItem.FreeGapItem
        assertEquals(690, gap.startMinute) // 11:30
        assertEquals(750, gap.endMinute)   // 12:30
        assertEquals(60, gap.durationMinutes)
        assertTrue(gap.durationMinutes > 0)
    }

    @Test
    fun parseCalendarIdsCsvHandlesBlankInvalidNegativeAndDuplicatesSafely() {
        assertEquals(emptySet<Long>(), UserPreferences.parseCalendarIdsCsv(""))
        assertEquals(emptySet<Long>(), UserPreferences.parseCalendarIdsCsv("  , abc , -1 "))
        assertEquals(setOf(1L, 5L, 42L), UserPreferences.parseCalendarIdsCsv(" 5, 1, bad, -3, 5, 42, "))
        assertEquals("1,5,42", UserPreferences.formatCalendarIdsCsv(setOf(42L, 1L, 5L, -2L)))
    }
}
