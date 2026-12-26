package com.jarvis.assistant.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object JarvisVoices {
    const val DEFAULT_VOICE = "Kore"
    val ALL = listOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr")

    fun normalize(name: String): String? =
        ALL.firstOrNull { it.equals(name.trim(), ignoreCase = true) }
}

data class JarvisSettings(
    val hasApiKey: Boolean = false,
    val maskedApiKey: String = "",
    val voice: String = JarvisVoices.DEFAULT_VOICE,
    val wakeWordEnabled: Boolean = true,
    val darkTheme: Boolean = true,
    val firstRunAcknowledged: Boolean = false,
    val userName: String = "User"
)

class JarvisPreferences(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    private val _settings = MutableStateFlow(readSnapshot())
    val settings: StateFlow<JarvisSettings> = _settings.asStateFlow()

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun readSnapshot(): JarvisSettings {
        val key = prefs.getString(KEY_API_KEY, "").orEmpty()
        val voice = JarvisVoices.normalize(prefs.getString(KEY_VOICE, JarvisVoices.DEFAULT_VOICE).orEmpty())
            ?: JarvisVoices.DEFAULT_VOICE
        return JarvisSettings(
            hasApiKey = key.isNotBlank(),
            maskedApiKey = maskKey(key),
            voice = voice,
            wakeWordEnabled = prefs.getBoolean(KEY_WAKE_WORD, true),
            darkTheme = prefs.getBoolean(KEY_DARK_THEME, true),
            firstRunAcknowledged = prefs.getBoolean(KEY_FIRST_RUN_DONE, false),
            userName = prefs.getString(KEY_USER_NAME, "User").orEmpty().ifBlank { "User" }
        )
    }

    fun getApiKey(): String = prefs.getString(KEY_API_KEY, "").orEmpty().trim()

    fun setApiKey(rawKey: String) {
        val sanitized = rawKey.trim()
        prefs.edit().putString(KEY_API_KEY, sanitized).apply()
        _settings.value = readSnapshot()
    }

    fun clearApiKey() {
        prefs.edit().remove(KEY_API_KEY).apply()
        _settings.value = readSnapshot()
    }

    fun setVoice(voiceName: String): Boolean {
        val normalized = JarvisVoices.normalize(voiceName) ?: return false
        prefs.edit().putString(KEY_VOICE, normalized).apply()
        _settings.value = readSnapshot()
        return true
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE_WORD, enabled).apply()
        _settings.value = readSnapshot()
    }

    fun setDarkTheme(dark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, dark).apply()
        _settings.value = readSnapshot()
    }

    fun setFirstRunAcknowledged(done: Boolean) {
        prefs.edit().putBoolean(KEY_FIRST_RUN_DONE, done).apply()
        _settings.value = readSnapshot()
    }

    fun setUserName(name: String) {
        val clean = name.trim().ifBlank { "User" }
        prefs.edit().putString(KEY_USER_NAME, clean).apply()
        _settings.value = readSnapshot()
    }

    companion object {
        private const val PREFS_FILE = "jarvis_encrypted_prefs"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_VOICE = "assistant_voice"
        private const val KEY_WAKE_WORD = "wake_word_enabled"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_FIRST_RUN_DONE = "first_run_acknowledged"
        private const val KEY_USER_NAME = "user_name"

        fun maskKey(key: String): String {
            val trimmed = key.trim()
            if (trimmed.isEmpty()) return "Not set"
            if (trimmed.length <= 8) return "••••••••"
            return "${trimmed.take(4)}••••••••${trimmed.takeLast(4)}"
        }
    }
}
