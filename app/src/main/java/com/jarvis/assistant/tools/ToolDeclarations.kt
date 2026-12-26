package com.jarvis.assistant.tools

import org.json.JSONArray
import org.json.JSONObject

object ToolDeclarations {

    fun buildDeclarationsArray(): JSONArray {
        return JSONArray().apply {
            put(
                fn(
                    name = "inspect_screen",
                    description = "Inspect the current Android screen accessibility tree, returning visible window package, interactive elements, text, labels, bounds, and scrollability.",
                    properties = JSONObject(),
                    required = emptyList()
                )
            )
            put(
                fn(
                    name = "tap",
                    description = "Tap an on-screen element by text, content_description, view_id, or screen x/y coordinates.",
                    properties = JSONObject().apply {
                        put("text", prop("string", "Visible text on the element to tap"))
                        put("content_description", prop("string", "Accessibility content description to match"))
                        put("view_id", prop("string", "View resource ID substring to match"))
                        put("x", prop("integer", "Screen X coordinate in pixels"))
                        put("y", prop("integer", "Screen Y coordinate in pixels"))
                        put("confirmed", prop("boolean", "Set true only after user explicitly confirmed a risky action like send, delete, buy, book, or pay"))
                    },
                    required = emptyList()
                )
            )
            put(
                fn(
                    name = "type_text",
                    description = "Type text into a target input field or currently focused input. Passwords, PINs, and card numbers are blocked.",
                    properties = JSONObject().apply {
                        put("text", prop("string", "Text to type into the field"))
                        put("target_hint", prop("string", "Optional hint, text, or view_id of the target input field"))
                    },
                    required = listOf("text")
                )
            )
            put(
                fn(
                    name = "scroll",
                    description = "Scroll the current screen in the given direction.",
                    properties = JSONObject().apply {
                        put("direction", propEnum("Direction to scroll", listOf("up", "down", "left", "right")))
                    },
                    required = listOf("direction")
                )
            )
            put(
                fn(
                    name = "press_key",
                    description = "Perform a global Android navigation or key action.",
                    properties = JSONObject().apply {
                        put(
                            "key",
                            propEnum(
                                "System key action",
                                listOf("BACK", "HOME", "RECENTS", "NOTIFICATIONS", "QUICK_SETTINGS", "ENTER")
                            )
                        )
                    },
                    required = listOf("key")
                )
            )
            put(
                fn(
                    name = "wait",
                    description = "Wait briefly for UI loading or animation to settle (up to 5000 ms).",
                    properties = JSONObject().apply {
                        put("duration_ms", prop("integer", "Milliseconds to wait, between 100 and 5000"))
                    },
                    required = listOf("duration_ms")
                )
            )
            put(
                fn(
                    name = "open_app",
                    description = "Open an installed Android application by app name or package name. Banking and payment apps are blocked.",
                    properties = JSONObject().apply {
                        put("app_name", prop("string", "App display name or package name"))
                    },
                    required = listOf("app_name")
                )
            )
            put(
                fn(
                    name = "open_url",
                    description = "Open a web URL in the default browser.",
                    properties = JSONObject().apply {
                        put("url", prop("string", "Full http or https URL"))
                    },
                    required = listOf("url")
                )
            )
            put(
                fn(
                    name = "media_control",
                    description = "Control active media playback.",
                    properties = JSONObject().apply {
                        put(
                            "action",
                            propEnum(
                                "Media command",
                                listOf("play_pause", "play", "pause", "next", "previous", "stop")
                            )
                        )
                    },
                    required = listOf("action")
                )
            )
            put(
                fn(
                    name = "set_volume",
                    description = "Adjust or mute an Android audio stream volume.",
                    properties = JSONObject().apply {
                        put(
                            "stream",
                            propEnum(
                                "Audio stream",
                                listOf("media", "ring", "alarm", "notification", "call")
                            )
                        )
                        put("percent", prop("integer", "Target volume percentage from 0 to 100"))
                        put("direction", propEnum("Optional relative adjustment", listOf("up", "down", "mute")))
                    },
                    required = listOf("stream")
                )
            )
            put(
                fn(
                    name = "set_flashlight",
                    description = "Turn the device rear flashlight torch on or off.",
                    properties = JSONObject().apply {
                        put("enabled", prop("boolean", "True to turn flashlight on, false to turn off"))
                    },
                    required = listOf("enabled")
                )
            )
            put(
                fn(
                    name = "set_alarm",
                    description = "Set an alarm on the device clock.",
                    properties = JSONObject().apply {
                        put("hour", prop("integer", "Hour of day in 24-hour format (0-23)"))
                        put("minute", prop("integer", "Minute (0-59)"))
                        put("message", prop("string", "Optional alarm label"))
                    },
                    required = listOf("hour", "minute")
                )
            )
            put(
                fn(
                    name = "set_timer",
                    description = "Start a countdown timer on the device clock.",
                    properties = JSONObject().apply {
                        put("seconds", prop("integer", "Duration in seconds (must be > 0)"))
                        put("message", prop("string", "Optional timer label"))
                    },
                    required = listOf("seconds")
                )
            )
            put(
                fn(
                    name = "call_contact",
                    description = "Place a phone call to a contact name or phone number. Requires explicit user confirmation before dialing uncalled contacts.",
                    properties = JSONObject().apply {
                        put("target", prop("string", "Contact display name or phone number"))
                        put("confirmed", prop("boolean", "True only after the user has explicitly confirmed placing this call"))
                    },
                    required = listOf("target")
                )
            )
            put(
                fn(
                    name = "set_voice",
                    description = "Change Jarvis's speaking voice. Valid voices: Aoede, Charon, Kore, Fenrir, Puck, Leda, Orus, Zephyr.",
                    properties = JSONObject().apply {
                        put(
                            "name",
                            propEnum(
                                "Voice name",
                                listOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr")
                            )
                        )
                    },
                    required = listOf("name")
                )
            )
            put(
                fn(
                    name = "task_done",
                    description = "Mark the multi-step device control task as complete and provide a brief summary.",
                    properties = JSONObject().apply {
                        put("summary", prop("string", "Short summary of what was completed"))
                    },
                    required = listOf("summary")
                )
            )
        }
    }

    private fun fn(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>
    ): JSONObject {
        return JSONObject().apply {
            put("name", name)
            put("description", description)
            put("parameters", JSONObject().apply {
                put("type", "OBJECT")
                put("properties", properties)
                if (required.isNotEmpty()) {
                    put("required", JSONArray(required))
                }
            })
        }
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().apply {
            put("type", type.uppercase())
            put("description", description)
        }

    private fun propEnum(description: String, values: List<String>): JSONObject =
        JSONObject().apply {
            put("type", "STRING")
            put("description", description)
            put("enum", JSONArray(values))
        }
}
