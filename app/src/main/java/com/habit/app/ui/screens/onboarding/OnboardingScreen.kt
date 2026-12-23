package com.habit.app.ui.screens.onboarding

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.habit.app.domain.TimeFormatting
import com.habit.app.ui.components.TimeWheelPicker
import com.habit.app.ui.theme.HabitPalette
import com.habit.app.ui.theme.HabitTheme
import com.habit.app.ui.theme.contrastingForeground

@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.completeOnboarding()
    }

    val onAllowNotifications = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val alreadyGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (alreadyGranted) {
                viewModel.completeOnboarding()
            } else {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            viewModel.completeOnboarding()
        }
    }

    val colors = HabitTheme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
    ) {
        OnboardingTopBar(
            currentStep = uiState.currentStep,
            totalSteps = OnboardingUiState.TOTAL_STEPS,
            activeColor = if (uiState.currentStep == OnboardingUiState.STEP_SLEEP) {
                HabitPalette.SleepSlate
            } else {
                HabitPalette.DefaultAccent
            },
            onBack = viewModel::goBack
        )

        AnimatedContent(
            targetState = uiState.currentStep,
            transitionSpec = {
                val forward = targetState > initialState
                val slideIn = slideInHorizontally(tween(260)) { width ->
                    if (forward) width / 3 else -width / 3
                } + fadeIn(tween(220))
                val slideOut = slideOutHorizontally(tween(260)) { width ->
                    if (forward) -width / 3 else width / 3
                } + fadeOut(tween(180))
                slideIn togetherWith slideOut
            },
            label = "onboarding_step_transition",
            modifier = Modifier.weight(1f)
        ) { step ->
            when (step) {
                OnboardingUiState.STEP_WAKE_UP -> {
                    val wakeUpSlots = remember { TimeFormatting.buildWakeUpTimeSlots() }
                    TimePickerStep(
                        icon = Icons.Rounded.WbSunny,
                        accentColor = HabitPalette.DefaultAccent,
                        title = "When Do You Usually Wake Up?",
                        subtitle = "We'll place a gentle Rise and Shine anchor to kick off each day.",
                        minutes = wakeUpSlots,
                        selectedMinute = uiState.wakeUpMinuteOfDay,
                        onMinuteSelected = viewModel::selectWakeUpMinute,
                        buttonLabel = "Continue",
                        onContinue = viewModel::goNext
                    )
                }

                OnboardingUiState.STEP_SLEEP -> {
                    val sleepSlots = remember { TimeFormatting.buildSleepTimeSlots() }
                    TimePickerStep(
                        icon = Icons.Rounded.Bedtime,
                        accentColor = HabitPalette.SleepSlate,
                        title = "When Do You Usually Sleep?",
                        subtitle = "We'll set a calm Wind Down anchor so your evenings stay restorative.",
                        minutes = sleepSlots,
                        selectedMinute = uiState.sleepMinuteOfDay,
                        onMinuteSelected = viewModel::selectSleepMinute,
                        buttonLabel = "Continue",
                        onContinue = viewModel::goNext
                    )
                }

                else -> {
                    NotificationsStep(
                        accentColor = HabitPalette.DefaultAccent,
                        isCompleting = uiState.isCompleting,
                        onAllowNotifications = onAllowNotifications,
                        onSkip = viewModel::completeOnboarding
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingTopBar(
    currentStep: Int,
    totalSteps: Int,
    activeColor: Color,
    onBack: () -> Unit
) {
    val colors = HabitTheme.colors

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .height(48.dp)
    ) {
        if (currentStep > 0) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.textPrimary
                )
            }
        }

        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(totalSteps) { index ->
                val isActive = index == currentStep
                val isDone = index < currentStep
                Box(
                    modifier = Modifier
                        .height(6.dp)
                        .width(if (isActive) 28.dp else 10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            when {
                                isActive -> activeColor
                                isDone -> activeColor.copy(alpha = 0.45f)
                                else -> colors.subtlePill
                            }
                        )
                )
            }
        }
    }
}

@Composable
private fun TimePickerStep(
    icon: ImageVector,
    accentColor: Color,
    title: String,
    subtitle: String,
    minutes: List<Int>,
    selectedMinute: Int,
    onMinuteSelected: (Int) -> Unit,
    buttonLabel: String,
    onContinue: () -> Unit
) {
    val colors = HabitTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(32.dp)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = colors.textPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(modifier = Modifier.weight(1f))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surfaceCard,
            shape = RoundedCornerShape(28.dp)
        ) {
            TimeWheelPicker(
                minutes = minutes,
                selectedMinute = selectedMinute,
                onMinuteSelected = onMinuteSelected,
                pillColor = accentColor,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = onContinue,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = accentColor,
                contentColor = contrastingForeground(accentColor)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 20.dp)
                .heightIn(min = 54.dp)
        ) {
            Text(
                text = buttonLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

@Composable
private fun NotificationsStep(
    accentColor: Color,
    isCompleting: Boolean,
    onAllowNotifications: () -> Unit,
    onSkip: () -> Unit
) {
    val colors = HabitTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.weight(1f))

        NotificationBellIllustration(accentColor = accentColor)

        Spacer(modifier = Modifier.height(32.dp))

        Text(
            text = "Never Miss A Task!",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.textPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Get gentle offline reminders when tasks start, end, or approach. No accounts, no tracking — everything stays on your device.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(modifier = Modifier.weight(1.2f))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onAllowNotifications,
                enabled = !isCompleting,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentColor,
                    contentColor = contrastingForeground(accentColor)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
            ) {
                Text(
                    text = "Allow Notifications",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            }

            TextButton(
                onClick = onSkip,
                enabled = !isCompleting,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(
                    text = "Skip For Now",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun NotificationBellIllustration(accentColor: Color) {
    val colors = HabitTheme.colors

    Box(
        modifier = Modifier.size(196.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                color = accentColor.copy(alpha = 0.08f),
                radius = size.minDimension * 0.49f,
                center = center
            )
            drawCircle(
                color = accentColor.copy(alpha = 0.16f),
                radius = size.minDimension * 0.36f,
                center = center
            )
            // Decorative floating accent dots
            drawCircle(
                color = HabitPalette.SleepSlate.copy(alpha = 0.55f),
                radius = 7.dp.toPx(),
                center = Offset(size.width * 0.20f, size.height * 0.28f)
            )
            drawCircle(
                color = accentColor.copy(alpha = 0.65f),
                radius = 5.dp.toPx(),
                center = Offset(size.width * 0.80f, size.height * 0.72f)
            )
            drawCircle(
                color = colors.subtlePill,
                radius = 6.dp.toPx(),
                center = Offset(size.width * 0.24f, size.height * 0.76f)
            )
        }

        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(colors.surfaceCard),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(48.dp)
            )
        }

        // Small notification indicator badge
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 42.dp, end = 44.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(colors.canvas),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(HabitPalette.SleepSlate)
            )
        }
    }
}
