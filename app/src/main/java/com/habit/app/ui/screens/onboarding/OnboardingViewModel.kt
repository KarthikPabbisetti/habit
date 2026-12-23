package com.habit.app.ui.screens.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.habit.app.data.prefs.UserPreferences
import com.habit.app.data.prefs.UserPreferencesRepository
import com.habit.app.data.repo.TaskRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val currentStep: Int = 0,
    val wakeUpMinuteOfDay: Int = UserPreferences.DEFAULT_WAKE_UP_MINUTE,
    val sleepMinuteOfDay: Int = UserPreferences.DEFAULT_SLEEP_MINUTE,
    val isCompleting: Boolean = false
) {
    companion object {
        const val STEP_WAKE_UP = 0
        const val STEP_SLEEP = 1
        const val STEP_NOTIFICATIONS = 2
        const val TOTAL_STEPS = 3
    }
}

class OnboardingViewModel(
    private val taskRepository: TaskRepository,
    private val userPreferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    fun selectWakeUpMinute(minuteOfDay: Int) {
        _uiState.update { it.copy(wakeUpMinuteOfDay = minuteOfDay.coerceIn(0, 1439)) }
    }

    fun selectSleepMinute(minuteOfDay: Int) {
        _uiState.update { it.copy(sleepMinuteOfDay = minuteOfDay.coerceIn(0, 1439)) }
    }

    fun goNext() {
        _uiState.update { state ->
            state.copy(
                currentStep = (state.currentStep + 1).coerceAtMost(OnboardingUiState.STEP_NOTIFICATIONS)
            )
        }
    }

    fun goBack() {
        _uiState.update { state ->
            state.copy(
                currentStep = (state.currentStep - 1).coerceAtLeast(OnboardingUiState.STEP_WAKE_UP)
            )
        }
    }

    fun completeOnboarding() {
        val current = _uiState.value
        if (current.isCompleting) return

        _uiState.update { it.copy(isCompleting = true) }
        viewModelScope.launch {
            try {
                taskRepository.seedSystemAnchorsIfNeeded(
                    wakeUpMinuteOfDay = current.wakeUpMinuteOfDay,
                    sleepMinuteOfDay = current.sleepMinuteOfDay
                )
                userPreferencesRepository.completeOnboarding(
                    wakeUpMinuteOfDay = current.wakeUpMinuteOfDay,
                    sleepMinuteOfDay = current.sleepMinuteOfDay
                )
            } finally {
                _uiState.update { it.copy(isCompleting = false) }
            }
        }
    }

    class Factory(
        private val taskRepository: TaskRepository,
        private val userPreferencesRepository: UserPreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(OnboardingViewModel::class.java)) {
                return OnboardingViewModel(taskRepository, userPreferencesRepository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
