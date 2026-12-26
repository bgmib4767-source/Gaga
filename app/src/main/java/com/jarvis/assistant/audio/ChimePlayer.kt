package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

class ChimePlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun playWakeChime() {
        playToneSequence(listOf(587.33 to 75, 880.0 to 110))
    }

    fun playEndChime() {
        playToneSequence(listOf(659.25 to 70, 493.88 to 95))
    }

    private fun playToneSequence(notes: List<Pair<Double, Int>>) {
        scope.launch {
            runCatching {
                val sampleRate = 24000
                val totalSamples = notes.sumOf { (sampleRate * it.second) / 1000 }
                val pcm = ShortArray(totalSamples)
                var index = 0
                for ((freqHz, durationMs) in notes) {
                    val count = (sampleRate * durationMs) / 1000
                    val fadeSamples = minOf(count / 4, 240)
                    for (i in 0 until count) {
                        val env = when {
                            i < fadeSamples -> i.toDouble() / fadeSamples
                            i > count - fadeSamples -> (count - i).toDouble() / fadeSamples
                            else -> 1.0
                        }
                        val sample = sin(2.0 * PI * freqHz * i / sampleRate) * 0.16 * env
                        pcm[index++] = (sample * Short.MAX_VALUE).toInt().toShort()
                    }
                }

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()

                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    val durationMs = notes.sumOf { it.second } + 40L
                    Thread.sleep(durationMs)
                    track.stop()
                }
                track.release()
            }
        }
    }
}
