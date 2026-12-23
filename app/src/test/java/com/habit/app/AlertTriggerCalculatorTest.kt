package com.habit.app

import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.AlertTriggerCalculator
import com.habit.app.domain.OemBatteryProfile
import com.habit.app.domain.ReminderHealthAdvisor
import com.habit.app.domain.ReminderHealthStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class AlertTriggerCalculatorTest {

    private val zone: ZoneOffset = ZoneOffset.UTC
    private val today: LocalDate = LocalDate.of(2026, 12, 19)
    private val tomorrow: LocalDate = today.plusDays(1)

    private fun epochMillis(date: LocalDate, hour: Int, minute: Int): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun calculatesExactStartEndAndBeforeStartTimestamps() {
        val startAlert = TaskAlertEntity(taskId = 1L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0)
        val endAlert = TaskAlertEntity(taskId = 1L, triggerType = AlertFormatting.TRIGGER_AT_END, offsetMinutes = 0)
        val beforeAlert = TaskAlertEntity(taskId = 1L, triggerType = AlertFormatting.TRIGGER_BEFORE_START, offsetMinutes = 15)

        val startMillis = AlertTriggerCalculator.calculateTaskAlertTriggerMillis(
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = 600, // 10:00
            durationMinutes = 45,
            alert = startAlert,
            zoneId = zone
        )
        val endMillis = AlertTriggerCalculator.calculateTaskAlertTriggerMillis(
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = 600,
            durationMinutes = 45,
            alert = endAlert,
            zoneId = zone
        )
        val beforeMillis = AlertTriggerCalculator.calculateTaskAlertTriggerMillis(
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = 600,
            durationMinutes = 45,
            alert = beforeAlert,
            zoneId = zone
        )

        assertEquals(epochMillis(today, 10, 0), startMillis)
        assertEquals(epochMillis(today, 10, 45), endMillis)
        assertEquals(epochMillis(today, 9, 45), beforeMillis)
    }

    @Test
    fun planAlarmsSkipsPastCompletedInboxAndOutOfWindowTasks() {
        val nowMillis = epochMillis(today, 9, 50) // 09:50 UTC

        val activeTask = TaskWithDetails(
            task = TaskEntity(
                id = 10L,
                title = "Deep Work",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 600, // 10:00
                durationMinutes = 60,
                isCompleted = false,
                createdAtMillis = 1L
            ),
            subtasks = emptyList(),
            alerts = listOf(
                // 09:45 -> strictly in the past relative to 09:50 (skipped)
                TaskAlertEntity(taskId = 10L, triggerType = AlertFormatting.TRIGGER_BEFORE_START, offsetMinutes = 15),
                // 10:00 -> upcoming (scheduled)
                TaskAlertEntity(taskId = 10L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0),
                // 11:00 -> upcoming (scheduled)
                TaskAlertEntity(taskId = 10L, triggerType = AlertFormatting.TRIGGER_AT_END, offsetMinutes = 0, useAlarmSound = true)
            )
        )
        val completedTask = TaskWithDetails(
            task = TaskEntity(
                id = 11L,
                title = "Already Done",
                dateEpochDay = today.toEpochDay(),
                startMinuteOfDay = 720,
                durationMinutes = 30,
                isCompleted = true,
                createdAtMillis = 2L
            ),
            subtasks = emptyList(),
            alerts = listOf(TaskAlertEntity(taskId = 11L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0))
        )
        val inboxTask = TaskWithDetails(
            task = TaskEntity(
                id = 12L,
                title = "Unscheduled",
                dateEpochDay = null,
                startMinuteOfDay = null,
                durationMinutes = 30,
                createdAtMillis = 3L
            ),
            subtasks = emptyList(),
            alerts = listOf(TaskAlertEntity(taskId = 12L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0))
        )
        val dayAfterTomorrowTask = TaskWithDetails(
            task = TaskEntity(
                id = 13L,
                title = "Later",
                dateEpochDay = today.plusDays(2).toEpochDay(),
                startMinuteOfDay = 600,
                durationMinutes = 30,
                createdAtMillis = 4L
            ),
            subtasks = emptyList(),
            alerts = listOf(TaskAlertEntity(taskId = 13L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0))
        )

        val planned = AlertTriggerCalculator.planAlarms(
            tasks = listOf(activeTask, completedTask, inboxTask, dayAfterTomorrowTask),
            preferences = UserPreferences(allDayAlertEnabled = false),
            today = today,
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertEquals(2, planned.size)
        assertEquals("At start of task", planned[0].label)
        assertEquals(epochMillis(today, 10, 0), planned[0].triggerAtMillis)
        assertFalse(planned[0].useAlarmSound)

        assertEquals("At end of task", planned[1].label)
        assertEquals(epochMillis(today, 11, 0), planned[1].triggerAtMillis)
        assertTrue(planned[1].useAlarmSound)
    }

    @Test
    fun allDayAlertsPlanOnlyWhenEnabledAndOpenAllDayTasksExist() {
        val nowMillis = epochMillis(today, 8, 0) // 08:00 UTC

        val tasks = listOf(
            TaskWithDetails(
                task = TaskEntity(
                    id = 20L,
                    title = "Pay rent",
                    dateEpochDay = today.toEpochDay(),
                    startMinuteOfDay = null,
                    isCompleted = false,
                    createdAtMillis = 1L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            ),
            TaskWithDetails(
                task = TaskEntity(
                    id = 21L,
                    title = "Task A",
                    dateEpochDay = tomorrow.toEpochDay(),
                    startMinuteOfDay = null,
                    isCompleted = false,
                    createdAtMillis = 2L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            ),
            TaskWithDetails(
                task = TaskEntity(
                    id = 22L,
                    title = "Task B",
                    dateEpochDay = tomorrow.toEpochDay(),
                    startMinuteOfDay = null,
                    isCompleted = false,
                    createdAtMillis = 3L
                ),
                subtasks = emptyList(),
                alerts = emptyList()
            )
        )

        val enabled = AlertTriggerCalculator.planAlarms(
            tasks = tasks,
            preferences = UserPreferences(
                allDayAlertEnabled = true,
                allDayAlertMinuteOfDay = 540 // 09:00
            ),
            today = today,
            nowMillis = nowMillis,
            zoneId = zone
        )
        assertEquals(2, enabled.size)
        assertEquals("Pay rent", enabled[0].taskTitle)
        assertEquals(AlertTriggerCalculator.ALL_DAY_ALERT_LABEL, enabled[0].label)
        assertEquals(epochMillis(today, 9, 0), enabled[0].triggerAtMillis)
        assertTrue(enabled[0].isAllDaySummary)

        assertEquals("2 All-Day tasks", enabled[1].taskTitle)
        assertEquals(epochMillis(tomorrow, 9, 0), enabled[1].triggerAtMillis)
        assertNotEquals(enabled[0].requestCode, enabled[1].requestCode)
        assertNotEquals(AlertTriggerCalculator.TEST_NOTIFICATION_ID, enabled[0].requestCode)

        val disabled = AlertTriggerCalculator.planAlarms(
            tasks = tasks,
            preferences = UserPreferences(allDayAlertEnabled = false),
            today = today,
            nowMillis = nowMillis,
            zoneId = zone
        )
        assertTrue(disabled.isEmpty())
    }

    @Test
    fun rolling48HourWindowIncludesTodayPlus2AndOvernightEndButExcludesBeyond48h() {
        val nowMillis = epochMillis(today, 9, 0) // 2026-12-19 09:00 UTC
        // Rolling window end = 2026-12-21 09:00 UTC

        // Yesterday overnight task: starts 23:00 (1380), lasts 120m -> AT_END is today 01:00 (past),
        // let's make duration 660m (11h) -> AT_END is today 10:00 (inside 48h window!)
        val overnightFromYesterday = TaskWithDetails(
            task = TaskEntity(
                id = 30L,
                title = "Overnight Shift",
                dateEpochDay = today.minusDays(1).toEpochDay(),
                startMinuteOfDay = 1380,
                durationMinutes = 660,
                createdAtMillis = 1L
            ),
            subtasks = emptyList(),
            alerts = listOf(
                TaskAlertEntity(taskId = 30L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0),
                TaskAlertEntity(taskId = 30L, triggerType = AlertFormatting.TRIGGER_AT_END, offsetMinutes = 0)
            )
        )
        // Day+2 task at 08:59 (47h 59m ahead -> INCLUDED)
        val inside48h = TaskWithDetails(
            task = TaskEntity(
                id = 31L,
                title = "Inside Window",
                dateEpochDay = today.plusDays(2).toEpochDay(),
                startMinuteOfDay = 539, // 08:59
                durationMinutes = 30,
                createdAtMillis = 2L
            ),
            subtasks = emptyList(),
            alerts = listOf(
                TaskAlertEntity(taskId = 31L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0)
            )
        )
        // Day+2 task at 09:01 (48h 01m ahead -> EXCLUDED)
        val outside48h = TaskWithDetails(
            task = TaskEntity(
                id = 32L,
                title = "Outside Window",
                dateEpochDay = today.plusDays(2).toEpochDay(),
                startMinuteOfDay = 541, // 09:01
                durationMinutes = 30,
                createdAtMillis = 3L
            ),
            subtasks = emptyList(),
            alerts = listOf(
                TaskAlertEntity(taskId = 32L, triggerType = AlertFormatting.TRIGGER_AT_START, offsetMinutes = 0)
            )
        )

        val planned = AlertTriggerCalculator.planAlarms(
            tasks = listOf(overnightFromYesterday, inside48h, outside48h),
            preferences = UserPreferences(allDayAlertEnabled = false),
            today = today,
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertEquals(listOf("Overnight Shift", "Inside Window"), planned.map { it.taskTitle })
        assertEquals(epochMillis(today, 10, 0), planned[0].triggerAtMillis)
        assertEquals(epochMillis(today.plusDays(2), 8, 59), planned[1].triggerAtMillis)
    }

    @Test
    fun snoozeSchedulesOneOffAlarmWithDisjointCollisionSafeRequestCode() {
        val nowMillis = epochMillis(today, 10, 0)
        val activeTask = TaskEntity(
            id = 40L,
            title = "Write essay",
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = 600,
            durationMinutes = 60,
            isCompleted = false,
            createdAtMillis = 555L
        )
        val snoozed = AlertTriggerCalculator.planSnoozeAlarm(
            task = activeTask,
            nowMillis = nowMillis,
            snoozeMinutes = 10,
            useAlarmSound = true
        )
        assertNotNull(snoozed)
        assertEquals(nowMillis + 10 * 60_000L, snoozed!!.triggerAtMillis)
        assertEquals("Snoozed (+10m)", snoozed.label)
        assertTrue(AlertTriggerCalculator.isSnoozeLog(snoozed.toLogEntity()))
        assertTrue(snoozed.useAlarmSound)
        assertEquals(today.toEpochDay(), snoozed.expectedDateEpochDay)
        assertEquals(555L, snoozed.expectedCreatedAtMillis)
        assertEquals(600, snoozed.expectedStartMinuteOfDay)

        // Verify strictly disjoint requestCode namespaces
        val taskAlertCode = AlertTriggerCalculator.computeTaskAlertRequestCode(40L, AlertFormatting.TRIGGER_AT_START, 0)
        val allDayCode = AlertTriggerCalculator.computeAllDayRequestCode(today.toEpochDay())
        val markDoneCode = AlertTriggerCalculator.computeMarkDoneActionRequestCode(snoozed.requestCode)
        val snoozeActionCode = AlertTriggerCalculator.computeSnoozeActionRequestCode(snoozed.requestCode)

        assertTrue(allDayCode in 10_000 until 90_000)
        assertTrue(taskAlertCode in 100_000 until 1_100_000_000)
        assertTrue(snoozed.requestCode in 1_100_000_000 until 1_600_000_000)
        assertTrue(markDoneCode in 1_600_000_000 until 1_800_000_000)
        assertTrue(snoozeActionCode in 1_800_000_000 until 2_000_000_000)

        // Completed or Inbox tasks cannot be snoozed
        assertNull(
            AlertTriggerCalculator.planSnoozeAlarm(
                task = activeTask.copy(isCompleted = true),
                nowMillis = nowMillis,
                snoozeMinutes = 10,
                useAlarmSound = false
            )
        )
        assertNull(
            AlertTriggerCalculator.planSnoozeAlarm(
                task = activeTask.copy(dateEpochDay = null, startMinuteOfDay = null),
                nowMillis = nowMillis,
                snoozeMinutes = 10,
                useAlarmSound = false
            )
        )
    }

    @Test
    fun staleMarkDoneSafetyGuardRejectsMismatchedOrCompletedTasks() {
        val original = TaskEntity(
            id = 50L,
            title = "Chemistry Lab",
            dateEpochDay = today.toEpochDay(),
            startMinuteOfDay = 600,
            durationMinutes = 60,
            isCompleted = false,
            createdAtMillis = 99_000L
        )

        // Exact match accepted
        assertTrue(
            AlertTriggerCalculator.shouldAcceptMarkDone(
                task = original,
                expectedDateEpochDay = today.toEpochDay(),
                expectedCreatedAtMillis = 99_000L,
                expectedStartMinuteOfDay = 600
            )
        )

        // Deleted task rejected
        assertFalse(
            AlertTriggerCalculator.shouldAcceptMarkDone(
                task = null,
                expectedDateEpochDay = today.toEpochDay(),
                expectedCreatedAtMillis = 99_000L,
                expectedStartMinuteOfDay = 600
            )
        )

        // Already completed rejected
        assertFalse(
            AlertTriggerCalculator.shouldAcceptMarkDone(
                task = original.copy(isCompleted = true),
                expectedDateEpochDay = today.toEpochDay(),
                expectedCreatedAtMillis = 99_000L,
                expectedStartMinuteOfDay = 600
            )
        )

        // Rescheduled date rejected
        assertFalse(
            AlertTriggerCalculator.shouldAcceptMarkDone(
                task = original.copy(dateEpochDay = tomorrow.toEpochDay()),
                expectedDateEpochDay = today.toEpochDay(),
                expectedCreatedAtMillis = 99_000L,
                expectedStartMinuteOfDay = 600
            )
        )

        // Rescheduled start time rejected
        assertFalse(
            AlertTriggerCalculator.shouldAcceptMarkDone(
                task = original.copy(startMinuteOfDay = 660),
                expectedDateEpochDay = today.toEpochDay(),
                expectedCreatedAtMillis = 99_000L,
                expectedStartMinuteOfDay = 600
            )
        )

        // Replaced row with different createdAtMillis rejected
        assertFalse(
            AlertTriggerCalculator.shouldAcceptMarkDone(
                task = original.copy(createdAtMillis = 123_456L),
                expectedDateEpochDay = today.toEpochDay(),
                expectedCreatedAtMillis = 99_000L,
                expectedStartMinuteOfDay = 600
            )
        )
    }

    @Test
    fun reminderHealthAdvisorDetectsOemsAndSummarizesStatus() {
        assertEquals(OemBatteryProfile.XIAOMI, ReminderHealthAdvisor.detectOemProfile("Xiaomi"))
        assertEquals(OemBatteryProfile.XIAOMI, ReminderHealthAdvisor.detectOemProfile("POCO"))
        assertEquals(OemBatteryProfile.XIAOMI, ReminderHealthAdvisor.detectOemProfile("Redmi"))
        assertEquals(OemBatteryProfile.SAMSUNG, ReminderHealthAdvisor.detectOemProfile("samsung"))
        assertEquals(OemBatteryProfile.OPPO_ONEPLUS_REALME, ReminderHealthAdvisor.detectOemProfile("OnePlus"))
        assertEquals(OemBatteryProfile.OPPO_ONEPLUS_REALME, ReminderHealthAdvisor.detectOemProfile("realme"))
        assertEquals(OemBatteryProfile.OPPO_ONEPLUS_REALME, ReminderHealthAdvisor.detectOemProfile("OPPO"))
        assertEquals(OemBatteryProfile.GENERIC, ReminderHealthAdvisor.detectOemProfile("Google"))

        assertEquals(
            "All 3 checks passing",
            ReminderHealthStatus(true, true, true).summaryLabel
        )
        assertEquals(
            "2 of 3 checks ready",
            ReminderHealthStatus(true, false, true).summaryLabel
        )
    }
}
