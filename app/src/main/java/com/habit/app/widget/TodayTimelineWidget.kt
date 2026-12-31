package com.habit.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.unit.ColorProvider as GlanceColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.habit.app.HabitApplication
import com.habit.app.MainActivity
import com.habit.app.domain.WidgetEmptyState
import com.habit.app.domain.WidgetSnapshot
import com.habit.app.domain.WidgetSnapshotBuilder
import com.habit.app.domain.WidgetTaskEntry
import com.habit.app.ui.theme.HabitPalette
import com.habit.app.ui.theme.contrastingForeground
import com.habit.app.ui.theme.parseHexColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Single clean absolute-time Today widget powered by Jetpack Glance.
 * Never uses a live-ticking `Chronometer` seconds countdown.
 */
class TodayTimelineWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as HabitApplication
        val container = app.container
        val today = LocalDate.now()
        val nowTime = LocalTime.now()
        val currentMinute = nowTime.hour * 60 + nowTime.minute
        val prefs = container.userPreferencesRepository.preferencesFlow.first()
        val tasks = container.database.taskDao().getTasksWithDetailsInRange(
            startEpochDay = today.toEpochDay() - 1L,
            endEpochDay = today.toEpochDay()
        )
        val snapshot = WidgetSnapshotBuilder.build(
            todayEpochDay = today.toEpochDay(),
            tasks = tasks,
            currentMinuteOfDay = currentMinute,
            widgetTodayOnly = prefs.widgetTodayOnly,
            maxUpNext = WidgetSnapshotBuilder.DEFAULT_MAX_UP_NEXT
        )

        WidgetRefreshManager.scheduleNextBoundaryRefresh(
            context = context,
            today = today,
            nextBoundaryMinuteOfDay = snapshot.nextBoundaryMinuteOfDay
        )

        provideContent {
            GlanceTheme {
                TodayWidgetContent(
                    context = context,
                    snapshot = snapshot,
                    accentColorHex = prefs.accentColorHex
                )
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_QUICK_ADD = "com.habit.app.EXTRA_OPEN_QUICK_ADD"
        const val EXTRA_OPEN_TIMELINE = "com.habit.app.EXTRA_OPEN_TIMELINE"
    }
}

class TodayTimelineWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayTimelineWidget()
}

class WidgetBoundaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                WidgetRefreshManager.refreshNow(context)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Coalesces widget refreshes with a 300ms debounce so bulk shifts/restores emit only
 * one Glance update, and optionally schedules a single non-exact `setAndAllowWhileIdle`
 * refresh at the next task start/end boundary without requiring exact alarm privileges.
 */
object WidgetRefreshManager {
    private const val DEBOUNCE_MILLIS = 300L
    private const val BOUNDARY_REQUEST_CODE = 1_990_001

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pendingRefreshJob: Job? = null

    fun requestCoalescedRefresh(context: Context) {
        val appContext = context.applicationContext
        synchronized(this) {
            pendingRefreshJob?.cancel()
            pendingRefreshJob = scope.launch {
                delay(DEBOUNCE_MILLIS)
                refreshNow(appContext)
            }
        }
    }

    suspend fun refreshNow(context: Context) {
        try {
            TodayTimelineWidget().updateAll(context.applicationContext)
        } catch (_: Exception) {
            // Silently ignore if no widget instances are placed or launcher is unavailable.
        }
    }

    fun scheduleNextBoundaryRefresh(
        context: Context,
        today: LocalDate,
        nextBoundaryMinuteOfDay: Int?
    ) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(appContext, WidgetBoundaryReceiver::class.java)

        val zone = ZoneId.systemDefault()
        var triggerMillis = WidgetSnapshotBuilder.computeNextBoundaryRefreshMillis(
            today = today,
            nextBoundaryMinuteOfDay = nextBoundaryMinuteOfDay,
            zoneId = zone
        )
        if (triggerMillis <= System.currentTimeMillis() + 1_000L) {
            triggerMillis = WidgetSnapshotBuilder.computeNextBoundaryRefreshMillis(
                today = today,
                nextBoundaryMinuteOfDay = null,
                zoneId = zone
            )
        }

        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            BOUNDARY_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Strictly non-exact: never requires SCHEDULE_EXACT_ALARM for a home-screen widget.
        alarmManager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            triggerMillis,
            pendingIntent
        )
    }
}

