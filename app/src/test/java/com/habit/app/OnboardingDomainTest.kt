package com.habit.app

import com.habit.app.domain.SystemAnchorFactory
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.components.TaskIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingDomainTest {

    @Test
    fun formatMinuteOfDayFormatsKeyBoundaryTimes() {
        assertEquals("12:00 AM", TimeFormatting.formatMinuteOfDay(0))
        assertEquals("03:00 AM", TimeFormatting.formatMinuteOfDay(180))
        assertEquals("04:00 AM", TimeFormatting.formatMinuteOfDay(240))
        assertEquals("08:00 AM", TimeFormatting.formatMinuteOfDay(480))
        assertEquals("12:00 PM", TimeFormatting.formatMinuteOfDay(720))
        assertEquals("07:00 PM", TimeFormatting.formatMinuteOfDay(1140))
        assertEquals("10:00 PM", TimeFormatting.formatMinuteOfDay(1320))
        assertEquals("11:55 PM", TimeFormatting.formatMinuteOfDay(1435))
    }

    @Test
    fun wakeUpAndSleepWheelSlotsMatchSpecRangesAndIncrements() {
        val wakeSlots = TimeFormatting.buildWakeUpTimeSlots()
        assertEquals(97, wakeSlots.size)
        assertEquals(240, wakeSlots.first()) // 04:00 AM
        assertEquals(720, wakeSlots.last())  // 12:00 PM
        assertTrue(wakeSlots.contains(480))  // 08:00 AM
        assertTrue(wakeSlots.zipWithNext().all { (a, b) -> b - a == 5 })

        val sleepSlots = TimeFormatting.buildSleepTimeSlots()
        assertEquals(97, sleepSlots.size)
        assertEquals(1140, sleepSlots.first()) // 07:00 PM
        assertEquals(180, sleepSlots.last())   // 03:00 AM
        assertTrue(sleepSlots.contains(1320))  // 10:00 PM
        assertTrue(sleepSlots.contains(0))     // 12:00 AM
        assertTrue(sleepSlots.all { it in 0..1439 })
        assertTrue(sleepSlots.zipWithNext().all { (a, b) -> (b - a + 1440) % 1440 == 5 })
    }

    @Test
    fun systemAnchorFactoryCreatesRiseAndShineAndWindDown() {
        val anchors = SystemAnchorFactory.createDefaultAnchors(
            wakeUpMinuteOfDay = 450,
            sleepMinuteOfDay = 1350,
            todayEpochDay = 20441L,
            nowMillis = 123456L
        )

        assertEquals(2, anchors.size)

        val rise = anchors[0]
        assertEquals("Rise and Shine", rise.title)
        assertEquals("alarm", rise.iconKey)
        assertEquals("#F29F97", rise.colorHex)
        assertEquals(20441L, rise.dateEpochDay)
        assertEquals(450, rise.startMinuteOfDay)
        assertEquals(15, rise.durationMinutes)
        assertEquals("DAILY", rise.recurrenceRule)
        assertEquals(SystemAnchorFactory.WAKE_ANCHOR_SERIES_ID, rise.recurrenceSeriesId)
        assertTrue(rise.isSystemAnchor)
        assertEquals(TaskIcons.specFor("alarm").key, rise.iconKey)

        val windDown = anchors[1]
        assertEquals("Wind Down", windDown.title)
        assertEquals("sleep", windDown.iconKey)
        assertEquals("#6685A4", windDown.colorHex)
        assertEquals(20441L, windDown.dateEpochDay)
        assertEquals(1350, windDown.startMinuteOfDay)
        assertEquals(15, windDown.durationMinutes)
        assertEquals("DAILY", windDown.recurrenceRule)
        assertEquals(SystemAnchorFactory.SLEEP_ANCHOR_SERIES_ID, windDown.recurrenceSeriesId)
        assertTrue(windDown.isSystemAnchor)
        assertEquals(TaskIcons.specFor("sleep").key, windDown.iconKey)
    }
}
