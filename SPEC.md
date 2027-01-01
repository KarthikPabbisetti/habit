# Habit — Offline Visual Day Planner (SPEC.md)

## 1. Core Identity & Hard Rules (DO NOT VIOLATE)
- App Name: `Habit` | Package: `com.habit.app` | Min SDK: 26 | JDK: 17.
- 100% offline Android app. ZERO internet permission, ZERO analytics, ZERO ads, ZERO accounts, ZERO paywalls.
- Every Pro feature from Structured (Recurrence, Multiple Alerts, All-Day Alerts, Custom Colors, Default Alerts) is unlocked and free.
- Permanently excluded: AI tab, Energy Monitor, Share/Waitlist, Cloud sync, Social/Blog links.
- Optional read-only Calendar Import: reads local and system-synced calendars (Google Calendar, Outlook, local phone calendars) directly from Android's `CalendarContract` provider using `READ_CALENDAR`, requested only when the user enables Calendar Import in Settings. ZERO `INTERNET` or `WRITE_CALENDAR` permission.
- Tech Stack: Kotlin, Jetpack Compose (Material 3), Navigation Compose, Room 2.8.5 (KSP, NOT Room 3.0), DataStore Preferences, AlarmManager (rolling 48-hour alert scheduling window), WorkManager.
- UI Invariant: Every sticky bottom button, FAB, and ModalBottomSheet MUST apply `Modifier.navigationBarsPadding()` and `Modifier.imePadding()` so nothing collides with Android's 3-button navigation bar.
- Database Invariant: Room Schema v1 below is LOCKED. Do not add, rename, or drop columns/tables without explicit permission.
- Architecture: Clean MVVM (`data/db`, `data/prefs`, `data/repo`, `domain`, `ui/theme`, `ui/components`, `ui/screens/*`).
- Verification Rule: After every phase, run `./gradlew testDebugUnitTest assembleDebug` and fix all errors before finishing.

## 2. Design System Tokens
- Light Canvas: `#F4F4F6` | Surface Card: `#FFFFFF` | Subtle Pill/Badge: `#EAEAEF`
- Dark Canvas: `#111214` | Dark Surface Card: `#1C1D21` | Dark Subtle Pill: `#2A2C32`
- Default Primary Accent (Coral): `#F29F97` | Slate Blue (Sleep): `#6685A4`
- 9 Built-in Task Colors:
  `#F29F97` (Coral), `#F6A477` (Peach), `#E5AE0D` (Mustard), `#82B965` (Sage),
  `#6685A4` (Slate), `#1A8B64` (Emerald), `#8E4463` (Plum), `#2E5278` (Navy), `#1A1A1A` (Charcoal)
- Bottom Navigation: Exactly 3 tabs — `Inbox` (with unread count badge), `Timeline`, `Settings`.
- Icons: All task icons come from a single registry `ui/components/TaskIcons.kt` mapping `iconKey: String` -> `ImageVector` (Material Icons Extended), so icons can be swapped to custom SVGs later in one file.

## 3. Room Schema v1 (LOCKED)
Database: `AppDatabase` (`version = 1`, `exportSchema = true`)

1. `tasks`
   - `id: Long` (PK, autoGenerate = true)
   - `title: String`
   - `iconKey: String` (default `"task"`)
   - `colorHex: String` (default `"#F29F97"`)
   - `dateEpochDay: Long?` (`null` = Inbox task)
   - `startMinuteOfDay: Int?` (`0..1439`; `null` with non-null `dateEpochDay` = All-Day task)
   - `durationMinutes: Int` (default `30`, min `1`)
   - `isCompleted: Boolean` (default `false`)
   - `notes: String` (default `""`)
   - `recurrenceRule: String` (`"ONCE"`, `"DAILY"`, `"WEEKLY"`, `"MONTHLY"`)
   - `recurrenceSeriesId: String?` (UUID shared by recurring instances)
   - `isSystemAnchor: Boolean` (default `false`; true for Rise & Shine / Wind Down)
   - `createdAtMillis: Long`

2. `subtasks`
   - `id: Long` (PK, autoGenerate = true)
   - `taskId: Long` (FK -> `tasks.id`, `ON DELETE CASCADE`, indexed)
   - `title: String`
   - `isCompleted: Boolean` (default `false`)
   - `sortOrder: Int`

3. `task_alerts`
   - `id: Long` (PK, autoGenerate = true)
   - `taskId: Long` (FK -> `tasks.id`, `ON DELETE CASCADE`, indexed)
   - `triggerType: String` (`"AT_START"`, `"AT_END"`, `"BEFORE_START"`)
   - `offsetMinutes: Int` (0 for AT_START/AT_END; e.g., 15 for BEFORE_START)
   - `useAlarmSound: Boolean` (default `false`)

4. `scheduled_alert_logs`
   - `requestCode: Int` (PK)
   - `taskId: Long` (indexed)
   - `taskTitle: String`
   - `triggerAtMillis: Long`
   - `label: String` (e.g., "At start of task", "15m before start", "All-Day Alert")
   - `wasFired: Boolean` (default `false`)

## 4. DataStore Preferences (`UserPreferences`)
- `onboardingCompleted: Boolean` (default `false`)
- `wakeUpMinuteOfDay: Int` (default `480` = 08:00 AM)
- `sleepMinuteOfDay: Int` (default `1320` = 10:00 PM)
- `accentColorHex: String` (default `"#F29F97"`)
- `themeMode: String` (`"SYSTEM"`, `"LIGHT"`, `"DARK"`)
- `durationPresetsCsv: String` (default `"1,15,30,45,60,90"`)
- `defaultAlertsEnabled: Boolean` (default `true`)
- `defaultAlertStart: Boolean` (default `true`)
- `defaultAlertEnd: Boolean` (default `false`)
- `defaultAlertBeforeMinutes: Int?` (default `null`, e.g., `15`)
- `allDayAlertEnabled: Boolean` (default `true`)
- `allDayAlertMinuteOfDay: Int` (default `540` = 09:00 AM)
- `calendarImportEnabled: Boolean` (default `false`)
- `selectedCalendarIdsCsv: String` (default `""`)
