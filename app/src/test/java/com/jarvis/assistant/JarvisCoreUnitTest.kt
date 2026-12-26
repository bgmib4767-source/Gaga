package com.jarvis.assistant

import com.jarvis.assistant.data.JarvisVoices
import com.jarvis.assistant.live.PromptBuilder
import com.jarvis.assistant.tools.PhoneControlSafety
import com.jarvis.assistant.wake.WakeWordEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisCoreUnitTest {

    @Test
    fun `safety blocks banking apps, sensitive inputs, and risky labels`() {
        assertTrue(PhoneControlSafety.isBlockedPackage("com.google.android.apps.nbu.paisa.user"))
        assertTrue(PhoneControlSafety.isBlockedAppQuery("Google Pay"))
        assertTrue(PhoneControlSafety.isSensitiveFieldLabel("Enter your PIN"))
        assertTrue(PhoneControlSafety.looksLikeCardOrPinSecret("4111 1111 1111 1111"))
        assertFalse(PhoneControlSafety.looksLikeCardOrPinSecret("Hello world"))
        assertTrue(PhoneControlSafety.isRiskyActionLabel("Send message"))
        assertTrue(PhoneControlSafety.isRiskyActionLabel("Confirm payment"))
    }

    @Test
    fun `voices and wake phrases match specification`() {
        assertEquals("Kore", JarvisVoices.DEFAULT_VOICE)
        assertEquals(8, JarvisVoices.ALL.size)
        assertEquals("Aoede", JarvisVoices.normalize("aoede"))
        assertNull(JarvisVoices.normalize("UnknownVoice"))
        assertEquals(setOf("hey jarvis", "ok jarvis", "jarvis"), WakeWordEngine.WAKE_PHRASES)
    }

    @Test
    fun `prompt builder includes user name and languages`() {
        val prompt = PromptBuilder.buildSystemInstruction(userName = "Alex", language = "Auto")
        assertTrue(prompt.contains("Alex"))
        assertTrue(prompt.contains("Telugu"))
        assertTrue(prompt.contains("Hindi"))
        assertTrue(prompt.contains("English"))
    }
}
