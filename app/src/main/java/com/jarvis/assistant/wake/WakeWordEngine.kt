package com.jarvis.assistant.wake

import android.content.Context
import com.jarvis.assistant.audio.AudioSessionRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.io.IOException

class WakeWordEngine(
    private val context: Context,
    private val audioRouter: AudioSessionRouter,
    private val onWakeDetected: (String) -> Unit,
    private val onDebugLog: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var isLoadingModel = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    init {
        audioRouter.registerWakeReleaseHook {
            stopListening()
        }
    }

    @Synchronized
    fun startListening() {
        if (_isListening.value) return
        if (!audioRouter.acquireForWakeWord()) {
            onDebugLog("Wake word deferred: microphone owned by live session")
            return
        }

        val loadedModel = model
        if (loadedModel != null) {
            startSpeechService(loadedModel)
            return
        }

        if (isLoadingModel) return
        isLoadingModel = true
        onDebugLog("Unpacking Vosk model vosk-model-small-en-us-0.15")

        StorageService.unpack(
            context.applicationContext,
            MODEL_ASSET_DIR,
            MODEL_TARGET_DIR,
            { unpackedModel ->
                synchronized(this@WakeWordEngine) {
                    isLoadingModel = false
                    model = unpackedModel
                    onDebugLog("Vosk model ready")
                    if (audioRouter.owner.value == com.jarvis.assistant.audio.MicOwner.WAKE_WORD) {
                        startSpeechService(unpackedModel)
                    }
                }
            },
            { exception ->
                synchronized(this@WakeWordEngine) {
                    isLoadingModel = false
                    audioRouter.releaseWakeWord()
                    onDebugLog("Vosk model unpack failed: ${exception.message}")
                }
            }
        )
    }

    @Synchronized
    private fun startSpeechService(voskModel: Model) {
        if (_isListening.value) return
        try {
            val grammar = "[\"hey jarvis\", \"ok jarvis\", \"jarvis\", \"[unk]\"]"
            val recognizer = Recognizer(voskModel, SAMPLE_RATE_HZ, grammar)
            val service = SpeechService(recognizer, SAMPLE_RATE_HZ)
            speechService = service
            val started = service.startListening(object : RecognitionListener {
                override fun onPartialResult(hypothesis: String?) {
                    // Explicitly ignore partial results per specification.
                }

                override fun onResult(hypothesis: String?) {
                    handleFinalHypothesis(hypothesis)
                }

                override fun onFinalResult(hypothesis: String?) {
                    handleFinalHypothesis(hypothesis)
                }

                override fun onError(exception: Exception?) {
                    onDebugLog("Wake listener error: ${exception?.message}")
                    stopListening()
                }

                override fun onTimeout() {
                    // Keep wake listener running continuously.
                }
            })
            _isListening.value = started
            if (started) {
                onDebugLog("Wake word listening active")
            } else {
                audioRouter.releaseWakeWord()
            }
        } catch (e: IOException) {
            onDebugLog("Failed to start Vosk speech service: ${e.message}")
            stopListening()
        }
    }

    private fun handleFinalHypothesis(hypothesis: String?) {
        val raw = hypothesis ?: return
        val text = runCatching { JSONObject(raw).optString("text", "") }
            .getOrDefault("")
            .trim()
            .lowercase()
        if (text in WAKE_PHRASES) {
            onDebugLog("Wake phrase detected: $text")
            scope.launch(Dispatchers.Main) {
                stopListening()
                onWakeDetected(text)
            }
        }
    }

    @Synchronized
    fun stopListening() {
        speechService?.let { service ->
            runCatching { service.stop() }
            runCatching { service.shutdown() }
        }
        speechService = null
        _isListening.value = false
        audioRouter.releaseWakeWord()
    }

    @Synchronized
    fun release() {
        stopListening()
        runCatching { model?.close() }
        model = null
    }

    companion object {
        private const val MODEL_ASSET_DIR = "vosk-model-small-en-us-0.15"
        private const val MODEL_TARGET_DIR = "vosk-model"
        private const val SAMPLE_RATE_HZ = 16000.0f
        val WAKE_PHRASES = setOf("hey jarvis", "ok jarvis", "jarvis")
    }
}
