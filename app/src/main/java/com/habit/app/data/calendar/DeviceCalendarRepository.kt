package com.habit.app.data.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.habit.app.domain.CalendarEventMapper
import com.habit.app.domain.ExternalCalendar
import com.habit.app.domain.ExternalCalendarEvent
import com.habit.app.domain.RawCalendarInstance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class DeviceCalendarRepository(
    context: Context
) {
    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver

    fun hasReadPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED

    suspend fun getAvailableCalendars(): List<ExternalCalendar> = withContext(Dispatchers.IO) {
        if (!hasReadPermission()) return@withContext emptyList()

        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.VISIBLE
        )

        val result = ArrayList<ExternalCalendar>()
        try {
            contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Calendars._ID)
                val nameIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val accountNameIdx = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
                val accountTypeIdx = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)
                val colorIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)
                val visibleIdx = cursor.getColumnIndex(CalendarContract.Calendars.VISIBLE)

                while (cursor.moveToNext()) {
                    if (idIdx < 0) continue
                    val id = cursor.getLong(idIdx)
                    val accountName = if (accountNameIdx >= 0 && !cursor.isNull(accountNameIdx)) {
                        cursor.getString(accountNameIdx).orEmpty()
                    } else {
                        ""
                    }
                    val accountType = if (accountTypeIdx >= 0 && !cursor.isNull(accountTypeIdx)) {
                        cursor.getString(accountTypeIdx).orEmpty()
                    } else {
                        ""
                    }
                    val rawName = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        cursor.getString(nameIdx).orEmpty()
                    } else {
                        ""
                    }
                    val displayName = rawName.trim()
                        .ifBlank { accountName.trim() }
                        .ifBlank { "Calendar" }
                    val colorInt = if (colorIdx >= 0 && !cursor.isNull(colorIdx)) {
                        cursor.getInt(colorIdx)
                    } else {
                        null
                    }
                    val isVisible = if (visibleIdx >= 0 && !cursor.isNull(visibleIdx)) {
                        cursor.getInt(visibleIdx) != 0
                    } else {
                        true
                    }

                    result.add(
                        ExternalCalendar(
                            id = id,
                            displayName = displayName,
                            accountName = accountName.trim(),
                            accountType = accountType.trim(),
                            colorHex = CalendarEventMapper.formatColorHex(colorInt),
                            isVisible = isVisible
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            return@withContext emptyList()
        } catch (_: IllegalArgumentException) {
            return@withContext emptyList()
        }

        result.sortedWith(
            compareBy<ExternalCalendar>(
                { it.accountName.lowercase(Locale.getDefault()) },
                { it.displayName.lowercase(Locale.getDefault()) },
                { it.id }
            )
        )
    }

    suspend fun getEventsForDateRange(
        startDate: LocalDate,
        endDate: LocalDate,
        selectedCalendarIds: Set<Long>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Map<LocalDate, List<ExternalCalendarEvent>> = withContext(Dispatchers.IO) {
        if (!hasReadPermission() || selectedCalendarIds.isEmpty() || endDate.isBefore(startDate)) {
            return@withContext emptyMap()
        }

        // Pad query range in UTC so all-day UTC events and timezone edges are never clipped out.
        val queryStartMillis = startDate.minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val queryEndMillis = endDate.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, queryStartMillis)
        ContentUris.appendId(uriBuilder, queryEndMillis)
        val instancesUri = uriBuilder.build()

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances._ID,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.STATUS,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS
        )

        val sortedIds = selectedCalendarIds.sorted()
        val placeholders = sortedIds.joinToString(separator = ",") { "?" }
        val selection = "${CalendarContract.Instances.CALENDAR_ID} IN ($placeholders)"
        val selectionArgs = sortedIds.map { it.toString() }.toTypedArray()

        val rawInstances = ArrayList<RawCalendarInstance>()
        var needsCalendarFallback = false
        try {
            contentResolver.query(
                instancesUri,
                projection,
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                val eventIdIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val instanceIdIdx = cursor.getColumnIndex(CalendarContract.Instances._ID)
                val calendarIdIdx = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
                val calendarNameIdx = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
                val titleIdx = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val colorIdx = cursor.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)
                val beginIdx = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endIdx = cursor.getColumnIndex(CalendarContract.Instances.END)
                val allDayIdx = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val locationIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                val descriptionIdx = cursor.getColumnIndex(CalendarContract.Instances.DESCRIPTION)
                val statusIdx = cursor.getColumnIndex(CalendarContract.Instances.STATUS)
                val attendeeStatusIdx = cursor.getColumnIndex(CalendarContract.Instances.SELF_ATTENDEE_STATUS)

                while (cursor.moveToNext()) {
                    if (eventIdIdx < 0 || calendarIdIdx < 0 || beginIdx < 0 || endIdx < 0) continue

                    val calendarId = cursor.getLong(calendarIdIdx)

                    val rawCalendarName = if (calendarNameIdx >= 0 && !cursor.isNull(calendarNameIdx)) {
                        cursor.getString(calendarNameIdx).orEmpty()
                    } else {
                        ""
                    }
                    val colorInt = if (colorIdx >= 0 && !cursor.isNull(colorIdx)) {
                        cursor.getInt(colorIdx)
                    } else {
                        null
                    }
                    val colorHex = if (colorInt != null && colorInt != 0) {
                        CalendarEventMapper.formatColorHex(colorInt)
                    } else {
                        ""
                    }
                    if (rawCalendarName.isBlank() || colorHex.isEmpty()) {
                        needsCalendarFallback = true
                    }

                    val instanceId = if (instanceIdIdx >= 0 && !cursor.isNull(instanceIdIdx)) {
                        cursor.getLong(instanceIdIdx)
                    } else {
                        0L
                    }

                    rawInstances.add(
                        RawCalendarInstance(
                            eventId = cursor.getLong(eventIdIdx),
                            instanceId = instanceId,
                            calendarId = calendarId,
                            calendarName = rawCalendarName,
                            title = if (titleIdx >= 0 && !cursor.isNull(titleIdx)) {
                                cursor.getString(titleIdx).orEmpty()
                            } else {
                                ""
                            },
                            colorHex = colorHex,
                            beginMillis = cursor.getLong(beginIdx),
                            endMillis = cursor.getLong(endIdx),
                            allDay = allDayIdx >= 0 && !cursor.isNull(allDayIdx) && cursor.getInt(allDayIdx) != 0,
                            location = if (locationIdx >= 0 && !cursor.isNull(locationIdx)) {
                                cursor.getString(locationIdx).orEmpty()
                            } else {
                                ""
                            },
                            description = if (descriptionIdx >= 0 && !cursor.isNull(descriptionIdx)) {
                                cursor.getString(descriptionIdx).orEmpty()
                            } else {
                                ""
                            },
                            status = if (statusIdx >= 0 && !cursor.isNull(statusIdx)) {
                                cursor.getInt(statusIdx)
                            } else {
                                CalendarContract.Events.STATUS_CONFIRMED
                            },
                            selfAttendeeStatus = if (attendeeStatusIdx >= 0 && !cursor.isNull(attendeeStatusIdx)) {
                                cursor.getInt(attendeeStatusIdx)
                            } else {
                                CalendarContract.Attendees.ATTENDEE_STATUS_NONE
                            }
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            return@withContext emptyMap()
        } catch (_: IllegalArgumentException) {
            return@withContext emptyMap()
        }

        if (needsCalendarFallback && rawInstances.isNotEmpty()) {
            val calendarsById = getAvailableCalendars().associateBy { it.id }
            for (index in rawInstances.indices) {
                val raw = rawInstances[index]
                val needsName = raw.calendarName.isBlank()
                val needsColor = raw.colorHex.isEmpty()
                if (needsName || needsColor) {
                    val fallbackCalendar = calendarsById[raw.calendarId]
                    rawInstances[index] = raw.copy(
                        calendarName = if (needsName) {
                            fallbackCalendar?.displayName ?: "Calendar"
                        } else {
                            raw.calendarName
                        },
                        colorHex = if (needsColor) {
                            fallbackCalendar?.colorHex ?: CalendarEventMapper.DEFAULT_CALENDAR_COLOR_HEX
                        } else {
                            raw.colorHex
                        }
                    )
                }
            }
        }

        CalendarEventMapper.mapRawInstancesToDateRange(
            rawInstances = rawInstances,
            startDate = startDate,
            endDate = endDate,
            zoneId = zoneId
        )
    }

    fun observeCalendarChanges(): Flow<Unit> = callbackFlow {
        if (!hasReadPermission()) {
            awaitClose { }
            return@callbackFlow
        }

        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }

        val registered = try {
            contentResolver.registerContentObserver(
                CalendarContract.Events.CONTENT_URI,
                true,
                observer
            )
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }

        awaitClose {
            if (registered) {
                try {
                    contentResolver.unregisterContentObserver(observer)
                } catch (_: IllegalArgumentException) {
                    // Already unregistered or provider unavailable.
                }
            }
        }
    }
}
