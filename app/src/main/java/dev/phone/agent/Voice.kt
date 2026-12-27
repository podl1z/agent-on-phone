package dev.phone.agent

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

// Serialise callbacks on the main thread. A stopped utterance must never reopen the mic.
class Voice(
    private val context: Context,
    private val warn: (String) -> Unit,
    private val playback: (Boolean) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var speaker: TextToSpeech? = null
    private var initializing = false
    private var playbackLimit = 0L
    private var utterance: String? = null
    private var pending = ""
    private var complete: ((Boolean) -> Unit)? = null
    private val timeout = Runnable { fail("Озвучивание не отвечает. Проверь голосовой пакет.") }

    fun stop() {
        handler.removeCallbacks(timeout)
        complete = null
        pending = ""
        utterance = null
        playback(false)
        speaker?.stop()
    }

    fun close() {
        stop()
        speaker?.shutdown()
        speaker = null
        initializing = false
    }

    private fun fail(message: String) {
        val done = complete
        close()
        warn(message)
        done?.invoke(false)
    }

    fun speak(text: String, done: (Boolean) -> Unit = {}) {
        stop()
        pending = text.trim()
        complete = done
        handler.postDelayed(timeout, 10000)
        if (speaker != null) {
            if (!initializing) play()
            return
        }
        initializing = true
        var created: TextToSpeech? = null
        try {
            created =
                TextToSpeech(context) { result ->
                    handler.post {
                        val engine = created ?: return@post
                        if (speaker !== engine) return@post
                        initializing = false
                        if (
                            result != TextToSpeech.SUCCESS ||
                                engine.setLanguage(Locale.forLanguageTag("ru-RU")) < 0
                        ) {
                            if (complete != null)
                                fail("Озвучивание недоступно. Проверь русский голосовой пакет.")
                            else close()
                            return@post
                        }
                        engine.setOnUtteranceProgressListener(listener)
                        if (complete != null) play()
                    }
                }
            speaker = created
        } catch (_: RuntimeException) {
            fail("Не удалось запустить озвучивание.")
        }
    }

    private val listener =
        object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                handler.post {
                    if (id == utterance) {
                        handler.removeCallbacks(timeout)
                        handler.postDelayed(timeout, playbackLimit)
                        playback(true)
                    }
                }
            }

            override fun onDone(id: String) {
                handler.post { if (id == utterance) play() }
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(id: String) {
                handler.post { if (id == utterance) fail("Не удалось озвучить ответ.") }
            }

            override fun onStop(id: String, interrupted: Boolean) {
                handler.post { if (id == utterance) fail("Озвучивание прервано.") }
            }
        }

    private fun play() {
        handler.removeCallbacks(timeout)
        if (pending.isEmpty()) {
            utterance = null
            playback(false)
            val done = complete
            complete = null
            done?.invoke(true)
            return
        }
        val limit = minOf(1200, TextToSpeech.getMaxSpeechInputLength())
        var cut = minOf(limit, pending.length)
        if (pending.length > limit) {
            val space = pending.lastIndexOfAny(charArrayOf(' ', '\n'), limit)
            if (space > limit / 2) cut = space
            if (pending[cut - 1].isHighSurrogate()) cut--
        }
        val chunk = pending.take(cut)
        pending = pending.drop(cut).trimStart()
        utterance = uid()
        playbackLimit = 15000L + 220L * chunk.length
        handler.postDelayed(timeout, 10000)
        if (
            speaker?.speak(chunk, TextToSpeech.QUEUE_FLUSH, null, utterance) != TextToSpeech.SUCCESS
        )
            fail("Не удалось озвучить ответ.")
    }
}
