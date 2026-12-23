package com.habit.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Bed
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.FreeBreakfast
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.LocalLaundryService
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.SoupKitchen
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector

enum class TaskIconCategory(val displayName: String) {
    ROUTINE("Routine"),
    STUDY("Study"),
    WORK("Work"),
    HEALTH("Health"),
    FOOD("Food"),
    LEISURE("Leisure"),
    CHORES("Chores"),
    SLEEP("Sleep")
}

data class TaskIconSpec(
    val key: String,
    val label: String,
    val category: TaskIconCategory,
    val icon: ImageVector
)

/**
 * Single icon registry mapping `iconKey` -> Material Icons Extended [ImageVector].
 * Designed so icons can later be swapped to custom vector assets in one file.
 */
object TaskIcons {

    const val DEFAULT_KEY = "task"

    val all: List<TaskIconSpec> = listOf(
        // Routine (5)
        TaskIconSpec("task", "Task", TaskIconCategory.ROUTINE, Icons.Rounded.TaskAlt),
        TaskIconSpec("morning", "Morning", TaskIconCategory.ROUTINE, Icons.Rounded.WbSunny),
        TaskIconSpec("alarm", "Alarm", TaskIconCategory.ROUTINE, Icons.Rounded.Alarm),
        TaskIconSpec("calendar", "Schedule", TaskIconCategory.ROUTINE, Icons.Rounded.CalendarToday),
        TaskIconSpec("repeat", "Habit", TaskIconCategory.ROUTINE, Icons.Rounded.Repeat),

        // Study (5)
        TaskIconSpec("study", "Study", TaskIconCategory.STUDY, Icons.AutoMirrored.Rounded.MenuBook),
        TaskIconSpec("school", "Class", TaskIconCategory.STUDY, Icons.Rounded.School),
        TaskIconSpec("notes", "Notes", TaskIconCategory.STUDY, Icons.Rounded.EditNote),
        TaskIconSpec("language", "Language", TaskIconCategory.STUDY, Icons.Rounded.Translate),
        TaskIconSpec("science", "Research", TaskIconCategory.STUDY, Icons.Rounded.Science),

        // Work (5)
        TaskIconSpec("work", "Work", TaskIconCategory.WORK, Icons.Rounded.Work),
        TaskIconSpec("laptop", "Computer", TaskIconCategory.WORK, Icons.Rounded.LaptopMac),
        TaskIconSpec("meeting", "Meeting", TaskIconCategory.WORK, Icons.Rounded.Groups),
        TaskIconSpec("email", "Inbox", TaskIconCategory.WORK, Icons.Rounded.Email),
        TaskIconSpec("code", "Coding", TaskIconCategory.WORK, Icons.Rounded.Code),

        // Health (5)
        TaskIconSpec("workout", "Workout", TaskIconCategory.HEALTH, Icons.Rounded.FitnessCenter),
        TaskIconSpec("run", "Run", TaskIconCategory.HEALTH, Icons.AutoMirrored.Rounded.DirectionsRun),
        TaskIconSpec("walk", "Walk", TaskIconCategory.HEALTH, Icons.AutoMirrored.Rounded.DirectionsWalk),
        TaskIconSpec("water", "Hydrate", TaskIconCategory.HEALTH, Icons.Rounded.WaterDrop),
        TaskIconSpec("meditate", "Meditate", TaskIconCategory.HEALTH, Icons.Rounded.SelfImprovement),

        // Food (5)
        TaskIconSpec("coffee", "Coffee", TaskIconCategory.FOOD, Icons.Rounded.Coffee),
        TaskIconSpec("meal", "Meal", TaskIconCategory.FOOD, Icons.Rounded.Restaurant),
        TaskIconSpec("breakfast", "Breakfast", TaskIconCategory.FOOD, Icons.Rounded.FreeBreakfast),
        TaskIconSpec("cooking", "Cook", TaskIconCategory.FOOD, Icons.Rounded.SoupKitchen),
        TaskIconSpec("grocery", "Groceries", TaskIconCategory.FOOD, Icons.Rounded.ShoppingCart),

        // Leisure (5)
        TaskIconSpec("music", "Music", TaskIconCategory.LEISURE, Icons.Rounded.MusicNote),
        TaskIconSpec("game", "Gaming", TaskIconCategory.LEISURE, Icons.Rounded.SportsEsports),
        TaskIconSpec("movie", "Movie", TaskIconCategory.LEISURE, Icons.Rounded.Movie),
        TaskIconSpec("camera", "Photo", TaskIconCategory.LEISURE, Icons.Rounded.PhotoCamera),
        TaskIconSpec("travel", "Travel", TaskIconCategory.LEISURE, Icons.Rounded.Flight),

        // Chores (5)
        TaskIconSpec("clean", "Clean", TaskIconCategory.CHORES, Icons.Rounded.CleaningServices),
        TaskIconSpec("laundry", "Laundry", TaskIconCategory.CHORES, Icons.Rounded.LocalLaundryService),
        TaskIconSpec("home", "Home", TaskIconCategory.CHORES, Icons.Rounded.Home),
        TaskIconSpec("pet", "Pet Care", TaskIconCategory.CHORES, Icons.Rounded.Pets),
        TaskIconSpec("trash", "Declutter", TaskIconCategory.CHORES, Icons.Rounded.DeleteOutline),

        // Sleep (5)
        TaskIconSpec("sleep", "Sleep", TaskIconCategory.SLEEP, Icons.Rounded.Bedtime),
        TaskIconSpec("bed", "Bedtime", TaskIconCategory.SLEEP, Icons.Rounded.Bed),
        TaskIconSpec("wind_down", "Wind Down", TaskIconCategory.SLEEP, Icons.Rounded.NightsStay),
        TaskIconSpec("dark_mode", "Night", TaskIconCategory.SLEEP, Icons.Rounded.DarkMode),
        TaskIconSpec("snooze", "Rest", TaskIconCategory.SLEEP, Icons.Rounded.Snooze)
    )

    private val byKey: Map<String, TaskIconSpec> = all.associateBy { it.key }

    val byCategory: Map<TaskIconCategory, List<TaskIconSpec>> =
        TaskIconCategory.entries.associateWith { category ->
            all.filter { it.category == category }
        }

    fun resolve(iconKey: String): ImageVector {
        return byKey[iconKey]?.icon ?: Icons.Rounded.TaskAlt
    }

    fun specFor(iconKey: String): TaskIconSpec {
        return byKey[iconKey] ?: byKey.getValue(DEFAULT_KEY)
    }
}
