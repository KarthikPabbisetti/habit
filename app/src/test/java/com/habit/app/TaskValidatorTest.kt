package com.habit.app

import com.habit.app.data.db.TaskEntity
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.TaskScheduleMode
import com.habit.app.domain.TaskValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TaskValidatorTest {

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInboxTaskWithStartMinute() {
        TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Invalid Inbox",
                dateEpochDay = null,
                startMinuteOfDay = 540,
                createdAtMillis = 1L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRecurringInboxTask() {
        TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Recurring Inbox",
                dateEpochDay = null,
                startMinuteOfDay = null,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "series-1",
                createdAtMillis = 1L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRecurringTaskWithNullSeriesId() {
        TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Missing Series ID",
                dateEpochDay = 20441L,
                startMinuteOfDay = 540,
                recurrenceRule = RecurrenceEngine.RULE_WEEKLY,
                recurrenceSeriesId = null,
                createdAtMillis = 1L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRecurringTaskWithBlankSeriesId() {
        TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Blank Series ID",
                dateEpochDay = 20441L,
                startMinuteOfDay = 540,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "   ",
                createdAtMillis = 1L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeStartMinute() {
        TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Negative Start",
                dateEpochDay = 20441L,
                startMinuteOfDay = -1,
                createdAtMillis = 1L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsStartMinuteAbove1439() {
        TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Overflow Start",
                dateEpochDay = 20441L,
                startMinuteOfDay = 1440,
                createdAtMillis = 1L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnknownRecurrenceRule() {
        TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Unknown Rule",
                dateEpochDay = 20441L,
                startMinuteOfDay = 540,
                recurrenceRule = "YEARLY",
                recurrenceSeriesId = "series-x",
                createdAtMillis = 1L
            )
        )
    }

    @Test
    fun clampsDurationMinutesTo1Through1440() {
        val zero = TaskValidator.validateAndNormalize(
            TaskEntity(title = "Zero", durationMinutes = 0, createdAtMillis = 1L)
        )
        val negative = TaskValidator.validateAndNormalize(
            TaskEntity(title = "Neg", durationMinutes = -45, createdAtMillis = 1L)
        )
        val tooLong = TaskValidator.validateAndNormalize(
            TaskEntity(title = "Too Long", durationMinutes = 3000, createdAtMillis = 1L)
        )
        val exactMax = TaskValidator.validateAndNormalize(
            TaskEntity(title = "Max", durationMinutes = 1440, createdAtMillis = 1L)
        )

        assertEquals(1, zero.durationMinutes)
        assertEquals(1, negative.durationMinutes)
        assertEquals(1440, tooLong.durationMinutes)
        assertEquals(1440, exactMax.durationMinutes)
    }

    @Test
    fun sanitizeColorHexNormalizesValidAndFallsBackOnMalformed() {
        assertEquals("#1A8B64", TaskValidator.sanitizeColorHex("#1a8b64"))
        assertEquals("#2E5278", TaskValidator.sanitizeColorHex("2e5278"))
        assertEquals("#FF112233", TaskValidator.sanitizeColorHex("#ff112233"))
        assertEquals(TaskValidator.DEFAULT_COLOR_HEX, TaskValidator.sanitizeColorHex(""))
        assertEquals(TaskValidator.DEFAULT_COLOR_HEX, TaskValidator.sanitizeColorHex("not-a-color"))
        assertEquals(TaskValidator.DEFAULT_COLOR_HEX, TaskValidator.sanitizeColorHex("#12345"))
        assertEquals(TaskValidator.DEFAULT_COLOR_HEX, TaskValidator.sanitizeColorHex("#GGGGGG"))

        val sanitizedTask = TaskValidator.validateAndNormalize(
            TaskEntity(title = "Bad Color", colorHex = "rgb(1,2,3)", createdAtMillis = 1L)
        )
        assertEquals(TaskValidator.DEFAULT_COLOR_HEX, sanitizedTask.colorHex)
    }

    @Test
    fun detectsDuplicateSeriesDateOccurrences() {
        val tasks = listOf(
            TaskEntity(
                id = 1L,
                title = "A",
                dateEpochDay = 20441L,
                startMinuteOfDay = 540,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "s-1",
                createdAtMillis = 1L
            ),
            TaskEntity(
                id = 2L,
                title = "B",
                dateEpochDay = 20441L,
                startMinuteOfDay = 600,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "s-1",
                createdAtMillis = 2L
            ),
            TaskEntity(
                id = 3L,
                title = "C",
                dateEpochDay = 20442L,
                startMinuteOfDay = 540,
                recurrenceRule = RecurrenceEngine.RULE_DAILY,
                recurrenceSeriesId = "s-1",
                createdAtMillis = 3L
            )
        )

        val dupes = TaskValidator.findDuplicateSeriesKeys(tasks)
        assertEquals(setOf("s-1" to 20441L), dupes)
    }

    @Test
    fun normalizeForModeClearsIncompatibleFieldsAtomically() {
        val recurringTimed = TaskEntity(
            id = 5L,
            title = "Study",
            dateEpochDay = 20441L,
            startMinuteOfDay = 600,
            durationMinutes = 60,
            recurrenceRule = RecurrenceEngine.RULE_DAILY,
            recurrenceSeriesId = "series-5",
            createdAtMillis = 1L
        )

        val asInbox = TaskValidator.normalizeForMode(recurringTimed, TaskScheduleMode.INBOX)
        assertNull(asInbox.dateEpochDay)
        assertNull(asInbox.startMinuteOfDay)
        assertEquals(RecurrenceEngine.RULE_ONCE, asInbox.recurrenceRule)
        assertNull(asInbox.recurrenceSeriesId)

        val asAllDay = TaskValidator.normalizeForMode(
            recurringTimed,
            TaskScheduleMode.ALL_DAY,
            dateEpochDay = 20442L
        )
        assertEquals(20442L, asAllDay.dateEpochDay)
        assertNull(asAllDay.startMinuteOfDay)
        assertEquals(RecurrenceEngine.RULE_DAILY, asAllDay.recurrenceRule)
        assertEquals("series-5", asAllDay.recurrenceSeriesId)

        val backToTimed = TaskValidator.normalizeForMode(
            asAllDay,
            TaskScheduleMode.TIMED,
            dateEpochDay = 20443L,
            startMinuteOfDay = 480
        )
        assertEquals(20443L, backToTimed.dateEpochDay)
        assertEquals(480, backToTimed.startMinuteOfDay)
        assertTrue(RecurrenceEngine.isRecurring(backToTimed.recurrenceRule))
    }

    @Test
    fun acceptsMinAndMaxSupportedEpochDayBounds() {
        assertEquals(LocalDate.of(1970, 1, 1), LocalDate.ofEpochDay(TaskValidator.MIN_EPOCH_DAY))
        assertEquals(LocalDate.of(2999, 12, 31), LocalDate.ofEpochDay(TaskValidator.MAX_EPOCH_DAY))

        val minTask = TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Min Date",
                dateEpochDay = TaskValidator.MIN_EPOCH_DAY,
                startMinuteOfDay = 480,
                createdAtMillis = 1L
            )
        )
        val maxTask = TaskValidator.validateAndNormalize(
            TaskEntity(
                title = "Max Date",
                dateEpochDay = TaskValidator.MAX_EPOCH_DAY,
                startMinuteOfDay = 480,
                createdAtMillis = 2L
            )
        )
        assertEquals(TaskValidator.MIN_EPOCH_DAY, minTask.dateEpochDay)
        assertEquals(TaskValidator.MAX_EPOCH_DAY, maxTask.dateEpochDay)
    }

    @Test
    fun rejectsOutOfRangeDateEpochDays() {
        val invalidEpochDays = listOf(
            Long.MIN_VALUE,
            TaskValidator.MIN_EPOCH_DAY - 1L,
            TaskValidator.MAX_EPOCH_DAY + 1L,
            400_000_000_000L,
            LocalDate.MAX.toEpochDay()
        )
        for (badDay in invalidEpochDays) {
            val result = runCatching {
                TaskValidator.validateAndNormalize(
                    TaskEntity(
                        title = "Bad Date",
                        dateEpochDay = badDay,
                        startMinuteOfDay = 540,
                        createdAtMillis = 1L
                    )
                )
            }
            assertTrue(
                "Expected IllegalArgumentException for dateEpochDay=$badDay",
                result.exceptionOrNull() is IllegalArgumentException
            )
        }
    }
}
