package com.jarvis.assistant.live

import android.util.Base64
import com.jarvis.assistant.tools.ToolDeclarations
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed interface LiveEvent {
    data object Connected : LiveEvent
    data object SetupComplete : LiveEvent
    data class AudioChunk(val pcm24k: ByteArray) : LiveEvent
    data class InputTranscript(val text: String) : LiveEvent
    data class OutputTranscript(val text: String) : LiveEvent
    data object Interrupted : LiveEvent
    data object TurnComplete : LiveEvent
    data class ToolCallRequested(val id: String, val name: String, val args: JSONObject) : LiveEvent
    data class Error(val message: String, val isAuthError: Boolean = false) : LiveEvent
    data object Disconnected : LiveEvent
}

class GeminiLiveClient(
    private val onEvent: (LiveEvent) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private var inactivityJob: Job? = null

    @Volatile
    private var setupCompleted = false

    @Volatile
    private var manuallyClosed = false

    @Volatile
    private var lastActivityMs = 0L

    @Volatile
    private var activeToolCount = 0

    @Volatile
    private var isAssistantSpeaking = false

    fun connect(
        apiKey: String,
        voiceName: String,
        systemInstruction: String,
        includeTools: Boolean = true
    ) {
        disconnect()
        manuallyClosed = false
        setupCompleted = false
        lastActivityMs = System.currentTimeMillis()

        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            onEvent(LiveEvent.Error("Gemini API key is missing.", isAuthError = true))
            return
        }

        val url = "$ENDPOINT_BASE?key=$cleanKey"
        val request = Request.Builder().url(url).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onEvent(LiveEvent.Connected)
                touchActivity()
                sendSetup(webSocket, voiceName, systemInstruction, includeTools)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handlePayload(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handlePayload(bytes.utf8())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (manuallyClosed) return
                val code = response?.code
                val isAuth = code == 401 || code == 403 ||
                    (t.message?.contains("401") == true) ||
                    (t.message?.contains("403") == true)
                val safeMsg = sanitizeError(
                    when {
                        isAuth -> "Authentication failed. Check your Gemini API key."
                        code != null -> "Connection error (HTTP $code)."
                        else -> t.message ?: "WebSocket connection failed."
                    }
                )
                stopInactivityWatcher()
                onEvent(LiveEvent.Error(safeMsg, isAuthError = isAuth))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                stopInactivityWatcher()
                if (!manuallyClosed) {
                    if (code == 1008 || code == 4001 || code == 4003 || reason.contains("API key", ignoreCase = true)) {
                        onEvent(LiveEvent.Error("Authentication rejected: ${sanitizeError(reason)}", isAuthError = true))
                    } else {
                        onEvent(LiveEvent.Disconnected)
                    }
                }
            }
        })
    }

    fun sendPcmAudio(pcm16k: ByteArray) {
        val ws = webSocket ?: return
        if (!setupCompleted || pcm16k.isEmpty()) return
        val b64 = Base64.encodeToString(pcm16k, Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("audio", JSONObject().apply {
                    put("mimeType", "audio/pcm;rate=16000")
                    put("data", b64)
                })
            })
        }
        ws.send(payload.toString())
    }

    fun sendUserText(text: String) {
        val ws = webSocket ?: return
        if (!setupCompleted) return
        touchActivity()
        val payload = JSONObject().apply {
            put("clientContent", JSONObject().apply {
                put("turns", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().apply {
                            put(JSONObject().put("text", text))
                        })
                    })
                })
                put("turnComplete", true)
            })
        }
        ws.send(payload.toString())
    }

    fun sendToolResponse(callId: String, name: String, responseObj: JSONObject) {
        val ws = webSocket ?: return
        touchActivity()
        val payload = JSONObject().apply {
            put("toolResponse", JSONObject().apply {
                put("functionResponses", JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", callId)
                        put("name", name)
                        put("response", JSONObject().put("result", responseObj))
                    })
                })
            })
        }
        ws.send(payload.toString())
    }

    fun setAssistantSpeaking(speaking: Boolean) {
        isAssistantSpeaking = speaking
        if (speaking) touchActivity()
    }

    fun setToolExecuting(executing: Boolean) {
        activeToolCount = if (executing) activeToolCount + 1 else maxOf(0, activeToolCount - 1)
        touchActivity()
    }

    fun touchActivity() {
        lastActivityMs = System.currentTimeMillis()
    }

    fun disconnect() {
        manuallyClosed = true
        setupCompleted = false
        stopInactivityWatcher()
        runCatching { webSocket?.close(1000, "Session ended") }
        webSocket = null
    }

    private fun sendSetup(
        ws: WebSocket,
        voiceName: String,
        systemInstruction: String,
        includeTools: Boolean
    ) {
        val setup = JSONObject().apply {
            put("model", MODEL_ID)
            put("generationConfig", JSONObject().apply {
                put("responseModalities", JSONArray().put("AUDIO"))
                put("speechConfig", JSONObject().apply {
                    put("voiceConfig", JSONObject().apply {
                        put("prebuiltVoiceConfig", JSONObject().apply {
                            put("voiceName", voiceName)
                        })
                    })
                })
            })
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            })
            put("realtimeInputConfig", JSONObject().apply {
                put("automaticActivityDetection", JSONObject().apply {
                    put("disabled", false)
                })
            })
            put("inputAudioTranscription", JSONObject())
            put("outputAudioTranscription", JSONObject())
            if (includeTools) {
                put("tools", JSONArray().put(JSONObject().apply {
                    put("functionDeclarations", ToolDeclarations.buildDeclarationsArray())
                }))
            }
        }
        ws.send(JSONObject().put("setup", setup).toString())
    }

    private fun handlePayload(raw: String) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return

        if (root.has("setupComplete")) {
            setupCompleted = true
            touchActivity()
            startInactivityWatcher()
            onEvent(LiveEvent.SetupComplete)
        }

        root.optJSONObject("error")?.let { err ->
            val msg = sanitizeError(err.optString("message", "Gemini Live error"))
            val code = err.optInt("code", 0)
            onEvent(LiveEvent.Error(msg, isAuthError = code == 401 || code == 403))
            return
        }

        root.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted", false)) {
                isAssistantSpeaking = false
                touchActivity()
                onEvent(LiveEvent.Interrupted)
            }

            sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { txt ->
                touchActivity()
                onEvent(LiveEvent.InputTranscript(txt))
            }

            sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { txt ->
                touchActivity()
                onEvent(LiveEvent.OutputTranscript(txt))
            }

            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inline = part.optJSONObject("inlineData") ?: continue
                    val mime = inline.optString("mimeType")
                    if (mime.startsWith("audio/pcm")) {
                        val b64 = inline.optString("data")
                        if (b64.isNotEmpty()) {
                            touchActivity()
                            val pcm = Base64.decode(b64, Base64.DEFAULT)
                            onEvent(LiveEvent.AudioChunk(pcm))
                        }
                    }
                }
            }

            if (sc.optBoolean("turnComplete", false)) {
                touchActivity()
                onEvent(LiveEvent.TurnComplete)
            }
        }

        root.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            touchActivity()
            for (i in 0 until calls.length()) {
                val call = calls.optJSONObject(i) ?: continue
                val id = call.optString("id")
                val name = call.optString("name")
                val args = call.optJSONObject("args") ?: JSONObject()
                if (name.isNotEmpty()) {
                    onEvent(LiveEvent.ToolCallRequested(id, name, args))
                }
            }
        }
    }

    private fun startInactivityWatcher() {
        inactivityJob?.cancel()
        inactivityJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val idleMs = System.currentTimeMillis() - lastActivityMs
                if (!isAssistantSpeaking && activeToolCount == 0 && idleMs >= INACTIVITY_TIMEOUT_MS) {
                    disconnect()
                    onEvent(LiveEvent.Disconnected)
                    break
                }
            }
        }
    }

    private fun stopInactivityWatcher() {
        inactivityJob?.cancel()
        inactivityJob = null
    }

    private fun sanitizeError(message: String): String {
        return message.replace(Regex("key=[^&\\s]+"), "key=***")
    }

    companion object {
        const val MODEL_ID = "models/gemini-3.1-flash-live-preview"
        const val ENDPOINT_BASE =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val INACTIVITY_TIMEOUT_MS = 10_000L
        const val TEST_TIMEOUT_MS = 9_000L

        suspend fun testConnection(apiKey: String, voiceName: String): Result<Unit> {
            val clean = apiKey.trim()
            if (clean.isEmpty()) {
                return Result.failure(IllegalArgumentException("Enter a Gemini API key first."))
            }
            val resultDeferred = CompletableDeferred<Result<Unit>>()
            var testClient: GeminiLiveClient? = null
            testClient = GeminiLiveClient { event ->
                when (event) {
                    is LiveEvent.SetupComplete -> {
                        if (!resultDeferred.isCompleted) {
                            resultDeferred.complete(Result.success(Unit))
                        }
                    }
                    is LiveEvent.Error -> {
                        if (!resultDeferred.isCompleted) {
                            resultDeferred.complete(Result.failure(IllegalStateException(event.message)))
                        }
                    }
                    is LiveEvent.Disconnected -> {
                        if (!resultDeferred.isCompleted) {
                            resultDeferred.complete(Result.failure(IllegalStateException("Disconnected before setupComplete.")))
                        }
                    }
                    else -> Unit
                }
            }

            return try {
                withTimeout(TEST_TIMEOUT_MS) {
                    testClient.connect(
                        apiKey = clean,
                        voiceName = voiceName,
                        systemInstruction = "Connection test.",
                        includeTools = false
                    )
                    resultDeferred.await()
                }
            } catch (t: Throwable) {
                Result.failure(IllegalStateException("Connection test timed out after 9 seconds."))
            } finally {
                testClient.disconnect()
            }
        }
    }
}
