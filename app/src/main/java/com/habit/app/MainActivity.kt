package com.habit.app

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.habit.app.data.backup.LocalBackupManager
import com.habit.app.data.calendar.DeviceCalendarRepository
import com.habit.app.data.db.AppDatabase
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import com.habit.app.domain.DurationPresets
import com.habit.app.domain.ExternalCalendarEvent
import com.habit.app.domain.RecurrenceEngine
import com.habit.app.ui.components.CalendarEventActionSheet
import com.habit.app.ui.components.RecurrenceScopeDialog
import com.habit.app.ui.components.TaskActionSheet
import com.habit.app.ui.screens.editor.ScheduleMode
import com.habit.app.ui.screens.editor.TaskEditorLaunchRequest
import com.habit.app.ui.screens.editor.TaskEditorScreen
import com.habit.app.ui.screens.editor.TaskEditorViewModel
import com.habit.app.ui.screens.inbox.InboxScreen
import com.habit.app.ui.screens.inbox.InboxViewModel
import com.habit.app.ui.screens.onboarding.OnboardingScreen
import com.habit.app.ui.screens.onboarding.OnboardingViewModel
import com.habit.app.ui.screens.settings.SettingsScreen
import com.habit.app.ui.screens.timeline.TimelineScreen
import com.habit.app.ui.screens.timeline.TimelineSnackbarEvent
import com.habit.app.ui.screens.timeline.TimelineViewModel
import com.habit.app.ui.theme.HabitPalette
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.widget.TodayTimelineWidget
import com.habit.app.widget.WidgetRefreshManager
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class HabitTab(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    INBOX("inbox", "Inbox", Icons.Rounded.Inbox),
    TIMELINE("timeline", "Timeline", Icons.Rounded.ViewAgenda),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings)
}

class MainActivity : ComponentActivity() {
    private val openQuickAddSignal = mutableStateOf(false)
    private val openTimelineSignal = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeWidgetDeepLink(intent)

        val container = (application as HabitApplication).container

