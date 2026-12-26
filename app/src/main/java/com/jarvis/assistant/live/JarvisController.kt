package com.jarvis.assistant.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.audio.ChimePlayer
import com.jarvis.assistant.audio.MicRecorder
import com.jarvis.assistant.audio.PcmPlayer
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.service.JarvisForegroundService
import com.jarvis.assistant.tools.ToolExecutor
import com.jarvis.assistant.ui.orb.CaptionWho
import com.jarvis.assistant.ui.orb.OrbState
import com.jarvis.assistant.ui.orb.SpeakingOrbBridge
import com.jarvis.assistant.wake.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class JarvisUiState(
    val orbState: OrbState = OrbState.LISTENING,
    val statusText: String = "Tap orb or say Hey Jarvis",
    val isLiveActive: Boolean = false,
    val isWakeWordListening: Boolean = false,
    val debugLines: List<String> = emptyList()
)

class JarvisController(
    private val context: Context,
    val preferences: JarvisPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioRouter = AudioSessionRouter()
    private val micRecorder = MicRecorder()
    val pcmPlayer = PcmPlayer()
    private val chimePlayer = ChimePlayer()
    val voicePreviewRunner = VoicePreviewRunner(pcmPlayer)

    private val _uiState = MutableStateFlow(JarvisUiState())
    val uiState: StateFlow<JarvisUiState> = _uiState.asStateFlow()

    private var orbBridge: SpeakingOrbBridge? = null
    private var liveClient: GeminiLiveClient? = null
    private var activeToolJobs = mutableListOf<Job>()
    private var reconnectAttempts = 0
    private var pendingVoiceReconnect: String? = null
    private var taskDoneRequested = false
    private var userTranscriptBuffer = StringBuilder()
    private var assistantTranscriptBuffer = StringBuilder()
    private var levelForwardJob: Job? = null

    private val toolExecutor = ToolExecutor(
        context = context,
        preferences = preferences,
        onVoiceChangeRequested = { newVoice ->
            pendingVoiceReconnect = newVoice
            appendDebug("Voice change scheduled: $newVoice")
        },
        onTaskDone = { summary ->
            taskDoneRequested = true
            appendDebug("Task done: $summary")
        }
    )

    private val wakeWordEngine = WakeWordEngine(
        context = context,
        audioRouter = audioRouter,
        onWakeDetected = { phrase ->
            appendDebug("Wake triggered ($phrase)")
            startLiveSession(fromWakeWord = true)
        },
        onDebugLog = { msg -> appendDebug(msg) }
    )

    init {
        audioRouter.registerLiveReleaseHook {
            micRecorder.stop()
            pcmPlayer.stopImmediate()
        }

        scope.launch {
            wakeWordEngine.isListening.collectLatest { listening ->
                _uiState.update { it.copy(isWakeWordListening = listening) }
            }
        }

        startLevelForwarder()
    }

    fun attachOrbBridge(bridge: SpeakingOrbBridge) {
        orbBridge = bridge
        bridge.setState(_uiState.value.orbState)
        bridge.setDarkTheme(preferences.settings.value.darkTheme)
    }

    fun detachOrbBridge(bridge: SpeakingOrbBridge) {
        if (orbBridge === bridge) {
            orbBridge = null
        }
    }

    fun syncWakeWordServiceState() {
        val enabled = preferences.settings.value.wakeWordEnabled
        val hasMic = hasMicPermission()
        if (enabled && hasMic && !_uiState.value.isLiveActive) {
            JarvisForegroundService.start(context)
        } else if (!enabled) {
            wakeWordEngine.stopListening()
            JarvisForegroundService.stop(context)
        }
    }

    fun onForegroundServiceActive() {
        if (preferences.settings.value.wakeWordEnabled && !_uiState.value.isLiveActive) {
            wakeWordEngine.startListening()
        }
    }

    fun onForegroundServiceStopped() {
        wakeWordEngine.stopListening()
    }

    fun setWakeWordEnabledFromService(enabled: Boolean) {
        preferences.setWakeWordEnabled(enabled)
        if (!enabled) {
            wakeWordEngine.stopListening()
        }
    }

    fun toggleLiveSession() {
        if (_uiState.value.isLiveActive) {
            stopLiveSession()
        } else {
            startLiveSession(fromWakeWord = false)
        }
    }

    fun startLiveSession(fromWakeWord: Boolean = false) {
        val apiKey = preferences.getApiKey()
        if (apiKey.isBlank()) {
            updateOrbAndStatus(OrbState.LISTENING, "Add Gemini API key in Settings")
            return
        }
        if (!hasMicPermission()) {
            updateOrbAndStatus(OrbState.LISTENING, "Allow microphone permission")
            return
        }

        voicePreviewRunner.stop()
        wakeWordEngine.stopListening()
        audioRouter.acquireForLiveSession()
        reconnectAttempts = 0
        pendingVoiceReconnect = null
        taskDoneRequested = false
        toolExecutor.resetTurnSteps()
        userTranscriptBuffer.clear()
        assistantTranscriptBuffer.clear()
        orbBridge?.clearCaption()

        if (fromWakeWord) {
            chimePlayer.playWakeChime()
        }

        _uiState.update { it.copy(isLiveActive = true) }
        updateOrbAndStatus(OrbState.THINKING, "Connecting...")
        connectLiveWebSocket(apiKey, preferences.settings.value.voice)
    }

    private fun connectLiveWebSocket(apiKey: String, voiceName: String) {
        liveClient?.disconnect()
        val systemPrompt = PromptBuilder.buildSystemInstruction(
            userName = preferences.settings.value.userName,
            language = "Auto"
        )
        val client = GeminiLiveClient { event ->
            scope.launch { handleLiveEvent(event) }
        }
        liveClient = client
        client.connect(
            apiKey = apiKey,
            voiceName = voiceName,
            systemInstruction = systemPrompt,
            includeTools = true
        )
    }

    private fun handleLiveEvent(event: LiveEvent) {
        when (event) {
            is LiveEvent.Connected -> {
                appendDebug("WebSocket connected")
            }

            is LiveEvent.SetupComplete -> {
                reconnectAttempts = 0
                appendDebug("Gemini Live ready (${preferences.settings.value.voice})")
                startMicrophoneStreaming()
                updateOrbAndStatus(OrbState.LISTENING, "Listening")
            }

            is LiveEvent.InputTranscript -> {
                userTranscriptBuffer.append(event.text)
                val text = userTranscriptBuffer.toString().trim()
                if (text.isNotEmpty()) {
                    orbBridge?.renderCaption(text, CaptionWho.USER)
                }
                if (_uiState.value.orbState != OrbState.SPEAKING) {
                    updateOrbAndStatus(OrbState.LISTENING, "Listening")
                }
            }

            is LiveEvent.OutputTranscript -> {
                userTranscriptBuffer.clear()
                assistantTranscriptBuffer.append(event.text)
                val text = assistantTranscriptBuffer.toString().trim()
                if (text.isNotEmpty()) {
                    orbBridge?.renderCaption(text, CaptionWho.AI)
                }
            }

            is LiveEvent.AudioChunk -> {
                liveClient?.setAssistantSpeaking(true)
                if (_uiState.value.orbState != OrbState.SPEAKING) {
                    updateOrbAndStatus(OrbState.SPEAKING, "Speaking")
                }
                pcmPlayer.enqueue(event.pcm24k)
            }

            is LiveEvent.Interrupted -> {
                appendDebug("Barge-in interrupt")
                pcmPlayer.stopImmediate()
                liveClient?.setAssistantSpeaking(false)
                assistantTranscriptBuffer.clear()
                orbBridge?.clearCaption()
                orbBridge?.setAudioLevel(0f)
                updateOrbAndStatus(OrbState.LISTENING, "Listening")
            }

            is LiveEvent.ToolCallRequested -> {
                handleToolCall(event)
            }

            is LiveEvent.TurnComplete -> {
                scope.launch {
                    while (pcmPlayer.isPlaying.value) {
                        delay(60L)
                    }
                    liveClient?.setAssistantSpeaking(false)
                    assistantTranscriptBuffer.clear()
                    userTranscriptBuffer.clear()

                    val nextVoice = pendingVoiceReconnect
                    if (nextVoice != null) {
                        pendingVoiceReconnect = null
                        updateOrbAndStatus(OrbState.THINKING, "Switching voice...")
                        connectLiveWebSocket(preferences.getApiKey(), nextVoice)
                        return@launch
                    }

                    if (taskDoneRequested) {
                        taskDoneRequested = false
                        updateOrbAndStatus(OrbState.DONE, "Done")
                        delay(1100L)
                    }
                    if (_uiState.value.isLiveActive) {
                        updateOrbAndStatus(OrbState.LISTENING, "Listening")
                    }
                }
            }

            is LiveEvent.Error -> {
                appendDebug("Live error: ${event.message}")
                if (event.isAuthError || reconnectAttempts >= MAX_RECONNECTS) {
                    stopLiveSession(statusOverride = event.message)
                } else {
                    reconnectAttempts++
                    updateOrbAndStatus(OrbState.THINKING, "Reconnecting ($reconnectAttempts/$MAX_RECONNECTS)...")
                    scope.launch {
                        delay(800L)
                        if (_uiState.value.isLiveActive) {
                            connectLiveWebSocket(
                                preferences.getApiKey(),
                                preferences.settings.value.voice
                            )
                        }
                    }
                }
            }

            is LiveEvent.Disconnected -> {
                appendDebug("Live session closed")
                if (_uiState.value.isLiveActive) {
                    stopLiveSession()
                }
            }
        }
    }

    private fun handleToolCall(call: LiveEvent.ToolCallRequested) {
        appendDebug("Tool: ${call.name}")
        val orbForTool = when (call.name) {
            "inspect_screen", "open_app", "open_url" -> OrbState.SEARCHING
            "task_done" -> OrbState.DONE
            else -> OrbState.THINKING
        }
        updateOrbAndStatus(orbForTool, formatToolStatus(call.name))

        val job = scope.launch {
            liveClient?.setToolExecuting(true)
            val result = try {
                toolExecutor.execute(call.name, call.args)
            } finally {
                liveClient?.setToolExecuting(false)
            }
            liveClient?.sendToolResponse(call.id, call.name, result)
        }
        activeToolJobs.add(job)
    }

    private fun formatToolStatus(name: String): String = when (name) {
        "inspect_screen" -> "Reading screen"
        "open_app", "open_url" -> "Opening"
        "call_contact" -> "Preparing call"
        "set_alarm", "set_timer" -> "Setting clock"
        "task_done" -> "Done"
        else -> "Working"
    }

    private fun startMicrophoneStreaming() {
        val started = micRecorder.start(
            onPcmFrame = { pcm ->
                liveClient?.sendPcmAudio(pcm)
            },
            onError = { err ->
                scope.launch {
                    appendDebug("Mic error: $err")
                    stopLiveSession(statusOverride = err)
                }
            }
        )
        if (!started) {
            stopLiveSession(statusOverride = "Unable to access microphone")
        }
    }

    private fun startLevelForwarder() {
        levelForwardJob?.cancel()
        levelForwardJob = scope.launch {
            launch {
                micRecorder.level.collectLatest { level ->
                    if (_uiState.value.orbState == OrbState.LISTENING) {
                        orbBridge?.setAudioLevel(level)
                    }
                }
            }
            launch {
                pcmPlayer.playbackLevel.collectLatest { level ->
                    if (_uiState.value.orbState == OrbState.SPEAKING) {
                        orbBridge?.setAudioLevel(level)
                    }
                }
            }
        }
    }

    fun stopLiveSession(statusOverride: String? = null) {
        activeToolJobs.forEach { it.cancel() }
        activeToolJobs.clear()

        liveClient?.disconnect()
        liveClient = null
        micRecorder.stop()
        pcmPlayer.stopImmediate()
        audioRouter.releaseLiveSession()
        userTranscriptBuffer.clear()
        assistantTranscriptBuffer.clear()
        orbBridge?.clearCaption()
        orbBridge?.setAudioLevel(0f)

        val defaultStatus = if (preferences.settings.value.wakeWordEnabled) {
            "Tap orb or say Hey Jarvis"
        } else {
            "Tap orb to speak"
        }
        _uiState.update { it.copy(isLiveActive = false) }
        updateOrbAndStatus(OrbState.LISTENING, statusOverride ?: defaultStatus)

        if (preferences.settings.value.wakeWordEnabled && hasMicPermission()) {
            scope.launch {
                delay(250L)
                if (!_uiState.value.isLiveActive && preferences.settings.value.wakeWordEnabled) {
                    JarvisForegroundService.start(context)
                    wakeWordEngine.startListening()
                }
            }
        }
    }

    fun forceOrbStateForDebug(state: OrbState) {
        updateOrbAndStatus(state, state.wireValue.replaceFirstChar { it.uppercase() })
    }

    fun setOrbTheme(isDark: Boolean) {
        orbBridge?.setDarkTheme(isDark)
    }

    private fun updateOrbAndStatus(state: OrbState, status: String) {
        orbBridge?.setState(state)
        _uiState.update {
            it.copy(
                orbState = state,
                statusText = status
            )
        }
    }

    private fun appendDebug(line: String) {
        val clean = line.replace(Regex("key=[^&\\s]+"), "key=***")
        _uiState.update { state ->
            state.copy(debugLines = (state.debugLines + clean).takeLast(14))
        }
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun shutdown() {
        stopLiveSession()
        wakeWordEngine.release()
        pcmPlayer.release()
        levelForwardJob?.cancel()
    }

    companion object {
        private const val MAX_RECONNECTS = 2
    }
}
