package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.sqrt

class PcmPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var queue = Channel<ByteArray>(Channel.UNLIMITED)
    private var audioTrack: AudioTrack? = null
    private val trackLock = Any()

    private val _playbackLevel = MutableStateFlow(0f)
    val playbackLevel: StateFlow<Float> = _playbackLevel.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    @Volatile
    private var lastWriteMs = 0L

    init {
        startConsumer()
    }

    private fun startConsumer() {
        scope.launch {
            while (isActive) {
                val chunk = queue.receive()
                if (chunk.isEmpty()) continue
                val track = ensureTrack() ?: continue
                _isPlaying.value = true
                lastWriteMs = System.currentTimeMillis()
                emitSubChunkLevelsAndWrite(track, chunk)
                if (queue.isEmpty) {
                    _isPlaying.value = false
                    _playbackLevel.value = 0f
                }
            }
        }
    }

    private fun emitSubChunkLevelsAndWrite(track: AudioTrack, chunk: ByteArray) {
        val sliceBytes = 1920 // ~40ms at 24kHz 16-bit mono
        var offset = 0
        while (offset < chunk.size) {
            val count = min(sliceBytes, chunk.size - offset)
            _playbackLevel.value = computeNormalizedRms(chunk, offset, count)
            val written = synchronized(trackLock) {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    runCatching { track.play() }
                }
                track.write(chunk, offset, count)
            }
            if (written <= 0) break
            offset += count
        }
    }

    private fun ensureTrack(): AudioTrack? = synchronized(trackLock) {
        audioTrack?.let {
            if (it.state == AudioTrack.STATE_INITIALIZED) return it
        }
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = maxOf(minBuf * 2, 9600)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE_HZ)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(bufferSize)
            .build()

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return null
        }
        track.play()
        audioTrack = track
        return track
    }

    fun enqueue(pcmBytes: ByteArray) {
        if (pcmBytes.isNotEmpty()) {
            queue.trySend(pcmBytes)
        }
    }

    fun stopImmediate() {
        while (queue.tryReceive().isSuccess) {
            // Drain pending audio chunks on barge-in/interrupt.
        }
        synchronized(trackLock) {
            audioTrack?.let { track ->
                runCatching {
                    track.pause()
                    track.flush()
                    track.play()
                }
            }
        }
        _isPlaying.value = false
        _playbackLevel.value = 0f
    }

    fun release() {
        stopImmediate()
        synchronized(trackLock) {
            audioTrack?.let { track ->
                runCatching { track.stop() }
                runCatching { track.release() }
            }
            audioTrack = null
        }
    }

    private fun computeNormalizedRms(pcm: ByteArray, offset: Int, length: Int): Float {
        val sampleCount = length / 2
        if (sampleCount <= 0) return 0f
        var sumSq = 0.0
        var i = offset
        val end = offset + length - 1
        while (i < end) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toDouble() / 32768.0
            sumSq += sample * sample
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount)
        return min(1f, (rms * 4.2).toFloat()).coerceIn(0f, 1f)
    }

    companion object {
        const val SAMPLE_RATE_HZ = 24000
    }
}
