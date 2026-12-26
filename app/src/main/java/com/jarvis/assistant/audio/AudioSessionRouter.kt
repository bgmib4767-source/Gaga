package com.jarvis.assistant.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class MicOwner {
    NONE,
    WAKE_WORD,
    GEMINI_LIVE
}

class AudioSessionRouter {
    private val lock = Any()
    private val _owner = MutableStateFlow(MicOwner.NONE)
    val owner: StateFlow<MicOwner> = _owner.asStateFlow()

    private var wakeReleaseHook: (() -> Unit)? = null
    private var liveReleaseHook: (() -> Unit)? = null

    fun registerWakeReleaseHook(hook: () -> Unit) {
        synchronized(lock) { wakeReleaseHook = hook }
    }

    fun registerLiveReleaseHook(hook: () -> Unit) {
        synchronized(lock) { liveReleaseHook = hook }
    }

    fun acquireForWakeWord(): Boolean {
        synchronized(lock) {
            if (_owner.value == MicOwner.GEMINI_LIVE) {
                return false
            }
            _owner.value = MicOwner.WAKE_WORD
            return true
        }
    }

    fun releaseWakeWord() {
        synchronized(lock) {
            if (_owner.value == MicOwner.WAKE_WORD) {
                _owner.value = MicOwner.NONE
            }
        }
    }

    fun acquireForLiveSession() {
        synchronized(lock) {
            if (_owner.value == MicOwner.WAKE_WORD) {
                wakeReleaseHook?.invoke()
            }
            _owner.value = MicOwner.GEMINI_LIVE
        }
    }

    fun releaseLiveSession() {
        synchronized(lock) {
            if (_owner.value == MicOwner.GEMINI_LIVE) {
                liveReleaseHook?.invoke()
                _owner.value = MicOwner.NONE
            }
        }
    }
}
