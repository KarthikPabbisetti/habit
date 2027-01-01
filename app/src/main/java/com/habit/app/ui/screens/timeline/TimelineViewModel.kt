package com.habit.app.ui.screens.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.habit.app.data.calendar.DeviceCalendarRepository
import com.habit.app.data.db.TaskWithDetails
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.ExternalCalendarEvent
import com.habit.app.domain.RecurrenceEditScope
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.domain.ShiftOffset
import com.habit.app.domain.ShiftPlanResult
import com.habit.app.domain.ShiftSnapshotEntry
import com.habit.app.domain.ShiftTasksPlanner
import com.habit.app.domain.TimelineBuilder
import com.habit.app.domain.TimelineItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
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
    val allDayCalendarEvents: List<ExternalCalendarEvent> = emptyList(),
    val calendarEventsForSelectedDate: List<ExternalCalendarEvent> = emptyList(),
    val items: List<TimelineItem> = emptyList(),
    val taskDotsByDate: Map<LocalDate, List<String>> = emptyMap(),
    val canShiftRemainingTasks: Boolean = false
) {
    val isViewingToday: Boolean
        get() = selectedDate.isEqual(today)
}

data class ShiftSheetState(
    val todayTasks: List<TaskWithDetails>,
    val todayEpochDay: Long,
    val currentMinuteOfDay: Int,
    val fallbackWindDownMinute: Int,
    val wakeUpMinuteOfDay: Int = ShiftTasksPlanner.DEFAULT_WAKE_UP_MINUTE,
    val selectedOffset: ShiftOffset,
    val selectedTaskIds: Set<Long>,
    val moveOverflowingToTomorrow: Boolean,
    val plan: ShiftPlanResult
)

sealed interface TimelineSnackbarEvent {
    data class ShiftApplied(
        val shiftedCount: Int,
        val deltaLabel: String,
        val snapshot: List<ShiftSnapshotEntry>
    ) : TimelineSnackbarEvent

