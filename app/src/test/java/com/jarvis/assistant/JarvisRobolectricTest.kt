package com.jarvis.assistant

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jarvis.assistant.tools.ToolDeclarations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class JarvisRobolectricTest {

    @Test
    fun `app name and speaking orb assets exist`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Jarvis", context.getString(R.string.app_name))
        val orbAssets = context.assets.list("speaking-orb")?.toSet().orEmpty()
        assertTrue(orbAssets.contains("speaking-orb.js"))
        assertTrue(orbAssets.contains("index.html"))
        val voskAssets = context.assets.list("vosk-model-small-en-us-0.15")?.toSet().orEmpty()
        assertTrue(voskAssets.contains("uuid"))
    }

    @Test
    fun `all 16 tools are declared`() {
        val declarations = ToolDeclarations.buildDeclarationsArray()
        assertEquals(16, declarations.length())
        val names = (0 until declarations.length())
            .map { declarations.getJSONObject(it).getString("name") }
            .toSet()
        assertEquals(
            setOf(
                "inspect_screen", "tap", "type_text", "scroll", "press_key", "wait",
                "open_app", "open_url", "media_control", "set_volume", "set_flashlight",
                "set_alarm", "set_timer", "call_contact", "set_voice", "task_done"
            ),
            names
        )
    }
}
