package com.habit.app.domain

enum class OemBatteryProfile {
    XIAOMI,
    SAMSUNG,
    OPPO_ONEPLUS_REALME,
    GENERIC
}

data class OemBatteryGuidance(
    val title: String,
    val steps: List<String>
)

data class ReminderHealthStatus(
    val notificationsGranted: Boolean,
    val exactAlarmsAllowed: Boolean,
    val batteryUnrestricted: Boolean
) {
    val healthyCount: Int
        get() = listOf(notificationsGranted, exactAlarmsAllowed, batteryUnrestricted).count { it }

    val totalChecks: Int
        get() = 3

    val allHealthy: Boolean
        get() = healthyCount == totalChecks

    val summaryLabel: String
        get() = if (allHealthy) {
            "All $totalChecks checks passing"
        } else {
            "$healthyCount of $totalChecks checks ready"
        }
}

/**
 * Pure, unit-testable helper providing honest `Build.MANUFACTURER`-aware battery
 * reliability guidance using only standard Android Settings flows.
 */
object ReminderHealthAdvisor {

    fun detectOemProfile(manufacturer: String?): OemBatteryProfile {
        val normalized = manufacturer.orEmpty().trim().lowercase()
        return when {
            normalized.contains("xiaomi") ||
                normalized.contains("redmi") ||
                normalized.contains("poco") -> OemBatteryProfile.XIAOMI

            normalized.contains("samsung") -> OemBatteryProfile.SAMSUNG

            normalized.contains("oppo") ||
                normalized.contains("realme") ||
                normalized.contains("oneplus") -> OemBatteryProfile.OPPO_ONEPLUS_REALME

            else -> OemBatteryProfile.GENERIC
        }
    }

    fun guidanceFor(profile: OemBatteryProfile): OemBatteryGuidance = when (profile) {
        OemBatteryProfile.XIAOMI -> OemBatteryGuidance(
            title = "Xiaomi / Redmi / POCO (MIUI / HyperOS)",
            steps = listOf(
                "App Info -> Battery saver -> No restrictions.",
                "App Info -> Enable Autostart so reminders recover after reboot.",
                "Recents -> Long-press Habit -> Tap the padlock icon to keep it from being cleared."
            )
        )

        OemBatteryProfile.SAMSUNG -> OemBatteryGuidance(
            title = "Samsung One UI",
            steps = listOf(
                "App Info -> Battery -> Unrestricted.",
                "Settings -> Device care -> Battery -> Background usage limits -> Add Habit to Never sleeping apps."
            )
        )

        OemBatteryProfile.OPPO_ONEPLUS_REALME -> OemBatteryGuidance(
            title = "OPPO / Realme / OnePlus",
            steps = listOf(
                "App Info -> Battery usage -> Allow background activity.",
                "App Info -> Enable Auto-launch so reminders resume after reboot."
            )
        )

        OemBatteryProfile.GENERIC -> OemBatteryGuidance(
            title = "Background Reliability",
            steps = listOf(
                "App Info -> Battery -> Set to Unrestricted so Doze mode does not defer reminders.",
                "Habit posts standard Android reminders and respects your mute and Do Not Disturb settings."
            )
        )
    }
}
