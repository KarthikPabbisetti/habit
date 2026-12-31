package com.habit.app.ui.screens.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.habit.app.data.db.SubtaskEntity
import com.habit.app.data.db.TaskAlertEntity
import com.habit.app.data.db.TaskEntity
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.AlertFormatting
import com.habit.app.domain.DurationPresets
import com.habit.app.domain.RecurrenceEditScope
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.TaskValidator
import com.habit.app.domain.TimeFormatting
import com.habit.app.domain.TimelineBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

enum class ScheduleMode(val label: String) {
    TIMED("Timed"),
    ALL_DAY("All-Day"),
    INBOX("In Inbox")
}

data class DraftSubtask(
    val localId: String = UUID.randomUUID().toString(),
    val title: String,
    val isCompleted: Boolean = false
)

data class DraftAlert(
    val triggerType: String,
    val offsetMinutes: Int,
    val useAlarmSound: Boolean = false
)

data class QuickSuggestion(
    val title: String,
    val iconKey: String,
    val colorHex: String,
    val durationMinutes: Int,
    val suggestedStartMinute: Int
)

data class TaskEditorUiState(
    val sessionId: Long = 0L,
    val isInitialized: Boolean = false,
    val isEditMode: Boolean = false,
    val currentStep: Int = STEP_WHAT,
    val editingTaskId: Long = 0L,
    val isCompleted: Boolean = false,
    val isSystemAnchor: Boolean = false,
    val wasOriginallyRecurring: Boolean = false,
    val recurrenceSeriesId: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val title: String = "",
    val iconKey: String = "task",
    val colorHex: String = "#F29F97",
    val scheduleMode: ScheduleMode = ScheduleMode.TIMED,
    val date: LocalDate = LocalDate.now(),
    val startMinute: Int = 540,
    val initialStartMinute: Int = 540,
    val durationMinutes: Int = 30,
    val recurrenceRule: String = "ONCE",
    val alerts: List<DraftAlert> = emptyList(),
    val subtasks: List<DraftSubtask> = emptyList(),
    val notes: String = "",
    val durationPresets: List<Int> = DurationPresets.DEFAULT_PRESETS,
    val quickSuggestions: List<QuickSuggestion> = emptyList(),
    val isSaving: Boolean = false,
    val errorMessage: String? = null
) {
    companion object {
        const val STEP_WHAT = 0
        const val STEP_DETAILS = 1
    }
}

sealed interface TaskEditorLaunchRequest {
    data class Create(
        val date: LocalDate,
        val prefillStartMinute: Int? = null,
        val prefillDurationMinutes: Int? = null,
        val defaultMode: ScheduleMode = ScheduleMode.TIMED
    ) : TaskEditorLaunchRequest

    data class Edit(
        val taskId: Long
    ) : TaskEditorLaunchRequest
}

