package dev.phone.agent

enum class DialogPhase(val title: String) {
    FINISHED("Завершено"),
    LISTENING("Слушаю"),
    THINKING("Думаю"),
    SPEAKING("Отвечаю"),
    PAUSED("Пауза"),
}

data class DialogStatus(
    val phase: DialogPhase = DialogPhase.FINISHED,
    val partial: String = "",
    val level: Float = 0f,
    val hint: String = "",
) {
    val active
        get() = phase != DialogPhase.FINISHED
}

// Only the visible activity owns a session. No audio, partials or callbacks are persisted.
// Each transition invalidates callbacks from the preceding operation, even within one turn.
class VoiceDialog(private val port: Port) {
    interface Port {
        fun render(status: DialogStatus)

        fun stopAudio()

        fun listen(token: Long, automatic: Boolean)

        fun submit(token: Long, text: String)

        fun speak(token: Long, text: String)

        fun afterPlayback(token: Long)
    }

    var status = DialogStatus()
        private set

    private var generation = 0L
    private var manual = false

    private fun set(phase: DialogPhase, hint: String = ""): Long {
        generation++
        status = DialogStatus(phase, hint = hint)
        port.render(status)
        return generation
    }

    fun current(token: Long, phase: DialogPhase) = token == generation && status.phase == phase

    fun start() {
        if (
            !status.active ||
                status.phase == DialogPhase.PAUSED ||
                status.phase == DialogPhase.SPEAKING
        )
            begin(false)
    }

    private fun begin(automatic: Boolean) {
        manual = false
        val token = set(DialogPhase.LISTENING)
        port.stopAudio()
        port.listen(token, automatic)
    }

    fun progress(token: Long, words: String? = null, level: Float? = null) {
        if (!current(token, DialogPhase.LISTENING)) return
        status =
            status.copy(
                partial = words ?: status.partial,
                level = level?.coerceIn(0f, 1f) ?: status.level,
            )
        port.render(status)
    }

    fun heard(token: Long, text: String, external: Boolean = false) {
        if (!current(token, DialogPhase.LISTENING)) return
        val trimmed = text.trim()
        when (trimmed.lowercase().trimEnd('.', '!', '?', '…', ',')) {
            "",
            "стоп",
            "закончи разговор",
            "заверши разговор" -> finish()
            "пауза",
            "поставь на паузу" -> pause()
            else -> {
                manual = external
                val next = set(DialogPhase.THINKING)
                port.stopAudio()
                port.submit(next, trimmed)
            }
        }
    }

    // A null reply means an action, confirmation, cancellation or error. Do not start a new turn.
    fun answered(token: Long, text: String?) {
        if (!current(token, DialogPhase.THINKING)) return
        if (text.isNullOrBlank()) finish()
        else port.speak(set(DialogPhase.SPEAKING, if (manual) "После ответа — пауза" else ""), text)
    }

    fun playbackFinished(token: Long, success: Boolean) {
        if (!current(token, DialogPhase.SPEAKING)) return
        when {
            !success -> pause("Ответ в чате. Проверь русский голос в Android.")
            manual -> pause("Нажми «Продолжить» для следующей реплики.")
            else -> port.afterPlayback(set(DialogPhase.SPEAKING))
        }
    }

    fun ready(token: Long) {
        if (current(token, DialogPhase.SPEAKING)) begin(true)
    }

    fun pause(hint: String = "") {
        if (!status.active) return
        set(DialogPhase.PAUSED, hint)
        port.stopAudio()
    }

    fun finish() {
        if (!status.active) return
        set(DialogPhase.FINISHED)
        port.stopAudio()
    }
}
