package com.habit.app.ui.screens.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.RecurrenceEditScope
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.TimelineBuilder
import com.habit.app.domain.TimelineItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

data class TimelineUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val today: LocalDate = LocalDate.now(),
    val visibleWeekStart: LocalDate = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)),
    val currentMinuteOfDay: Int = LocalTime.now().let { it.hour * 60 + it.minute },
    val allDayTasks: List<TaskWithDetails> = emptyList(),
    val items: List<TimelineItem> = emptyList(),
    val taskDotsByDate: Map<LocalDate, List<String>> = emptyMap()
) {
    val isViewingToday: Boolean
        get() = selectedDate.isEqual(today)
}

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModel(
    private val taskRepository: TaskRepository
) : ViewModel() {

    private val initialToday: LocalDate = LocalDate.now()
    private val _today = MutableStateFlow(initialToday)
    private val _selectedDate = MutableStateFlow(initialToday)
    private val _visibleWeekStart = MutableStateFlow(startOfWeekSunday(initialToday))
    private val _currentMinuteOfDay = MutableStateFlow(currentMinuteNow())

    private val dayTasks = _selectedDate.flatMapLatest { date ->
        taskRepository.observeTasksForDateWithOvernight(date.toEpochDay())
    }

    private val weekColorDots = _visibleWeekStart.flatMapLatest { sunday ->
        taskRepository.observeTaskColorDotsInRange(
            startEpochDay = sunday.toEpochDay(),
            endEpochDay = sunday.plusDays(6).toEpochDay()
        ).map { dots ->
            dots.groupBy(
                keySelector = { LocalDate.ofEpochDay(it.dateEpochDay) },
                valueTransform = { it.colorHex }
            ).mapValues { (_, hexes) -> hexes.take(4) }
        }
    }

    val uiState: StateFlow<TimelineUiState> = combine(
        combine(_selectedDate, _today, _visibleWeekStart, _currentMinuteOfDay) { sel, tod, week, min ->
            ClockAndSelection(sel, tod, week, min)
        },
        dayTasks,
        weekColorDots
    ) { state, tasks, dots ->
        val selectedEpochDay = state.selectedDate.toEpochDay()
        val allDay = tasks.filter {
            it.task.dateEpochDay == selectedEpochDay && it.task.startMinuteOfDay == null
        }
        val items = TimelineBuilder.build(
            selectedDate = state.selectedDate,
            tasks = tasks,
            currentMinuteOfDay = state.currentMinuteOfDay,
            today = state.today
        )
        TimelineUiState(
            selectedDate = state.selectedDate,
            today = state.today,
            visibleWeekStart = state.visibleWeekStart,
            currentMinuteOfDay = state.currentMinuteOfDay,
            allDayTasks = allDay,
            items = items,
            taskDotsByDate = dots
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = TimelineUiState(
            selectedDate = initialToday,
            today = initialToday,
            visibleWeekStart = startOfWeekSunday(initialToday),
            currentMinuteOfDay = currentMinuteNow()
        )
    )

    init {
        viewModelScope.launch {
            taskRepository.materializeRecurringThrough(
                rangeEnd = initialToday.plusDays(RecurrenceEngine.DEFAULT_HORIZON_DAYS),
                today = initialToday
            )
        }
        viewModelScope.launch {
            while (true) {
                val nowTime = LocalTime.now()
                _today.value = LocalDate.now()
                _currentMinuteOfDay.value = nowTime.hour * 60 + nowTime.minute
                val millisUntilNextMinute = ((60 - nowTime.second) * 1000L) -
                    (nowTime.nano / 1_000_000L) + 50L
                delay(millisUntilNextMinute.coerceIn(1_000L, 60_050L))
            }
        }
    }

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
        _visibleWeekStart.value = startOfWeekSunday(date)
        ensureMaterializedThrough(date)
    }

    fun jumpToToday() {
        val currentToday = LocalDate.now()
        _today.value = currentToday
        selectDate(currentToday)
    }

    fun setVisibleWeekStart(sunday: LocalDate) {
        val normalized = startOfWeekSunday(sunday)
        if (_visibleWeekStart.value != normalized) {
            _visibleWeekStart.value = normalized
            ensureMaterializedThrough(normalized.plusDays(6))
        }
    }

    private fun ensureMaterializedThrough(targetDate: LocalDate) {
        val today = _today.value
        val horizonEnd = maxOf(
            today.plusDays(RecurrenceEngine.DEFAULT_HORIZON_DAYS),
            targetDate.plusDays(31)
        )
        viewModelScope.launch {
            taskRepository.materializeRecurringThrough(rangeEnd = horizonEnd, today = today)
        }
    }

    fun toggleTaskCompleted(taskId: Long, currentlyCompleted: Boolean) {
        viewModelScope.launch {
            taskRepository.setTaskCompleted(taskId, !currentlyCompleted)
        }
    }

    fun toggleSubtaskCompleted(subtaskId: Long, currentlyCompleted: Boolean) {
        viewModelScope.launch {
            taskRepository.setSubtaskCompleted(subtaskId, !currentlyCompleted)
        }
    }

    fun duplicateTask(taskId: Long) {
        viewModelScope.launch {
            taskRepository.duplicateTask(taskId)
        }
    }

    fun deleteTask(taskId: Long) {
        viewModelScope.launch {
            taskRepository.deleteTask(taskId)
        }
    }

    fun deleteTaskWithScope(taskId: Long, scope: RecurrenceEditScope) {
        viewModelScope.launch {
            taskRepository.deleteTaskWithScope(taskId, scope)
        }
    }

    private data class ClockAndSelection(
        val selectedDate: LocalDate,
        val today: LocalDate,
        val visibleWeekStart: LocalDate,
        val currentMinuteOfDay: Int
    )

    class Factory(
        private val taskRepository: TaskRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(TimelineViewModel::class.java)) {
                return TimelineViewModel(taskRepository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    companion object {
        fun startOfWeekSunday(date: LocalDate): LocalDate =
            date.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))

        private fun currentMinuteNow(): Int {
            val now = LocalTime.now()
            return now.hour * 60 + now.minute
        }
    }
}
