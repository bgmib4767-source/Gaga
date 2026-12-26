package com.jarvis.assistant.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.JarvisVoices
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

class ToolExecutor(
    private val context: Context,
    private val preferences: JarvisPreferences,
    private val onVoiceChangeRequested: (String) -> Unit,
    private val onTaskDone: (String) -> Unit
) {
    private var stepCount = 0
    private val confirmedCallTargets = mutableSetOf<String>()

    fun resetTurnSteps() {
        stepCount = 0
    }

    suspend fun execute(name: String, args: JSONObject): JSONObject {
        stepCount++
        if (stepCount > MAX_STEPS) {
            return JSONObject().apply {
                put("error", "Execution limit of $MAX_STEPS tool steps reached. Stop and summarize progress.")
            }
        }

        return try {
            withTimeout(TOOL_TIMEOUT_MS) {
                when (name) {
                    "inspect_screen" -> requireAccessibility { it.inspectCurrentScreen() }
                    "tap" -> requireAccessibility { svc ->
                        svc.tapElement(
                            text = args.optString("text").takeIf { it.isNotBlank() },
                            contentDescription = args.optString("content_description").takeIf { it.isNotBlank() },
                            viewId = args.optString("view_id").takeIf { it.isNotBlank() },
                            x = if (args.has("x")) args.optInt("x") else null,
                            y = if (args.has("y")) args.optInt("y") else null,
                            confirmed = args.optBoolean("confirmed", false)
                        )
                    }
                    "type_text" -> requireAccessibility { svc ->
                        svc.typeTextIntoNode(
                            text = args.optString("text"),
                            targetHint = args.optString("target_hint").takeIf { it.isNotBlank() }
                        )
                    }
                    "scroll" -> requireAccessibility { svc ->
                        svc.scrollScreen(args.optString("direction", "down"))
                    }
                    "press_key" -> requireAccessibility { svc ->
                        svc.performKey(args.optString("key"))
                    }
                    "wait" -> {
                        val ms = args.optLong("duration_ms", 1000L).coerceIn(100L, 5000L)
                        delay(ms)
                        JSONObject().put("status", "waited").put("duration_ms", ms)
                    }
                    "open_app" -> openApp(args.optString("app_name"))
                    "open_url" -> openUrl(args.optString("url"))
                    "media_control" -> controlMedia(args.optString("action"))
                    "set_volume" -> setVolume(
                        stream = args.optString("stream", "media"),
                        percent = if (args.has("percent")) args.optInt("percent") else null,
                        direction = args.optString("direction").takeIf { it.isNotBlank() }
                    )
                    "set_flashlight" -> setFlashlight(args.optBoolean("enabled", true))
                    "set_alarm" -> setAlarm(
                        hour = args.optInt("hour", -1),
                        minute = args.optInt("minute", -1),
                        message = args.optString("message").takeIf { it.isNotBlank() }
                    )
                    "set_timer" -> setTimer(
                        seconds = args.optInt("seconds", 0),
                        message = args.optString("message").takeIf { it.isNotBlank() }
                    )
                    "call_contact" -> callContact(
                        target = args.optString("target"),
                        confirmed = args.optBoolean("confirmed", false)
                    )
                    "set_voice" -> setVoice(args.optString("name"))
                    "task_done" -> {
                        val summary = args.optString("summary", "Task completed.")
                        onTaskDone(summary)
                        JSONObject().put("status", "done").put("summary", summary)
                    }
                    else -> JSONObject().put("error", "Unknown tool: $name")
                }
            }
        } catch (t: Throwable) {
            JSONObject().put("error", t.message ?: "Tool execution failed or timed out")
        }
    }

    private inline fun requireAccessibility(block: (JarvisAccessibilityService) -> JSONObject): JSONObject {
        val svc = JarvisAccessibilityService.instance
            ?: return JSONObject().apply {
                put("error", "Phone Control accessibility service is not enabled.")
                put("action_required", "Enable Jarvis in Android Accessibility settings manually.")
            }
        return block(svc)
    }

    private fun openApp(appName: String): JSONObject {
        val query = appName.trim()
        if (query.isEmpty()) return JSONObject().put("error", "App name is required")
        if (PhoneControlSafety.isBlockedAppQuery(query)) {
            return JSONObject().put("blocked", true).put("error", "Banking and payment apps are blocked.")
        }

        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)

        val match = apps.firstOrNull { ri ->
            val label = ri.loadLabel(pm).toString()
            val pkg = ri.activityInfo.packageName
            label.equals(query, ignoreCase = true) || pkg.equals(query, ignoreCase = true)
        } ?: apps.firstOrNull { ri ->
            val label = ri.loadLabel(pm).toString()
            val pkg = ri.activityInfo.packageName
            label.contains(query, ignoreCase = true) || pkg.contains(query, ignoreCase = true)
        } ?: return JSONObject().put("error", "App '$query' not found")

        val pkg = match.activityInfo.packageName
        if (PhoneControlSafety.isBlockedPackage(pkg)) {
            return JSONObject().put("blocked", true).put("error", "Banking and payment apps are blocked.")
        }

        val launch = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return JSONObject().put("error", "Unable to launch $pkg")

        context.startActivity(launch)
        return JSONObject().apply {
            put("status", "opened")
            put("app_name", match.loadLabel(pm).toString())
            put("package", pkg)
        }
    }

    private fun openUrl(rawUrl: String): JSONObject {
        val normalized = rawUrl.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        val uri = runCatching { Uri.parse(normalized) }.getOrNull()
            ?: return JSONObject().put("error", "Invalid URL")
        if (uri.scheme != "http" && uri.scheme != "https") {
            return JSONObject().put("error", "Only http and https URLs are allowed")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return JSONObject().put("status", "opened").put("url", normalized)
    }

    private fun controlMedia(action: String): JSONObject {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val keyCode = when (action.lowercase()) {
            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return JSONObject().put("error", "Unsupported media action: $action")
        }
        val now = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        return JSONObject().put("status", "dispatched").put("action", action)
    }

    private fun setVolume(stream: String, percent: Int?, direction: String?): JSONObject {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val streamType = when (stream.lowercase()) {
            "media" -> AudioManager.STREAM_MUSIC
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            "call" -> AudioManager.STREAM_VOICE_CALL
            else -> return JSONObject().put("error", "Unknown audio stream: $stream")
        }
        val maxVol = audioManager.getStreamMaxVolume(streamType)
        val current = audioManager.getStreamVolume(streamType)

        when {
            percent != null -> {
                val target = ((percent.coerceIn(0, 100) / 100f) * maxVol).toInt().coerceIn(0, maxVol)
                audioManager.setStreamVolume(streamType, target, 0)
            }
            direction.equals("mute", ignoreCase = true) -> {
                audioManager.setStreamVolume(streamType, 0, 0)
            }
            direction.equals("up", ignoreCase = true) -> {
                val target = (current + maxOf(1, maxVol / 10)).coerceAtMost(maxVol)
                audioManager.setStreamVolume(streamType, target, 0)
            }
            direction.equals("down", ignoreCase = true) -> {
                val target = (current - maxOf(1, maxVol / 10)).coerceAtLeast(0)
                audioManager.setStreamVolume(streamType, target, 0)
            }
            else -> return JSONObject().put("error", "Provide percent or direction")
        }

        val updated = audioManager.getStreamVolume(streamType)
        return JSONObject().apply {
            put("status", "updated")
            put("stream", stream)
            put("volume", updated)
            put("max_volume", maxVol)
        }
    }

    private fun setFlashlight(enabled: Boolean): JSONObject {
        val camManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val torchCameraId = camManager.cameraIdList.firstOrNull { id ->
            val chars = camManager.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
            hasFlash && lensFacing == CameraCharacteristics.LENS_FACING_BACK
        } ?: camManager.cameraIdList.firstOrNull { id ->
            camManager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return JSONObject().put("error", "No flashlight hardware available")

        camManager.setTorchMode(torchCameraId, enabled)
        return JSONObject().put("status", "updated").put("enabled", enabled)
    }

    private fun setAlarm(hour: Int, minute: Int, message: String?): JSONObject {
        if (hour !in 0..23 || minute !in 0..59) {
            return JSONObject().put("error", "Invalid alarm time $hour:$minute")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!message.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return JSONObject().put("status", "alarm_set").put("hour", hour).put("minute", minute)
    }

    private fun setTimer(seconds: Int, message: String?): JSONObject {
        if (seconds <= 0) {
            return JSONObject().put("error", "Timer duration must be greater than 0 seconds")
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!message.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return JSONObject().put("status", "timer_started").put("seconds", seconds)
    }

    private fun callContact(target: String, confirmed: Boolean): JSONObject {
        val clean = target.trim()
        if (clean.isEmpty()) return JSONObject().put("error", "Contact or phone number is required")

        val resolved = resolvePhoneNumber(clean)
            ?: return JSONObject().put("error", "Could not find phone number for '$clean'")

        val key = resolved.number.filter { it.isDigit() || it == '+' }
        if (!confirmed && !confirmedCallTargets.contains(key)) {
            return JSONObject().apply {
                put("status", "confirmation_required")
                put("contact_name", resolved.displayName)
                put("phone_number", resolved.number)
                put("message", "Ask the user to confirm calling ${resolved.displayName} (${resolved.number}) before calling again with confirmed=true.")
            }
        }

        confirmedCallTargets.add(key)
        val hasCallPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(resolved.number)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return JSONObject().apply {
            put("status", if (hasCallPerm) "calling" else "dialer_opened")
            put("contact_name", resolved.displayName)
            put("phone_number", resolved.number)
        }
    }

    private fun resolvePhoneNumber(query: String): ResolvedContact? {
        val digits = query.filter { it.isDigit() || it == '+' }
        if (digits.length >= 3 && query.all { it.isDigit() || it in "+-() " }) {
            return ResolvedContact(displayName = query, number = query)
        }
        val hasContacts = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts) return null

        val uri = Uri.withAppendedPath(
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
            Uri.encode(query)
        )
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0) ?: query
                val number = cursor.getString(1) ?: return null
                return ResolvedContact(name, number)
            }
        }
        return null
    }

    private fun setVoice(name: String): JSONObject {
        val normalized = JarvisVoices.normalize(name)
            ?: return JSONObject().apply {
                put("error", "Invalid voice '$name'. Supported voices: ${JarvisVoices.ALL.joinToString(", ")}")
            }
        preferences.setVoice(normalized)
        onVoiceChangeRequested(normalized)
        return JSONObject().apply {
            put("status", "voice_updated")
            put("voice", normalized)
            put("message", "Voice set to $normalized. Reconnecting after this response.")
        }
    }

    private data class ResolvedContact(val displayName: String, val number: String)

    companion object {
        const val MAX_STEPS = 25
        const val TOOL_TIMEOUT_MS = 5000L
    }
}
