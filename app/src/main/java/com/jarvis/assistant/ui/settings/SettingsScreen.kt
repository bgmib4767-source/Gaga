package com.jarvis.assistant.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.jarvis.assistant.data.JarvisSettings
import com.jarvis.assistant.live.VoicePreviewRunner
import com.jarvis.assistant.tools.JarvisAccessibilityService

@Composable
fun SettingsScreen(
    settings: JarvisSettings,
    apiKey: String,
    previewRunner: VoicePreviewRunner,
    onSaveApiKey: (String) -> Unit,
    onClearApiKey: () -> Unit,
    onSelectVoice: (String) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var accessibilityEnabled by remember {
        mutableStateOf(JarvisAccessibilityService.isEnabledInSettings(context))
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        accessibilityEnabled = JarvisAccessibilityService.isEnabledInSettings(context)
    }

    BackHandler(onBack = onBack)

    var showApiKeyDialog by remember { mutableStateOf(false) }
    var showVoiceDialog by remember { mutableStateOf(false) }
    var showWakeWordDialog by remember { mutableStateOf(false) }
    var showPhoneControlDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clickable(role = Role.Button, onClick = onBack)
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .testTag("settings_back_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Done",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Row 1: API key
            SettingsRow(
                title = "API key",
                value = settings.maskedApiKey,
                testTag = "settings_row_api_key",
                onClick = { showApiKeyDialog = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Row 2: Voice
            SettingsRow(
                title = "Voice",
                value = settings.voice,
                testTag = "settings_row_voice",
                onClick = { showVoiceDialog = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Row 3: Wake word
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .clickable { showWakeWordDialog = true }
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("settings_row_wake_word"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wake word",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = if (settings.wakeWordEnabled) "On · Hey Jarvis · Battery setup" else "Off · Battery setup",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.wakeWordEnabled,
                    onCheckedChange = onToggleWakeWord,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = MaterialTheme.colorScheme.background,
                        uncheckedBorderColor = MaterialTheme.colorScheme.outline
                    ),
                    modifier = Modifier.testTag("wake_word_switch")
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Row 4: Theme
            SettingsRow(
                title = "Theme",
                value = if (settings.darkTheme) "Black" else "White",
                testTag = "settings_row_theme",
                onClick = { onToggleTheme(!settings.darkTheme) }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Row 5: Phone control
            SettingsRow(
                title = "Phone control",
                value = if (accessibilityEnabled) "Enabled" else "Disabled",
                testTag = "settings_row_phone_control",
                onClick = { showPhoneControlDialog = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
    }

    if (showApiKeyDialog) {
        ApiKeyDialog(
            maskedCurrentKey = settings.maskedApiKey,
            hasCurrentKey = settings.hasApiKey,
            voiceName = settings.voice,
            onSave = onSaveApiKey,
            onClear = onClearApiKey,
            onDismiss = { showApiKeyDialog = false }
        )
    }

    if (showVoiceDialog) {
        VoicePickerDialog(
            selectedVoice = settings.voice,
            apiKey = apiKey,
            previewRunner = previewRunner,
            onSelectVoice = onSelectVoice,
            onDismiss = { showVoiceDialog = false }
        )
    }

    if (showWakeWordDialog) {
        WakeWordInfoDialog(onDismiss = { showWakeWordDialog = false })
    }

    if (showPhoneControlDialog) {
        PhoneControlDialog(
            isAccessibilityEnabled = accessibilityEnabled,
            onDismiss = { showPhoneControlDialog = false }
        )
    }
}

@Composable
private fun SettingsRow(
    title: String,
    value: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