    data class TaskDeleted(
        val deletedDetails: TaskWithDetails
    ) : TimelineSnackbarEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModel(
    private val taskRepository: TaskRepository,
    private val userPreferencesRepository: UserPreferencesRepository? = null,
    private val deviceCalendarRepository: DeviceCalendarRepository? = null
) : ViewModel() {

    private val initialToday: LocalDate = LocalDate.now()
    private val _today = MutableStateFlow(initialToday)
    private val _selectedDate = MutableStateFlow(initialToday)
    private val _visibleWeekStart = MutableStateFlow(startOfWeekSunday(initialToday))
    private val _currentMinuteOfDay = MutableStateFlow(currentMinuteNow())
    private val _calendarRefreshTrigger = MutableStateFlow(0)

    private val _shiftSheetState = MutableStateFlow<ShiftSheetState?>(null)
    val shiftSheetState: StateFlow<ShiftSheetState?> = _shiftSheetState.asStateFlow()

    private val _snackbarEvents = Channel<TimelineSnackbarEvent>(Channel.BUFFERED)
    val snackbarEvents: Flow<TimelineSnackbarEvent> = _snackbarEvents.receiveAsFlow()

    private var latestDayTasks: List<TaskWithDetails> = emptyList()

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
            )
        }
    }

    private val calendarPrefsFlow: Flow<CalendarImportSelection> =
        userPreferencesRepository?.preferencesFlow
            ?.map { prefs ->
                CalendarImportSelection(
                    enabled = prefs.calendarImportEnabled,
                    selectedIds = prefs.selectedCalendarIds
                )
            }
            ?.distinctUntilChanged()
            ?: flowOf(CalendarImportSelection(enabled = false, selectedIds = emptySet()))

    private val calendarEventsByDate: Flow<Map<LocalDate, List<ExternalCalendarEvent>>> =
        combine(
            calendarPrefsFlow,
            _visibleWeekStart,
            _selectedDate,
            _calendarRefreshTrigger
        ) { selection, weekStart, selectedDate, refreshToken ->
            CalendarQueryKey(
                selection = selection,
                startDate = minOf(weekStart, selectedDate),
                endDate = maxOf(weekStart.plusDays(6), selectedDate),
                refreshToken = refreshToken
            )
        }.distinctUntilChanged().flatMapLatest { key ->
            val repo = deviceCalendarRepository
            if (repo == null || !key.selection.enabled || key.selection.selectedIds.isEmpty()) {
                flowOf(emptyMap())
            } else {
                kotlinx.coroutines.flow.flow {
                    emit(
                        repo.getEventsForDateRange(
                            startDate = key.startDate,
                            endDate = key.endDate,
                            selectedCalendarIds = key.selection.selectedIds
                        )
                    )
                }
            }
        }

    val uiState: StateFlow<TimelineUiState> = combine(
        combine(_selectedDate, _today, _visibleWeekStart, _currentMinuteOfDay) { sel, tod, week, min ->
            ClockAndSelection(sel, tod, week, min)
        },
        dayTasks,
        weekColorDots,
        calendarEventsByDate
    ) { state, tasks, taskDots, calendarByDate ->
        latestDayTasks = tasks
        val selectedEpochDay = state.selectedDate.toEpochDay()
        val allDay = tasks.filter {
            it.task.dateEpochDay == selectedEpochDay && it.task.startMinuteOfDay == null
        }
        val selectedCalendarEvents = calendarByDate[state.selectedDate].orEmpty()
        val allDayCalendarEvents = selectedCalendarEvents.filter { it.isAllDay }
        val timedCalendarEvents = selectedCalendarEvents.filter { !it.isAllDay }

        val items = TimelineBuilder.build(
            selectedDate = state.selectedDate,
            tasks = tasks,
            currentMinuteOfDay = state.currentMinuteOfDay,
            today = state.today,
            externalEvents = timedCalendarEvents
        )
        val mergedDots = buildMap<LocalDate, List<String>> {
            val allDates = taskDots.keys + calendarByDate.keys
            allDates.forEach { date ->
                val taskHexes = taskDots[date].orEmpty()
                val calHexes = calendarByDate[date].orEmpty().map { it.colorHex }
                val combined = (taskHexes + calHexes).take(4)
                if (combined.isNotEmpty()) {
                    put(date, combined)
                }
            }
        }
        val canShift = state.selectedDate.isEqual(state.today) && tasks.any { details ->
            ShiftTasksPlanner.isEligibleForShift(
                task = details.task,
                todayEpochDay = state.today.toEpochDay(),
                currentMinuteOfDay = state.currentMinuteOfDay
            )
        }
        TimelineUiState(
            selectedDate = state.selectedDate,
            today = state.today,
            visibleWeekStart = state.visibleWeekStart,
            currentMinuteOfDay = state.currentMinuteOfDay,
            allDayTasks = allDay,
            allDayCalendarEvents = allDayCalendarEvents,
            calendarEventsForSelectedDate = selectedCalendarEvents,
            items = items,
            taskDotsByDate = mergedDots,
            canShiftRemainingTasks = canShift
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
        if (deviceCalendarRepository != null && userPreferencesRepository != null) {
            viewModelScope.launch {
                combine(calendarPrefsFlow, _calendarRefreshTrigger) { selection, _ ->
                    selection.enabled && deviceCalendarRepository.hasReadPermission()
                }.distinctUntilChanged().flatMapLatest { shouldObserve ->
                    if (shouldObserve) {
                        deviceCalendarRepository.observeCalendarChanges()
                    } else {
                        flowOf()
                    }
                }.collect {
                    _calendarRefreshTrigger.value += 1
                }
            }
        }
    }

    fun refreshCalendarEvents() {
        _calendarRefreshTrigger.value += 1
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

    fun openShiftSheet(
        fallbackWindDownMinute: Int = ShiftTasksPlanner.DEFAULT_WIND_DOWN_MINUTE,
        wakeUpMinuteOfDay: Int = ShiftTasksPlanner.DEFAULT_WAKE_UP_MINUTE
    ) {
        val today = _today.value
        val todayEpochDay = today.toEpochDay()
        val nowMinute = _currentMinuteOfDay.value
        val tasks = latestDayTasks.filter { it.task.dateEpochDay == todayEpochDay }
        val initialPlan = ShiftTasksPlanner.plan(
            todayTasks = tasks,
            todayEpochDay = todayEpochDay,
            currentMinuteOfDay = nowMinute,
            offset = ShiftOffset.PLUS_30,
            fallbackWindDownMinute = fallbackWindDownMinute
        )
        if (initialPlan.candidates.isEmpty()) return
        val defaultSelected = initialPlan.candidates
            .filter { it.isSelectedByDefault }
            .map { it.taskId }
            .toSet()
        _shiftSheetState.value = ShiftSheetState(
            todayTasks = tasks,
            todayEpochDay = todayEpochDay,
            currentMinuteOfDay = nowMinute,
            fallbackWindDownMinute = fallbackWindDownMinute,
            wakeUpMinuteOfDay = wakeUpMinuteOfDay,
            selectedOffset = ShiftOffset.PLUS_30,
            selectedTaskIds = defaultSelected,
            moveOverflowingToTomorrow = false,
            plan = initialPlan
        )
    }

    fun selectShiftOffset(offset: ShiftOffset) {
        val current = _shiftSheetState.value ?: return
        val recomputed = ShiftTasksPlanner.plan(
            todayTasks = current.todayTasks,
            todayEpochDay = current.todayEpochDay,
            currentMinuteOfDay = current.currentMinuteOfDay,
            offset = offset,
            selectedTaskIds = current.selectedTaskIds,
            fallbackWindDownMinute = current.fallbackWindDownMinute
        )
        _shiftSheetState.value = current.copy(
            selectedOffset = offset,
            plan = recomputed,
            moveOverflowingToTomorrow = if (recomputed.windDownOverflowCount == 0) {
                false
            } else {
                current.moveOverflowingToTomorrow
            }
        )
    }

    fun toggleShiftTask(taskId: Long) {
        val current = _shiftSheetState.value ?: return
        val updatedSelection = if (taskId in current.selectedTaskIds) {
            current.selectedTaskIds - taskId
        } else {
            current.selectedTaskIds + taskId
        }
        val recomputed = ShiftTasksPlanner.plan(
            todayTasks = current.todayTasks,
            todayEpochDay = current.todayEpochDay,
            currentMinuteOfDay = current.currentMinuteOfDay,
            offset = current.selectedOffset,
            selectedTaskIds = updatedSelection,
            fallbackWindDownMinute = current.fallbackWindDownMinute
        )
        _shiftSheetState.value = current.copy(
            selectedTaskIds = updatedSelection,
            plan = recomputed,
            moveOverflowingToTomorrow = if (recomputed.windDownOverflowCount == 0) {
                false
            } else {
                current.moveOverflowingToTomorrow
            }
        )
    }

    fun toggleMoveOverflowingToTomorrow(move: Boolean) {
        val current = _shiftSheetState.value ?: return
        _shiftSheetState.value = current.copy(moveOverflowingToTomorrow = move)
    }

    fun dismissShiftSheet() {
        _shiftSheetState.value = null
    }

    fun confirmShift() {
        val current = _shiftSheetState.value ?: return
        val updates = ShiftTasksPlanner.buildUpdates(
            todayEpochDay = current.todayEpochDay,
            plan = current.plan,
            selectedTaskIds = current.selectedTaskIds,
            moveOverflowingToTomorrow = current.moveOverflowingToTomorrow,
            wakeUpMinuteOfDay = current.wakeUpMinuteOfDay
        )
        _shiftSheetState.value = null
        if (updates.isEmpty()) return

        val deltaLabel = ShiftTasksPlanner.formatEffectiveDelta(current.plan.effectiveDeltaMinutes)
        viewModelScope.launch {
            val snapshot = taskRepository.applyTaskShifts(updates)
            if (snapshot.isNotEmpty()) {
                _snackbarEvents.send(
                    TimelineSnackbarEvent.ShiftApplied(
                        shiftedCount = snapshot.size,
                        deltaLabel = deltaLabel,
                        snapshot = snapshot
                    )
                )
            }
        }
    }

    fun undoShift(snapshot: List<ShiftSnapshotEntry>) {
        viewModelScope.launch {
            taskRepository.restoreTaskShifts(snapshot)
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

    fun deleteTaskWithUndo(taskId: Long) {
        viewModelScope.launch {
            val snapshot = taskRepository.getTaskWithDetails(taskId) ?: return@launch
            taskRepository.deleteTask(taskId)
            _snackbarEvents.send(TimelineSnackbarEvent.TaskDeleted(snapshot))
        }
    }

    fun undoDelete(details: TaskWithDetails) {
        viewModelScope.launch {
            taskRepository.restoreDeletedTask(details)
        }
    }

    fun deleteTaskWithScope(taskId: Long, scope: RecurrenceEditScope) {
        viewModelScope.launch {
            taskRepository.deleteTaskWithScope(taskId, scope)
        }
    }

    private data class CalendarImportSelection(
        val enabled: Boolean,
        val selectedIds: Set<Long>
    )

    private data class CalendarQueryKey(
        val selection: CalendarImportSelection,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val refreshToken: Int
    )

    private data class ClockAndSelection(
        val selectedDate: LocalDate,
        val today: LocalDate,
        val visibleWeekStart: LocalDate,
        val currentMinuteOfDay: Int
    )

    class Factory(
        private val taskRepository: TaskRepository,
        private val userPreferencesRepository: UserPreferencesRepository? = null,
        private val deviceCalendarRepository: DeviceCalendarRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(TimelineViewModel::class.java)) {
                return TimelineViewModel(
                    taskRepository = taskRepository,
                    userPreferencesRepository = userPreferencesRepository,
                    deviceCalendarRepository = deviceCalendarRepository
                ) as T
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
