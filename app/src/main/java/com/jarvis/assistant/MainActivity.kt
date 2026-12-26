package com.jarvis.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.assistant.ui.home.FirstRunOverlay
import com.jarvis.assistant.ui.home.HomeScreen
import com.jarvis.assistant.ui.orb.SpeakingOrbBridge
import com.jarvis.assistant.ui.settings.SettingsScreen
import com.jarvis.assistant.ui.theme.JarvisTheme

private enum class Screen {
    HOME,
    SETTINGS
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as JarvisApplication
        val controller = app.controller
        val preferences = app.preferences

        setContent {
            val settings by preferences.settings.collectAsStateWithLifecycle()
            val uiState by controller.uiState.collectAsStateWithLifecycle()
            val orbBridge = remember { SpeakingOrbBridge() }
            var currentScreen by remember { mutableStateOf(Screen.HOME) }

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) {
                controller.syncWakeWordServiceState()
            }

            DisposableEffect(orbBridge) {
                controller.attachOrbBridge(orbBridge)
                onDispose {
                    controller.detachOrbBridge(orbBridge)
                }
            }

            LaunchedEffect(Unit) {
                val needed = buildList {
                    if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                        add(Manifest.permission.RECORD_AUDIO)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
                    ) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                if (needed.isNotEmpty()) {
                    permissionLauncher.launch(needed.toTypedArray())
                } else {
                    controller.syncWakeWordServiceState()
                }
            }

            LaunchedEffect(settings.darkTheme) {
                controller.setOrbTheme(settings.darkTheme)
            }

            JarvisTheme(darkTheme = settings.darkTheme) {
                when {
                    !settings.firstRunAcknowledged -> {
                        FirstRunOverlay(
                            onDismiss = { preferences.setFirstRunAcknowledged(true) },
                            onOpenSettings = {
                                preferences.setFirstRunAcknowledged(true)
                                currentScreen = Screen.SETTINGS
                            }
                        )
                    }

                    currentScreen == Screen.SETTINGS -> {
                        SettingsScreen(
                            settings = settings,
                            apiKey = preferences.getApiKey(),
                            previewRunner = controller.voicePreviewRunner,
                            onSaveApiKey = { preferences.setApiKey(it) },
                            onClearApiKey = { preferences.clearApiKey() },
                            onSelectVoice = { preferences.setVoice(it) },
                            onToggleWakeWord = { enabled ->
                                preferences.setWakeWordEnabled(enabled)
                                controller.syncWakeWordServiceState()
                            },
                            onToggleTheme = { dark ->
                                preferences.setDarkTheme(dark)
                                controller.setOrbTheme(dark)
                            },
                            onBack = { currentScreen = Screen.HOME }
                        )
                    }

                    else -> {
                        HomeScreen(
                            uiState = uiState,
                            orbBridge = orbBridge,
                            isDarkTheme = settings.darkTheme,
                            onOrbClick = {
                                if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                } else {
                                    controller.toggleLiveSession()
                                }
                            },
                            onOpenSettings = { currentScreen = Screen.SETTINGS },
                            onDebugStateSelect = { controller.forceOrbStateForDebug(it) },
                            onStopSession = { controller.stopLiveSession() }
                        )
                    }
                }
            }
        }
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }
}
