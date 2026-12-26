package com.jarvis.assistant.live

import com.jarvis.assistant.audio.PcmPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class VoicePreviewRunner(
    private val pcmPlayer: PcmPlayer
) {
    private var activeClient: GeminiLiveClient? = null

    suspend fun previewVoice(
        apiKey: String,
        voiceName: String,
        onLevelSample: (Float) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        stop()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Save a Gemini API key first to preview voices."))
        }

        val done = CompletableDeferred<Result<Unit>>()
        var receivedAudio = false

        val client = GeminiLiveClient { event ->
            when (event) {
                is LiveEvent.SetupComplete -> {
                    activeClient?.sendUserText(
                        "Say a friendly one-sentence greeting introducing yourself as Jarvis using the $voiceName voice."
                    )
                }
                is LiveEvent.AudioChunk -> {
                    receivedAudio = true
                    pcmPlayer.enqueue(event.pcm24k)
                    onLevelSample(pcmPlayer.playbackLevel.value)
                }
                is LiveEvent.TurnComplete -> {
                    if (!done.isCompleted) {
                        done.complete(
                            if (receivedAudio) Result.success(Unit)
                            else Result.failure(IllegalStateException("No preview audio received."))
                        )
                    }
                }
                is LiveEvent.Error -> {
                    if (!done.isCompleted) {
                        done.complete(Result.failure(IllegalStateException(event.message)))
                    }
                }
                is LiveEvent.Disconnected -> {
                    if (!done.isCompleted) {
                        done.complete(
                            if (receivedAudio) Result.success(Unit)
                            else Result.failure(IllegalStateException("Preview connection closed."))
                        )
                    }
                }
                else -> Unit
            }
        }
        activeClient = client

        return@withContext try {
            withTimeout(12_000L) {
                client.connect(
                    apiKey = apiKey,
                    voiceName = voiceName,
                    systemInstruction = "You are Jarvis. Speak one brief warm sentence.",
                    includeTools = false
                )
                done.await()
            }
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(t.message ?: "Voice preview timed out."))
        } finally {
            client.disconnect()
            activeClient = null
        }
    }

    fun stop() {
        activeClient?.disconnect()
        activeClient = null
        pcmPlayer.stopImmediate()
    }
}