@Composable
private fun TodayWidgetContent(
    context: Context,
    snapshot: WidgetSnapshot,
    accentColorHex: String
) {
    val cardBg = ColorProvider(
        day = HabitPalette.LightSurfaceCard,
        night = HabitPalette.DarkSurfaceCard
    )
    val pillBg = ColorProvider(
        day = HabitPalette.LightSubtlePill,
        night = HabitPalette.DarkSubtlePill
    )
    val textPrimary = ColorProvider(
        day = HabitPalette.LightTextPrimary,
        night = HabitPalette.DarkTextPrimary
    )
    val textSecondary = ColorProvider(
        day = HabitPalette.LightTextSecondary,
        night = HabitPalette.DarkTextSecondary
    )
    val resolvedAccent = parseHexColor(accentColorHex, HabitPalette.DefaultAccent)
    val accentBg = ColorProvider(
        day = resolvedAccent,
        night = resolvedAccent
    )
    val resolvedOnAccent = contrastingForeground(resolvedAccent)
    val onAccent = ColorProvider(
        day = resolvedOnAccent,
        night = resolvedOnAccent
    )

    val openTimelineIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(TodayTimelineWidget.EXTRA_OPEN_TIMELINE, true)
    }
    val openQuickAddIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(TodayTimelineWidget.EXTRA_OPEN_QUICK_ADD, true)
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(cardBg)
            .cornerRadius(20.dp)
            .padding(14.dp)
            .clickable(actionStartActivity(openTimelineIntent))
    ) {
        // Header: HABIT + Today + "+ Add" deep link
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "HABIT",
                style = TextStyle(
                    color = accentBg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = "Today",
                style = TextStyle(
                    color = textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                ),
                modifier = GlanceModifier.defaultWeight()
            )
            Box(
                modifier = GlanceModifier
                    .background(accentBg)
                    .cornerRadius(999.dp)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .clickable(actionStartActivity(openQuickAddIntent)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "+ Add",
                    style = TextStyle(
                        color = onAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(10.dp))

        when {
            snapshot.emptyState == WidgetEmptyState.ALL_DONE_TODAY -> {
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .defaultWeight(),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = "All done for today",
                        style = TextStyle(
                            color = textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }

            snapshot.emptyState == WidgetEmptyState.NO_TIMED_TASKS_TODAY -> {
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .defaultWeight(),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = "No timed tasks left today",
                        style = TextStyle(
                            color = textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }

            else -> {
                val activeTask = snapshot.nowTask
                if (activeTask != null) {
                    Text(
                        text = "NOW",
                        style = TextStyle(
                            color = accentBg,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Spacer(modifier = GlanceModifier.height(4.dp))
                    WidgetTaskRow(
                        entry = activeTask,
                        rowBg = pillBg,
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        boldTitle = true
                    )
                    if (snapshot.upNextTasks.isNotEmpty()) {
                        Spacer(modifier = GlanceModifier.height(8.dp))
                    }
                }

                if (snapshot.upNextTasks.isNotEmpty()) {
                    Text(
                        text = "UP NEXT",
                        style = TextStyle(
                            color = textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Spacer(modifier = GlanceModifier.height(4.dp))
                    snapshot.upNextTasks.forEachIndexed { idx, entry ->
                        WidgetTaskRow(
                            entry = entry,
                            rowBg = null,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            boldTitle = false
                        )
                        if (idx < snapshot.upNextTasks.lastIndex) {
                            Spacer(modifier = GlanceModifier.height(4.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetTaskRow(
    entry: WidgetTaskEntry,
    rowBg: GlanceColorProvider?,
    textPrimary: GlanceColorProvider,
    textSecondary: GlanceColorProvider,
    boldTitle: Boolean
) {
    val swatchColor = parseHexColor(entry.colorHex, HabitPalette.DefaultAccent)
    val dotProvider = ColorProvider(day = swatchColor, night = swatchColor)

    val baseModifier = GlanceModifier
        .fillMaxWidth()
        .let { mod ->
            if (rowBg != null) {
                mod.background(rowBg).cornerRadius(10.dp).padding(horizontal = 8.dp, vertical = 6.dp)
            } else {
                mod.padding(horizontal = 2.dp, vertical = 2.dp)
            }
        }

    Row(
        modifier = baseModifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = GlanceModifier
                .width(8.dp)
                .height(8.dp)
                .background(dotProvider)
                .cornerRadius(999.dp)
        ) {}
        Spacer(modifier = GlanceModifier.width(8.dp))
        Text(
            text = entry.title,
            style = TextStyle(
                color = textPrimary,
                fontSize = 12.sp,
                fontWeight = if (boldTitle) FontWeight.Bold else FontWeight.Medium
            ),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight()
        )
        Spacer(modifier = GlanceModifier.width(8.dp))
        Text(
            text = entry.timeWindowLabel,
            style = TextStyle(
                color = textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1
        )
    }
}