class TaskEditorViewModel(
    private val taskRepository: TaskRepository,
    private val userPreferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(TaskEditorUiState())
    val uiState: StateFlow<TaskEditorUiState> = _uiState.asStateFlow()
    private var nextSessionId: Long = 0L
    private var initializeJob: Job? = null

    private val baseTemplates = listOf(
        Triple("Study Session", "study", "#2E5278") to 60,
        Triple("Revision & Notes", "notes", "#E5AE0D") to 45,
        Triple("Exercise / Walk", "run", "#1A8B64") to 30,
        Triple("Take a Break", "coffee", "#F6A477") to 15
    )

    fun initialize(request: TaskEditorLaunchRequest) {
        initializeJob?.cancel()
        val activeSessionId = ++nextSessionId
        _uiState.value = TaskEditorUiState(
            sessionId = activeSessionId,
            isInitialized = false,
            isEditMode = request is TaskEditorLaunchRequest.Edit,
            currentStep = if (request is TaskEditorLaunchRequest.Edit) {
                TaskEditorUiState.STEP_DETAILS
            } else {
                TaskEditorUiState.STEP_WHAT
            }
        )
        initializeJob = viewModelScope.launch {
            val prefs = userPreferencesRepository.preferencesFlow.first()
            val presets = prefs.durationPresets

            when (request) {
                is TaskEditorLaunchRequest.Create -> {
                    val now = LocalTime.now()
                    val currentMinute = now.hour * 60 + now.minute
                    val dayTasks = taskRepository.observeTasksForDateWithOvernight(request.date.toEpochDay()).first()
                    val suggestions = buildSuggestions(
                        date = request.date,
                        dayTasks = dayTasks,
                        currentMinuteOfDay = currentMinute
                    )
                    val defaultDuration = request.prefillDurationMinutes?.coerceAtLeast(1) ?: 30
                    val defaultStart = request.prefillStartMinute?.coerceIn(
                        TaskValidator.MIN_START_MINUTE,
                        TaskValidator.MAX_START_MINUTE
                    ) ?: TimelineBuilder.findNextOpenSlot(
                        selectedDate = request.date,
                        tasks = dayTasks,
                        currentMinuteOfDay = currentMinute,
                        desiredDurationMinutes = defaultDuration
                    )

                    if (activeSessionId != nextSessionId) return@launch
                    _uiState.value = TaskEditorUiState(
                        sessionId = activeSessionId,
                        isInitialized = true,
                        isEditMode = false,
                        currentStep = TaskEditorUiState.STEP_WHAT,
                        title = "",
                        iconKey = "task",
                        colorHex = prefs.accentColorHex,
                        scheduleMode = request.defaultMode,
                        date = request.date,
                        startMinute = defaultStart,
                        initialStartMinute = defaultStart,
                        durationMinutes = defaultDuration,
                        recurrenceRule = "ONCE",
                        alerts = AlertFormatting.buildDefaultAlerts(prefs).map {
                            DraftAlert(
                                triggerType = it.triggerType,
                                offsetMinutes = it.offsetMinutes,
                                useAlarmSound = it.useAlarmSound
                            )
                        },
                        subtasks = emptyList(),
                        notes = "",
                        durationPresets = presets,
                        quickSuggestions = suggestions
                    )
                }

                is TaskEditorLaunchRequest.Edit -> {
                    val existing: TaskWithDetails = taskRepository.getTaskWithDetails(request.taskId)
                        ?: return@launch
                    val task = existing.task
                    val mode = when {
                        task.dateEpochDay == null -> ScheduleMode.INBOX
                        task.startMinuteOfDay == null -> ScheduleMode.ALL_DAY
                        else -> ScheduleMode.TIMED
                    }
                    val exactStartMinute = task.startMinuteOfDay?.coerceIn(
                        TaskValidator.MIN_START_MINUTE,
                        TaskValidator.MAX_START_MINUTE
                    ) ?: 540
                    if (activeSessionId != nextSessionId) return@launch
                    _uiState.value = TaskEditorUiState(
                        sessionId = activeSessionId,
                        isInitialized = true,
                        isEditMode = true,
                        currentStep = TaskEditorUiState.STEP_DETAILS,
                        editingTaskId = task.id,
                        isCompleted = task.isCompleted,
                        isSystemAnchor = task.isSystemAnchor,
                        wasOriginallyRecurring = task.recurrenceSeriesId != null &&
                            task.dateEpochDay != null &&
                            RecurrenceEngine.isRecurring(task.recurrenceRule),
                        recurrenceSeriesId = task.recurrenceSeriesId,
                        createdAtMillis = task.createdAtMillis,
                        title = task.title,
                        iconKey = task.iconKey,
                        colorHex = task.colorHex,
                        scheduleMode = mode,
                        date = task.dateEpochDay?.let { LocalDate.ofEpochDay(it) } ?: LocalDate.now(),
                        startMinute = exactStartMinute,
                        initialStartMinute = exactStartMinute,
                        durationMinutes = task.durationMinutes.coerceAtLeast(1),
                        recurrenceRule = task.recurrenceRule,
                        alerts = existing.alerts.map {
                            DraftAlert(
                                triggerType = it.triggerType,
                                offsetMinutes = it.offsetMinutes,
                                useAlarmSound = it.useAlarmSound
                            )
                        },
                        subtasks = existing.subtasks
                            .sortedBy { it.sortOrder }
                            .map {
                                DraftSubtask(
                                    title = it.title,
                                    isCompleted = it.isCompleted
                                )
                            },
                        notes = task.notes,
                        durationPresets = presets
                    )
                }
            }
        }
    }

    private fun buildSuggestions(
        date: LocalDate,
        dayTasks: List<TaskWithDetails>,
        currentMinuteOfDay: Int
    ): List<QuickSuggestion> {
        return baseTemplates.map { (meta, duration) ->
            val (title, iconKey, colorHex) = meta
            val openStart = TimelineBuilder.findNextOpenSlot(
                selectedDate = date,
                tasks = dayTasks,
                currentMinuteOfDay = currentMinuteOfDay,
                desiredDurationMinutes = duration
            )
            QuickSuggestion(
                title = title,
                iconKey = iconKey,
                colorHex = colorHex,
                durationMinutes = duration,
                suggestedStartMinute = openStart
            )
        }
    }

    fun applyQuickSuggestion(suggestion: QuickSuggestion) {
        _uiState.update { state ->
            state.copy(
                title = suggestion.title,
                iconKey = suggestion.iconKey,
                colorHex = suggestion.colorHex,
                scheduleMode = ScheduleMode.TIMED,
                startMinute = suggestion.suggestedStartMinute,
                durationMinutes = suggestion.durationMinutes
            )
        }
    }

    fun updateTitle(title: String) {
        _uiState.update { it.copy(title = title, errorMessage = null) }
    }

    fun updateIcon(iconKey: String) {
        _uiState.update { it.copy(iconKey = iconKey) }
    }

    fun updateColor(colorHex: String) {
        _uiState.update { it.copy(colorHex = colorHex) }
    }

    fun updateScheduleMode(mode: ScheduleMode) {
        _uiState.update { it.copy(scheduleMode = mode, errorMessage = null) }
    }

    fun updateDate(date: LocalDate) {
        _uiState.update { it.copy(date = date, errorMessage = null) }
    }

    fun updateStartMinute(minute: Int) {
        _uiState.update {
            it.copy(
                startMinute = minute.coerceIn(
                    TaskValidator.MIN_START_MINUTE,
                    TaskValidator.MAX_START_MINUTE
                ),
                errorMessage = null
            )
        }
    }

    fun updateDurationMinutes(minutes: Int) {
        _uiState.update { it.copy(durationMinutes = minutes.coerceAtLeast(1), errorMessage = null) }
    }

    fun updateRecurrenceRule(rule: String) {
        _uiState.update { it.copy(recurrenceRule = rule, errorMessage = null) }
    }

    fun addOrUpdateAlert(triggerType: String, offsetMinutes: Int, useAlarmSound: Boolean) {
        val normalizedOffset = if (triggerType == AlertFormatting.TRIGGER_BEFORE_START) {
            offsetMinutes.coerceAtLeast(1)
        } else {
            0
        }
        _uiState.update { state ->
            val filtered = state.alerts.filterNot {
                it.triggerType == triggerType && it.offsetMinutes == normalizedOffset
            }
            state.copy(
                alerts = filtered + DraftAlert(
                    triggerType = triggerType,
                    offsetMinutes = normalizedOffset,
                    useAlarmSound = useAlarmSound
                )
            )
        }
    }

    fun removeAlert(alert: DraftAlert) {
        _uiState.update { state ->
            state.copy(alerts = state.alerts.filterNot { it == alert })
        }
    }

    fun addSubtask(title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { state ->
            state.copy(subtasks = state.subtasks + DraftSubtask(title = trimmed))
        }
    }

    fun toggleDraftSubtask(localId: String) {
        _uiState.update { state ->
            state.copy(
                subtasks = state.subtasks.map {
                    if (it.localId == localId) it.copy(isCompleted = !it.isCompleted) else it
                }
            )
        }
    }

    fun removeSubtask(localId: String) {
        _uiState.update { state ->
            state.copy(subtasks = state.subtasks.filterNot { it.localId == localId })
        }
    }

    fun updateNotes(notes: String) {
        _uiState.update { it.copy(notes = notes) }
    }

    fun goToDetails() {
        _uiState.update { it.copy(currentStep = TaskEditorUiState.STEP_DETAILS) }
    }

    fun goBackToWhat() {
        if (!_uiState.value.isEditMode) {
            _uiState.update { it.copy(currentStep = TaskEditorUiState.STEP_WHAT) }
        }
    }

    fun updateDurationPresets(newPresets: List<Int>) {
        val csv = DurationPresets.toCsv(newPresets)
        val parsed = DurationPresets.parseCsv(csv)
        _uiState.update { it.copy(durationPresets = parsed) }
        viewModelScope.launch {
            userPreferencesRepository.setDurationPresetsCsv(csv)
        }
    }

    fun resetDurationPresets() {
        updateDurationPresets(UserPreferences.DEFAULT_DURATION_PRESETS_CSV.let(DurationPresets::parseCsv))
    }

    fun saveTask(
        scope: RecurrenceEditScope = RecurrenceEditScope.THIS_ONLY,
        onSaved: () -> Unit
    ) {
        val state = _uiState.value
        val trimmedTitle = state.title.trim()
        if (trimmedTitle.isEmpty() || state.isSaving) return

        _uiState.update { it.copy(isSaving = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                val dateEpochDay = when (state.scheduleMode) {
                    ScheduleMode.INBOX -> null
                    ScheduleMode.ALL_DAY, ScheduleMode.TIMED -> state.date.toEpochDay()
                }
                val startMinute = when (state.scheduleMode) {
                    ScheduleMode.TIMED -> state.startMinute
                    ScheduleMode.ALL_DAY, ScheduleMode.INBOX -> null
                }
                val effectiveRule = if (state.scheduleMode == ScheduleMode.INBOX) {
                    RecurrenceEngine.RULE_ONCE
                } else {
                    state.recurrenceRule
                }
                val seriesId = if (RecurrenceEngine.isRecurring(effectiveRule) && dateEpochDay != null) {
                    state.recurrenceSeriesId ?: UUID.randomUUID().toString()
                } else {
                    null
                }

                val taskEntity = TaskEntity(
                    id = if (state.isEditMode) state.editingTaskId else 0L,
                    title = trimmedTitle,
                    iconKey = state.iconKey,
                    colorHex = state.colorHex,
                    dateEpochDay = dateEpochDay,
                    startMinuteOfDay = startMinute,
                    durationMinutes = state.durationMinutes.coerceAtLeast(1),
                    isCompleted = if (state.isEditMode) state.isCompleted else false,
                    notes = state.notes.trim(),
                    recurrenceRule = effectiveRule,
                    recurrenceSeriesId = seriesId,
                    isSystemAnchor = state.isSystemAnchor,
                    createdAtMillis = if (state.isEditMode) state.createdAtMillis else System.currentTimeMillis()
                )
                val subtaskEntities = state.subtasks.mapIndexed { index, subtask ->
                    SubtaskEntity(
                        taskId = 0L,
                        title = subtask.title.trim(),
                        isCompleted = subtask.isCompleted,
                        sortOrder = index
                    )
                }
                val alertEntities = if (state.scheduleMode == ScheduleMode.TIMED) {
                    state.alerts.map { alert ->
                        TaskAlertEntity(
                            taskId = 0L,
                            triggerType = alert.triggerType,
                            offsetMinutes = alert.offsetMinutes,
                            useAlarmSound = alert.useAlarmSound
                        )
                    }
                } else {
                    emptyList()
                }

                taskRepository.saveTaskWithRecurrence(
                    task = taskEntity,
                    subtasks = subtaskEntities,
                    alerts = alertEntities,
                    scope = scope
                )
                onSaved()
            } catch (e: IllegalArgumentException) {
                _uiState.update {
                    it.copy(
                        errorMessage = e.message?.takeIf { msg -> msg.isNotBlank() }
                            ?: "Could not save task. Please check the date, time, and recurrence settings."
                    )
                }
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    class Factory(
        private val taskRepository: TaskRepository,
        private val userPreferencesRepository: UserPreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(TaskEditorViewModel::class.java)) {
                return TaskEditorViewModel(taskRepository, userPreferencesRepository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
