package dev.phone.agent

import org.junit.Assert.*
import org.junit.Test

class VoiceDialogTest : VoiceDialog.Port {
    private val dialog = VoiceDialog(this)
    private var token = 0L
    private val calls = mutableListOf<String>()

    override fun render(status: DialogStatus) = Unit

    override fun stopAudio() {
        calls += "stop"
    }

    override fun listen(token: Long, automatic: Boolean) {
        this.token = token
        calls += "mic $automatic"
    }

    override fun submit(token: Long, text: String) {
        this.token = token
        calls += text
    }

    override fun speak(token: Long, text: String) {
        this.token = token
        calls += "tts $text"
    }

    override fun afterPlayback(token: Long) {
        this.token = token
        calls += "delay"
    }

    @Test
    fun timerFollowUpOnlyAfterPlayback() {
        dialog.start()
        dialog.progress(token, "Поставь", 2f)
        assertEquals(1f, dialog.status.level)
        assertEquals("Поставь", dialog.status.partial)
        val first = token
        dialog.heard(token, "Поставь таймер")
        dialog.heard(first, "Дубль")
        dialog.answered(token, "На сколько?")
        assertEquals("", dialog.status.partial)
        dialog.playbackFinished(token, true)
        assertEquals("delay", calls.last())
        dialog.ready(token)
        dialog.heard(token, "На десять минут")
        dialog.answered(token, null)
        assertFalse(dialog.status.active)
        assertEquals(
            listOf(
                "mic false",
                "Поставь таймер",
                "tts На сколько?",
                "delay",
                "mic true",
                "На десять минут",
            ),
            calls.filterNot { it == "stop" },
        )
    }

    @Test
    fun controlsNeverReachChat() {
        for (command in listOf("стоп!", "Закончи разговор.", "", "Пауза")) {
            dialog.start()
            dialog.heard(token, command)
            if (command == "Пауза") assertEquals(DialogPhase.PAUSED, dialog.status.phase)
            else assertFalse(dialog.status.active)
            dialog.finish()
        }
        assertTrue(calls.all { it == "stop" || it == "mic false" })
    }

    @Test
    fun interruptAndIgnoreStaleEvents() {
        dialog.start()
        dialog.heard(token, "привет")
        dialog.answered(token, "да")
        val playback = token
        dialog.start()
        val second = token
        dialog.playbackFinished(playback, true)
        dialog.progress(second, "второй")
        dialog.pause()
        dialog.start()
        dialog.heard(second, "Старая команда")
        assertFalse("Старая команда" in calls)
        assertEquals(DialogStatus(DialogPhase.LISTENING), dialog.status)
        dialog.heard(token, "ответ")
        dialog.finish()
        dialog.answered(token, "запоздалый ответ")
        assertFalse(dialog.status.active)
    }

    @Test
    fun externalWindowOrTtsFailureRequiresManualResume() {
        for (external in listOf(true, false)) {
            dialog.start()
            dialog.heard(token, "проверка", external)
            dialog.answered(token, "ответ")
            dialog.playbackFinished(token, external)
            assertEquals(DialogPhase.PAUSED, dialog.status.phase)
            assertFalse("delay" in calls)
        }
    }

    @Test
    fun exitingDuringDelayCannotRestartAudio() {
        dialog.start()
        dialog.heard(token, "вопрос")
        dialog.answered(token, "ответ")
        dialog.playbackFinished(token, true)
        dialog.finish()
        dialog.ready(token)
        assertEquals(1, calls.count { it.startsWith("mic") })
    }
}
