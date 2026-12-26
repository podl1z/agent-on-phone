package dev.phone.agent

import android.speech.SpeechRecognizer.*
import org.junit.Assert.*
import org.junit.Test

class SpeechInputTest {
    @Test
    fun autoOrderAndExplicitModeIsolation() {
        val all = SpeechServices(true, true, true)
        assertEquals(listOf("local", "system", "window"), all.order("auto"))
        for (single in listOf("local", "system", "window")) assertEquals(
            listOf(single),
            all.order(single),
        )
        val limited = all.copy(local = false)
        assertTrue(limited.order("local").isEmpty())
        assertEquals(listOf("system", "window"), limited.order("auto"))
        assertEquals(listOf("window"), limited.copy(system = false).order("auto"))
        assertTrue(SpeechServices(false, false, false).order("auto").isEmpty())
    }

    @Test
    fun providerPermissionIsDifferentFromAgentPermission() {
        assertTrue(retrySpeech(ERROR_INSUFFICIENT_PERMISSIONS, true))
        assertFalse(retrySpeech(ERROR_INSUFFICIENT_PERMISSIONS, false))
        assertEquals(MIC_DENIED, speechIssue(ERROR_INSUFFICIENT_PERMISSIONS, false))
        assertNotEquals(MIC_DENIED, speechIssue(ERROR_INSUFFICIENT_PERMISSIONS, true))
        assertTrue(speechIssue(ERROR_INSUFFICIENT_PERMISSIONS, true).contains("Служба"))
        assertTrue(retrySpeech(ERROR_LANGUAGE_NOT_SUPPORTED, true))
        assertTrue(retrySpeech(ERROR_LANGUAGE_UNAVAILABLE, true))
        assertFalse(retrySpeech(ERROR_NO_MATCH, true))
        assertFalse(retrySpeech(ERROR_SPEECH_TIMEOUT, true))
        assertFalse(retrySpeech(ERROR_AUDIO, false))
    }
}
