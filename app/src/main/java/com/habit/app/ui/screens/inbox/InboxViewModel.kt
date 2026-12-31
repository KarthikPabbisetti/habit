package com.habit.app.ui.screens.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.TaskValidator
import com.habit.app.domain.TimelineBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

data class InboxUiState(
    val activeTasks: List<TaskWithDetails> = emptyList(),
    val completedTasks: List<TaskWithDetails> = emptyList()
)

data class ScheduleSheetState(
    val details: TaskWithDetails,
    val selectedDate: LocalDate,
    val startMinute: Int,
    val isAllDay: Boolean = false
)

class InboxViewModel(
    private val taskRepository: TaskRepository
) : ViewModel() {

    val uiState: StateFlow<InboxUiState> = taskRepository.observeInboxTasks()
        .map { tasks ->
            InboxUiState(
                activeTasks = tasks.filter { !it.task.isCompleted },
                completedTasks = tasks.filter { it.task.isCompleted }
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = InboxUiState()
        )

    private val _quickAddText = MutableStateFlow("")
    val quickAddText: StateFlow<String> = _quickAddText.asStateFlow()

    private val _scheduleSheetState = MutableStateFlow<ScheduleSheetState?>(null)
    val scheduleSheetState: StateFlow<ScheduleSheetState?> = _scheduleSheetState.asStateFlow()

    fun updateQuickAddText(text: String) {
        _quickAddText.value = text
    }

    fun submitQuickAdd(colorHex: String = TaskValidator.DEFAULT_COLOR_HEX) {
        val trimmed = _quickAddText.value.trim()
        if (trimmed.isEmpty()) return
        _quickAddText.value = ""
        viewModelScope.launch {
            taskRepository.saveTaskWithDetails(
                TaskEntity(
                    title = trimmed,
                    iconKey = "task",
                    colorHex = TaskValidator.sanitizeColorHex(colorHex),
                    dateEpochDay = null,
                    startMinuteOfDay = null,
                    durationMinutes = 30,
                    isCompleted = false,
                    recurrenceRule = RecurrenceEngine.RULE_ONCE,
                    recurrenceSeriesId = null,
                    isSystemAnchor = false,
                    createdAtMillis = System.currentTimeMillis()
                )
            )
        }
    }

    fun openScheduleSheet(details: TaskWithDetails) {
        val today = LocalDate.now()
        viewModelScope.launch {
            val startMinute = findOpenSlotForDate(today, details.task.durationMinutes)
            _scheduleSheetState.value = ScheduleSheetState(
                details = details,
                selectedDate = today,
                startMinute = startMinute,
                isAllDay = false
            )
        }
    }

    fun updateScheduleDate(date: LocalDate) {
        val current = _scheduleSheetState.value ?: return
        viewModelScope.launch {
            val startMinute = findOpenSlotForDate(date, current.details.task.durationMinutes)
            _scheduleSheetState.value = current.copy(
                selectedDate = date,
                startMinute = startMinute
            )
        }
    }

    fun updateScheduleStartMinute(minute: Int) {
        val current = _scheduleSheetState.value ?: return
        _scheduleSheetState.value = current.copy(
            startMinute = minute.coerceIn(
                TaskValidator.MIN_START_MINUTE,
                TaskValidator.MAX_START_MINUTE
            )
        )
    }

    fun updateScheduleAllDay(isAllDay: Boolean) {
        val current = _scheduleSheetState.value ?: return
        _scheduleSheetState.value = current.copy(isAllDay = isAllDay)
    }

    fun dismissScheduleSheet() {
        _scheduleSheetState.value = null
    }

    fun confirmSchedule() {
        val current = _scheduleSheetState.value ?: return
        viewModelScope.launch {
            taskRepository.scheduleTask(
                taskId = current.details.task.id,
                dateEpochDay = current.selectedDate.toEpochDay(),
                startMinuteOfDay = if (current.isAllDay) null else current.startMinute
            )
            _scheduleSheetState.value = null
        }
    }

    private suspend fun findOpenSlotForDate(date: LocalDate, durationMinutes: Int): Int {
        val now = LocalTime.now()
        val currentMinute = now.hour * 60 + now.minute
        val dayTasks = taskRepository.observeTasksForDateWithOvernight(date.toEpochDay()).first()
        return TimelineBuilder.findNextOpenSlot(
            selectedDate = date,
            tasks = dayTasks,
            currentMinuteOfDay = currentMinute,
            desiredDurationMinutes = durationMinutes.coerceIn(
                TaskValidator.MIN_DURATION_MINUTES,
                TaskValidator.MAX_DURATION_MINUTES
            )
        )
    }

    class Factory(
        private val taskRepository: TaskRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(InboxViewModel::class.java)) {
                return InboxViewModel(taskRepository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