        setContent {
            val mainViewModel: MainViewModel = viewModel(
                factory = MainViewModel.Factory(
                    taskRepository = container.taskRepository,
                    userPreferencesRepository = container.userPreferencesRepository
                )
            )
            val preferences by mainViewModel.userPreferences.collectAsStateWithLifecycle()
            val inboxUnreadCount by mainViewModel.inboxUnreadCount.collectAsStateWithLifecycle()

            val loadedPreferences = preferences
            HabitTheme(
                themeMode = loadedPreferences?.themeMode ?: UserPreferences.THEME_MODE_SYSTEM,
                accentColorHex = loadedPreferences?.accentColorHex ?: HabitPalette.DEFAULT_ACCENT_HEX
            ) {
                val isDark = HabitTheme.colors.isDark
                SideEffect {
                    val barStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                    enableEdgeToEdge(
                        statusBarStyle = barStyle,
                        navigationBarStyle = barStyle
                    )
                }

                when {
                    loadedPreferences == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(HabitTheme.colors.canvas)
                        )
                    }

                    !loadedPreferences.onboardingCompleted -> {
                        val onboardingViewModel: OnboardingViewModel = viewModel(
                            factory = OnboardingViewModel.Factory(
                                taskRepository = container.taskRepository,
                                userPreferencesRepository = container.userPreferencesRepository
                            )
                        )
                        OnboardingScreen(viewModel = onboardingViewModel)
                    }

                    else -> {
                        HabitMainShell(
                            preferences = loadedPreferences,
                            inboxUnreadCount = inboxUnreadCount,
                            database = container.database,
                            taskRepository = container.taskRepository,
                            userPreferencesRepository = container.userPreferencesRepository,
                            deviceCalendarRepository = container.deviceCalendarRepository,
                            onRequestAlarmSync = { container.requestAlarmSync(materializeRecurring = true) },
                            onCancelStaleAlarms = { codes ->
                                container.alarmScheduler.cancelAlarms(codes)
                            },
                            onReconcileAlarmsNow = {
                                val today = LocalDate.now()
                                container.taskRepository.materializeRecurringThrough(
                                    rangeEnd = today.plusDays(RecurrenceEngine.DEFAULT_HORIZON_DAYS),
                                    today = today
                                )
                                container.alarmScheduler.syncAlarms(today = today)
                                WidgetRefreshManager.requestCoalescedRefresh(applicationContext)
                            },
                            openQuickAddRequest = openQuickAddSignal.value,
                            onOpenQuickAddConsumed = { openQuickAddSignal.value = false },
                            openTimelineRequest = openTimelineSignal.value,
                            onOpenTimelineConsumed = { openTimelineSignal.value = false }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeWidgetDeepLink(intent)
    }

    private fun consumeWidgetDeepLink(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(TodayTimelineWidget.EXTRA_OPEN_QUICK_ADD, false)) {
            openQuickAddSignal.value = true
            intent.removeExtra(TodayTimelineWidget.EXTRA_OPEN_QUICK_ADD)
        }
        if (intent.getBooleanExtra(TodayTimelineWidget.EXTRA_OPEN_TIMELINE, false)) {
            openTimelineSignal.value = true
            intent.removeExtra(TodayTimelineWidget.EXTRA_OPEN_TIMELINE)
        }
    }
}

@Composable
fun HabitMainShell(
    preferences: UserPreferences,
    inboxUnreadCount: Int,
    database: AppDatabase,
    taskRepository: TaskRepository,
    userPreferencesRepository: UserPreferencesRepository,
    deviceCalendarRepository: DeviceCalendarRepository,
    onRequestAlarmSync: () -> Unit,
    onCancelStaleAlarms: (List<Int>) -> Unit = {},
    onReconcileAlarmsNow: suspend () -> Unit = {},
    openQuickAddRequest: Boolean = false,
    onOpenQuickAddConsumed: () -> Unit = {},
    openTimelineRequest: Boolean = false,
    onOpenTimelineConsumed: () -> Unit = {}
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val colors = HabitTheme.colors
    val context = LocalContext.current

    val timelineViewModel: TimelineViewModel = viewModel(
        factory = TimelineViewModel.Factory(
            taskRepository = taskRepository,
            userPreferencesRepository = userPreferencesRepository,
            deviceCalendarRepository = deviceCalendarRepository
        )
    )
    val inboxViewModel: InboxViewModel = viewModel(
        factory = InboxViewModel.Factory(taskRepository = taskRepository)
    )
    val taskEditorViewModel: TaskEditorViewModel = viewModel(
        factory = TaskEditorViewModel.Factory(
            taskRepository = taskRepository,
            userPreferencesRepository = userPreferencesRepository
        )
    )

    var editorRequest by remember { mutableStateOf<TaskEditorLaunchRequest?>(null) }
    var actionTaskId by remember { mutableStateOf<Long?>(null) }
    var activeCalendarEvent by remember { mutableStateOf<ExternalCalendarEvent?>(null) }
    var pendingRecurringDeleteTaskId by remember { mutableStateOf<Long?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(openTimelineRequest) {
        if (openTimelineRequest) {
            navController.navigate(HabitTab.TIMELINE.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
            onOpenTimelineConsumed()
        }
    }

    LaunchedEffect(openQuickAddRequest) {
        if (openQuickAddRequest) {
            navController.navigate(HabitTab.TIMELINE.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
            editorRequest = TaskEditorLaunchRequest.Create(date = LocalDate.now())
            onOpenQuickAddConsumed()
        }
    }

    LaunchedEffect(timelineViewModel) {
        timelineViewModel.snackbarEvents.collect { event ->
            snackbarHostState.currentSnackbarData?.dismiss()
            when (event) {
                is TimelineSnackbarEvent.ShiftApplied -> {
                    val label = if (event.shiftedCount == 1) {
                        "Shifted 1 task by ${event.deltaLabel}"
                    } else {
                        "Shifted ${event.shiftedCount} tasks by ${event.deltaLabel}"
                    }
                    val result = snackbarHostState.showSnackbar(
                        message = label,
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        timelineViewModel.undoShift(event.snapshot)
                    }
                }

                is TimelineSnackbarEvent.TaskDeleted -> {
                    val result = snackbarHostState.showSnackbar(
                        message = "Deleted \"${event.deletedDetails.task.title}\"",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        timelineViewModel.undoDelete(event.deletedDetails)
                    }
                }
            }
        }
    }

    val observedActionTask by remember(actionTaskId) {
        val id = actionTaskId
        if (id != null) taskRepository.observeTaskWithDetails(id) else flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)

    val pendingAlertLogs by remember {
        taskRepository.observePendingAlertLogs()
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    // Opportunistic rollover & 48h reminder reconciliation whenever the app foregrounds.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRequestAlarmSync()
                timelineViewModel.refreshCalendarEvents()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = colors.canvas,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            Surface(
                color = colors.surfaceCard,
                contentColor = colors.textPrimary,
                modifier = Modifier.fillMaxWidth()
            ) {
                NavigationBar(
                    modifier = Modifier.navigationBarsPadding(),
                    containerColor = colors.surfaceCard,
                    contentColor = colors.textPrimary,
                    windowInsets = WindowInsets(0, 0, 0, 0)
                ) {
                HabitTab.entries.forEach { tab ->
                    val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            if (tab == HabitTab.INBOX && inboxUnreadCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge(
                                            containerColor = colors.accent,
                                            contentColor = colors.onAccent
                                        ) {
                                            Text(
                                                text = if (inboxUnreadCount > 99) "99+" else inboxUnreadCount.toString()
                                            )
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = tab.label
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label
                                )
                            }
                        },
                        label = { Text(text = tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colors.accent,
                            selectedTextColor = colors.accent,
                            indicatorColor = colors.accent.copy(alpha = 0.16f),
                            unselectedIconColor = colors.textSecondary,
                            unselectedTextColor = colors.textSecondary
                        )
                    )
                }
            }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = HabitTab.TIMELINE.route,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            composable(HabitTab.INBOX.route) {
                InboxScreen(
                    viewModel = inboxViewModel,
                    unreadCount = inboxUnreadCount,
                    onAddInboxTask = {
                        editorRequest = TaskEditorLaunchRequest.Create(
                            date = LocalDate.now(),
                            defaultMode = ScheduleMode.INBOX
                        )
                    },
                    onTaskClick = { details ->
                        actionTaskId = details.task.id
                    },
                    defaultAccentColorHex = preferences.accentColorHex
                )
            }
            composable(HabitTab.TIMELINE.route) {
                TimelineScreen(
                    viewModel = timelineViewModel,
                    onAddTask = { date, startMinute, gapDuration ->
                        editorRequest = TaskEditorLaunchRequest.Create(
                            date = date,
                            prefillStartMinute = startMinute,
                            prefillDurationMinutes = gapDuration
                        )
                    },
                    onTaskClick = { details ->
                        actionTaskId = details.task.id
                    },
                    onCalendarEventClick = { event ->
                        activeCalendarEvent = event
                    },
                    defaultWindDownMinute = preferences.sleepMinuteOfDay,
                    defaultWakeUpMinute = preferences.wakeUpMinuteOfDay
                )
            }
            composable(HabitTab.SETTINGS.route) {
                SettingsScreen(
                    preferences = preferences,
                    pendingAlertLogs = pendingAlertLogs,
                    deviceCalendarRepository = deviceCalendarRepository,
                    onUpdateWakeUpTime = { newMinute ->
                        coroutineScope.launch {
                            userPreferencesRepository.setWakeUpMinuteOfDay(newMinute)
                            taskRepository.updateFutureSystemAnchorTimes(wakeUpMinuteOfDay = newMinute)
                        }
                    },
                    onUpdateSleepTime = { newMinute ->
                        coroutineScope.launch {
                            userPreferencesRepository.setSleepMinuteOfDay(newMinute)
                            taskRepository.updateFutureSystemAnchorTimes(sleepMinuteOfDay = newMinute)
                        }
                    },
                    onUpdateThemeMode = { themeMode ->
                        coroutineScope.launch {
                            userPreferencesRepository.setThemeMode(themeMode)
                        }
                    },
                    onUpdateAccentColor = { colorHex ->
                        coroutineScope.launch {
                            userPreferencesRepository.setAccentColorHex(colorHex)
                        }
                    },
                    onUpdateDefaultAlertsEnabled = { enabled ->
                        coroutineScope.launch {
                            userPreferencesRepository.setDefaultAlertsEnabled(enabled)
                        }
                    },
                    onUpdateDefaultAlertStart = { enabled ->
                        coroutineScope.launch {
                            userPreferencesRepository.setDefaultAlertStart(enabled)
                        }
                    },
                    onUpdateDefaultAlertEnd = { enabled ->
                        coroutineScope.launch {
                            userPreferencesRepository.setDefaultAlertEnd(enabled)
                        }
                    },
                    onUpdateDefaultAlertBefore15 = { enabled ->
                        coroutineScope.launch {
                            userPreferencesRepository.setDefaultAlertBeforeMinutes(if (enabled) 15 else null)
                        }
                    },
                    onUpdateAllDayAlertEnabled = { enabled ->
                        coroutineScope.launch {
                            userPreferencesRepository.setAllDayAlertEnabled(enabled)
                            onRequestAlarmSync()
                        }
                    },
                    onUpdateAllDayAlertMinute = { minute ->
                        coroutineScope.launch {
                            userPreferencesRepository.setAllDayAlertMinuteOfDay(minute)
                            onRequestAlarmSync()
                        }
                    },
                    onUpdateAlarmSnoozeMinutes = { minutes ->
                        coroutineScope.launch {
                            userPreferencesRepository.setAlarmSnoozeMinutes(minutes)
                        }
                    },
                    onUpdateWidgetTodayOnly = { enabled ->
                        coroutineScope.launch {
                            userPreferencesRepository.setWidgetTodayOnly(enabled)
                            WidgetRefreshManager.requestCoalescedRefresh(context.applicationContext)
                        }
                    },
                    onUpdateCalendarImportEnabled = { enabled ->
                        coroutineScope.launch {
                            userPreferencesRepository.setCalendarImportEnabled(enabled)
                            timelineViewModel.refreshCalendarEvents()
                        }
                    },
                    onUpdateSelectedCalendarIds = { ids ->
                        coroutineScope.launch {
                            userPreferencesRepository.setSelectedCalendarIds(ids)
                            timelineViewModel.refreshCalendarEvents()
                        }
                    },
                    onRefreshCalendarEvents = {
                        timelineViewModel.refreshCalendarEvents()
                    },
                    onResetDurationPresets = {
                        coroutineScope.launch {
                            userPreferencesRepository.setDurationPresetsCsv(DurationPresets.DEFAULT_CSV)
                        }
                    },
                    onExportBackupJson = {
                        LocalBackupManager.exportBackupJson(
                            database = database,
                            userPreferencesRepository = userPreferencesRepository
                        )
                    },
                    onImportBackup = { backup ->
                        LocalBackupManager.importBackup(
                            backup = backup,
                            database = database,
                            userPreferencesRepository = userPreferencesRepository,
                            onCancelStaleAlarms = onCancelStaleAlarms,
                            onReconcileAlarms = onReconcileAlarmsNow
                        )
                    },
                    onRefreshAlarms = onRequestAlarmSync
                )
            }
        }
    }

    val activeTaskDetails = observedActionTask
    if (actionTaskId != null && activeTaskDetails != null) {
        TaskActionSheet(
            details = activeTaskDetails,
            onToggleTaskComplete = {
                timelineViewModel.toggleTaskCompleted(
                    taskId = activeTaskDetails.task.id,
                    currentlyCompleted = activeTaskDetails.task.isCompleted
                )
            },
            onToggleSubtask = { subtaskId, isCompleted ->
                timelineViewModel.toggleSubtaskCompleted(
                    subtaskId = subtaskId,
                    currentlyCompleted = isCompleted
                )
            },
            onEdit = {
                editorRequest = TaskEditorLaunchRequest.Edit(taskId = activeTaskDetails.task.id)
            },
            onDuplicate = {
                timelineViewModel.duplicateTask(activeTaskDetails.task.id)
            },
            onDelete = {
                val isRecurringSeries =
                    activeTaskDetails.task.recurrenceSeriesId != null &&
                        activeTaskDetails.task.dateEpochDay != null &&
                        RecurrenceEngine.isRecurring(activeTaskDetails.task.recurrenceRule)
                if (isRecurringSeries) {
                    pendingRecurringDeleteTaskId = activeTaskDetails.task.id
                } else {
                    timelineViewModel.deleteTaskWithUndo(activeTaskDetails.task.id)
                }
            },
            onDismiss = { actionTaskId = null }
        )
    }

    val deleteTargetId = pendingRecurringDeleteTaskId
    if (deleteTargetId != null) {
        RecurrenceScopeDialog(
            title = "Delete recurring task?",
            subtitle = "Choose whether to remove only this occurrence or this and all future ones.",
            isDestructive = true,
            onSelectScope = { scope ->
                timelineViewModel.deleteTaskWithScope(deleteTargetId, scope)
            },
            onDismiss = { pendingRecurringDeleteTaskId = null }
        )
    }

    val calendarEvent = activeCalendarEvent
    if (calendarEvent != null) {
        CalendarEventActionSheet(
            event = calendarEvent,
            onCalendarAppNotFound = {
                coroutineScope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = "No calendar app found on this device",
                        duration = SnackbarDuration.Short
                    )
                }
            },
            onDismiss = { activeCalendarEvent = null }
        )
    }

    val currentEditorRequest = editorRequest
    if (currentEditorRequest != null) {
        TaskEditorScreen(
            request = currentEditorRequest,
            viewModel = taskEditorViewModel,
            onDismiss = { editorRequest = null }
        )
    }
    }
}
