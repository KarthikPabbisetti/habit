package com.habit.app.domain

import com.habit.app.data.db.TaskEntity
import java.time.LocalDate
import java.time.YearMonth

enum class RecurrenceEditScope {
    THIS_ONLY,
    THIS_AND_FUTURE
}

/**
 * Pure recurrence projection engine for DAILY, WEEKLY, and MONTHLY series.
 * Prevents duplicate `(recurrenceSeriesId, dateEpochDay)` rows and clamps month-end dates
 * (e.g., Jan 31 -> Feb 28 / Feb 29 -> Mar 31) without day-of-month drift.
 */
object RecurrenceEngine {
    const val RULE_ONCE = "ONCE"
    const val RULE_DAILY = "DAILY"
    const val RULE_WEEKLY = "WEEKLY"
    const val RULE_MONTHLY = "MONTHLY"

    const val DEFAULT_HORIZON_DAYS = 60L

    fun isRecurring(rule: String): Boolean =
        rule == RULE_DAILY || rule == RULE_WEEKLY || rule == RULE_MONTHLY

    /**
     * Generates occurrence epoch days for [rule] starting from [anchorDate] within
     * `[rangeStart, rangeEnd]` (inclusive).
     *
     * For [RULE_MONTHLY], the day-of-month stays pinned to [anchorDate]'s dayOfMonth and is
     * clamped to each month's length (e.g., Jan 31 -> Feb 28 -> Mar 31 -> Apr 30).
     */
    fun generateOccurrenceDates(
        anchorDate: LocalDate,
        rule: String,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): List<LocalDate> {
        if (!isRecurring(rule) || rangeEnd.isBefore(rangeStart)) {
            return emptyList()
        }
        val effectiveStart = if (rangeStart.isBefore(anchorDate)) anchorDate else rangeStart
        if (rangeEnd.isBefore(effectiveStart)) {
            return emptyList()
        }

        val dates = mutableListOf<LocalDate>()
        when (rule) {
            RULE_DAILY -> {
                var current = effectiveStart
                while (!current.isAfter(rangeEnd)) {
                    dates.add(current)
                    current = current.plusDays(1)
                }
            }

            RULE_WEEKLY -> {
                val targetDow = anchorDate.dayOfWeek
                var current = effectiveStart
                while (current.dayOfWeek != targetDow) {
                    current = current.plusDays(1)
                }
                while (!current.isAfter(rangeEnd)) {
                    dates.add(current)
                    current = current.plusWeeks(1)
                }
            }

            RULE_MONTHLY -> {
                val anchorDay = anchorDate.dayOfMonth
                var currentMonth = YearMonth.from(effectiveStart)
                val endMonth = YearMonth.from(rangeEnd)
                while (!currentMonth.isAfter(endMonth)) {
                    val clampedDay = minOf(anchorDay, currentMonth.lengthOfMonth())
                    val candidate = currentMonth.atDay(clampedDay)
                    if (!candidate.isBefore(effectiveStart) && !candidate.isAfter(rangeEnd)) {
                        dates.add(candidate)
                    }
                    currentMonth = currentMonth.plusMonths(1)
                }
            }
        }
        return dates
    }

    /**
     * Builds missing future [TaskEntity] instances for a single recurring series up to [rangeEnd].
     *
     * To ensure deleted single occurrences ("This occurrence only") are never resurrected,
     * projection starts strictly after the series's maximum existing `dateEpochDay` (unless
     * [allowBackfill] is true for initial materialization), while preserving [anchorRow]'s
     * day-of-month / day-of-week anchor.
     */
    fun buildMissingInstances(
        existingSeriesRows: List<TaskEntity>,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        existingKeys: Set<Pair<String, Long>> = existingSeriesRows
            .mapNotNull { row ->
                val sid = row.recurrenceSeriesId
                val day = row.dateEpochDay
                if (sid != null && day != null) sid to day else null
            }
            .toSet(),
        nowMillis: Long = System.currentTimeMillis(),
        allowBackfill: Boolean = false,
        storedHighWaterEpochDay: Long? = null
    ): List<TaskEntity> {
        val scheduledRows = existingSeriesRows
            .filter { it.recurrenceSeriesId != null && it.dateEpochDay != null && isRecurring(it.recurrenceRule) }
            .sortedBy { it.dateEpochDay }
        if (scheduledRows.isEmpty()) return emptyList()

        // Earliest active row preserves anchor day-of-month / day-of-week;
        // latest active row holds the most up-to-date template fields (e.g., after future-series edits).
        val anchorRow = scheduledRows.first()
        val templateRow = scheduledRows.last()
        val seriesId = templateRow.recurrenceSeriesId ?: return emptyList()
        val anchorDate = LocalDate.ofEpochDay(anchorRow.dateEpochDay ?: return emptyList())
        val maxExistingDate = LocalDate.ofEpochDay(templateRow.dateEpochDay ?: return emptyList())
        val highWaterDate = storedHighWaterEpochDay?.let { LocalDate.ofEpochDay(it) }
        val maxSeenDate = if (highWaterDate != null && highWaterDate.isAfter(maxExistingDate)) {
            highWaterDate
        } else {
            maxExistingDate
        }

        val projectionStart = if (allowBackfill) {
            maxOf(rangeStart, anchorDate)
        } else {
            maxOf(rangeStart, maxSeenDate.plusDays(1))
        }

        val candidateDates = generateOccurrenceDates(
            anchorDate = anchorDate,
            rule = templateRow.recurrenceRule,
            rangeStart = projectionStart,
            rangeEnd = rangeEnd
        )

        val newInstances = mutableListOf<TaskEntity>()
        candidateDates.forEachIndexed { index, date ->
            val epochDay = date.toEpochDay()
            if ((seriesId to epochDay) !in existingKeys) {
                newInstances.add(
                    templateRow.copy(
                        id = 0L,
                        dateEpochDay = epochDay,
                        isCompleted = false,
                        createdAtMillis = nowMillis + index
                    )
                )
            }
        }
        return newInstances
    }
}
