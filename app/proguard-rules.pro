# Habit (com.habit.app) Release R8/ProGuard Rules

# Room database, DAOs, and entities
-keep class com.habit.app.data.db.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# Keep BroadcastReceivers and WorkManager Workers referenced by manifest / reflection
-keep class com.habit.app.data.alarm.TaskAlarmReceiver { *; }
-keep class com.habit.app.data.alarm.BootRescheduleReceiver { *; }
-keep class com.habit.app.data.alarm.MidnightMaintenanceWorker { *; }
-keep class com.habit.app.widget.TodayTimelineWidgetReceiver { *; }
-keep class com.habit.app.widget.WidgetBoundaryReceiver { *; }

# Glance AppWidget session & preferences
-keep class androidx.glance.appwidget.** { *; }
-dontwarn androidx.glance.**
