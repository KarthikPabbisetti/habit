package com.habit.app.domain

import com.habit.app.data.db.TaskEntity

enum class TaskScheduleMode {
    TIMED,
    ALL_DAY,
    INBOX
}

/**
 * Centralized invariant guard for [TaskEntity] across repository writes, recurrence
 * materialization, mode conversions, and backup imports.
 */
object TaskValidator {
    const val MIN_DURATION_MINUTES = 1
    const val MAX_DURATION_MINUTES = TimeFormatting.MINUTES_PER_DAY // 1440
    const val MIN_START_MINUTE = 0
    const val MAX_START_MINUTE = TimeFormatting.MINUTES_PER_DAY - 1 // 1439
    const val MIN_EPOCH_DAY: Long = 0L // 1970-01-01
    const val MAX_EPOCH_DAY: Long = 376_199L // 2999-12-31
    const val DEFAULT_COLOR_HEX = "#F29F97"

    fun isValidEpochDay(epochDay: Long): Boolean =
        epochDay in MIN_EPOCH_DAY..MAX_EPOCH_DAY

    private val VALID_RECURRENCE_RULES = setOf(
        RecurrenceEngine.RULE_ONCE,
        RecurrenceEngine.RULE_DAILY,
        RecurrenceEngine.RULE_WEEKLY,
        RecurrenceEngine.RULE_MONTHLY
    )

    private val HEX_COLOR_REGEX = Regex("^#?([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

    fun isValidColorHex(colorHex: String): Boolean =
        HEX_COLOR_REGEX.matches(colorHex.trim())

    /**
     * Validates a `#RRGGBB` / `#AARRGGBB` hex color string (with optional leading `#`),
     * returning normalized uppercase `#...` or [fallback] when malformed.
     */
    fun sanitizeColorHex(colorHex: String, fallback: String = DEFAULT_COLOR_HEX): String {
        val trimmed = colorHex.trim()
        val match = HEX_COLOR_REGEX.matchEntire(trimmed) ?: return fallback
        return "#${match.groupValues[1].uppercase()}"
    }

    /**
     * Validates all task invariants and normalizes clampable fields (`durationMinutes`, `colorHex`).
     * Throws [IllegalArgumentException] on invalid state combinations.
     */
    fun validateAndNormalize(task: TaskEntity): TaskEntity {
        val normalizedRule = task.recurrenceRule.trim().uppercase()
        if (normalizedRule !in VALID_RECURRENCE_RULES) {
            throw IllegalArgumentException("Unsupported recurrence rule: '${task.recurrenceRule}'.")
        }

        val isInbox = task.dateEpochDay == null
        val isRecurring = RecurrenceEngine.isRecurring(normalizedRule)

        val dateEpochDay = task.dateEpochDay
        if (dateEpochDay != null && !isValidEpochDay(dateEpochDay)) {
            throw IllegalArgumentException(
                "dateEpochDay must be in $MIN_EPOCH_DAY..$MAX_EPOCH_DAY, got $dateEpochDay."
            )
        }

        if (isInbox && task.startMinuteOfDay != null) {
            throw IllegalArgumentException("Inbox task cannot have a startMinuteOfDay.")
        }

        if (isInbox && isRecurring) {
            throw IllegalArgumentException("Inbox task cannot be recurring.")
        }

        val startMinute = task.startMinuteOfDay
        if (startMinute != null && startMinute !in MIN_START_MINUTE..MAX_START_MINUTE) {
            throw IllegalArgumentException(
                "startMinuteOfDay must be in $MIN_START_MINUTE..$MAX_START_MINUTE, got $startMinute."
            )
        }

        val normalizedSeriesId = task.recurrenceSeriesId?.trim()?.ifEmpty { null }
        if (isRecurring && normalizedSeriesId == null) {
            throw IllegalArgumentException("Recurring task requires a non-blank recurrenceSeriesId.")
        }
        if (task.recurrenceSeriesId != null && task.recurrenceSeriesId.isBlank()) {
            throw IllegalArgumentException("recurrenceSeriesId cannot be blank.")
        }

        val safeDuration = task.durationMinutes.coerceIn(MIN_DURATION_MINUTES, MAX_DURATION_MINUTES)
        val safeColor = sanitizeColorHex(task.colorHex)

        return task.copy(
            colorHex = safeColor,
            durationMinutes = safeDuration,
            recurrenceRule = normalizedRule,
            recurrenceSeriesId = normalizedSeriesId
        )
    }

    /**
     * Converts [task] into the requested [mode], atomically clearing incompatible fields
     * before validating through [validateAndNormalize].
     */
    fun normalizeForMode(
        task: TaskEntity,
        mode: TaskScheduleMode,
        dateEpochDay: Long? = task.dateEpochDay,
        startMinuteOfDay: Int? = task.startMinuteOfDay
    ): TaskEntity {
        val converted = when (mode) {
            TaskScheduleMode.INBOX -> task.copy(
                dateEpochDay = null,
                startMinuteOfDay = null,
                recurrenceRule = RecurrenceEngine.RULE_ONCE,
                recurrenceSeriesId = null
            )

            TaskScheduleMode.ALL_DAY -> {
                val targetDate = dateEpochDay
                    ?: throw IllegalArgumentException("All-Day task requires a dateEpochDay.")
                task.copy(
                    dateEpochDay = targetDate,
                    startMinuteOfDay = null
                )
            }

            TaskScheduleMode.TIMED -> {
                val targetDate = dateEpochDay
                    ?: throw IllegalArgumentException("Timed task requires a dateEpochDay.")
                val targetStart = startMinuteOfDay
                    ?: throw IllegalArgumentException("Timed task requires a startMinuteOfDay.")
                task.copy(
                    dateEpochDay = targetDate,
                    startMinuteOfDay = targetStart
                )
            }
        }
        return validateAndNormalize(converted)
    }

    /**
     * Returns any duplicate `(recurrenceSeriesId, dateEpochDay)` keys across [tasks].
     */
    fun findDuplicateSeriesKeys(tasks: Iterable<TaskEntity>): Set<Pair<String, Long>> {
        val seen = mutableSetOf<Pair<String, Long>>()
        val duplicates = linkedSetOf<Pair<String, Long>>()
        for (task in tasks) {
            val seriesId = task.recurrenceSeriesId?.trim()?.ifEmpty { null } ?: continue
            val epochDay = task.dateEpochDay ?: continue
            val key = seriesId to epochDay
            if (!seen.add(key)) {
                duplicates.add(key)
            }
        }
        return duplicates
    }

    fun assertNoDuplicateSeriesOccurrence(tasks: Iterable<TaskEntity>) {
        val duplicates = findDuplicateSeriesKeys(tasks)
        if (duplicates.isNotEmpty()) {
            val sample = duplicates.first()
            throw IllegalArgumentException(
                "Duplicate recurring task occurrence detected for series '${sample.first}' on epoch day ${sample.second}."
            )
        }
    }
}
