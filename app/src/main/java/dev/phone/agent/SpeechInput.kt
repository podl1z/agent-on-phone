package dev.phone.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

val voiceModes =
    linkedMapOf(
        "auto" to "Авто",
        "local" to "На устройстве",
        "system" to "Системная служба",
        "window" to "Системное окно",
    )

fun Context.canRecord() =
    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

fun speechIntent(local: Boolean = false) =
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, local)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

data class SpeechServices(val local: Boolean, val system: Boolean, val window: Boolean) {
    fun order(mode: String): List<String> {
        val available =
            listOfNotNull(
                "local".takeIf { local },
                "system".takeIf { system },
                "window".takeIf { window },
            )
        return if (mode == "auto") available else available.filter { it == mode }
    }
}

fun Context.speechServices() =
    SpeechServices(
        Build.VERSION.SDK_INT >= 31 &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }
                .getOrDefault(false),
        runCatching { SpeechRecognizer.isRecognitionAvailable(this) }.getOrDefault(false),
        runCatching { speechIntent().resolveActivity(packageManager) != null }.getOrDefault(false),
    )

private const val START_FAILED = -1
private const val SERVICE_TIMEOUT = -2
const val MIC_DENIED =
    "Доступ к микрофону запрещён для агента. Разреши его в настройках Android или выбери «Системное окно»."

fun retrySpeech(error: Int, granted: Boolean) =
    granted &&
        error != SpeechRecognizer.ERROR_NO_MATCH &&
        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT

fun speechIssue(error: Int, granted: Boolean): String {
    if (!granted) return MIC_DENIED
    return when (error) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Не расслышал. Попробуй ещё раз."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Доступ у агента есть. Служба распознавания отклонила запрос. Проверь её разрешения и общий доступ к микрофону."
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
            "Служба не распознаёт русский язык. Проверь языковой пакет или выбери другой режим ввода."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Служба распознавания занята. Попробуй ещё раз."
        SpeechRecognizer.ERROR_AUDIO ->
            "Служба не получила звук. Проверь, свободен ли микрофон и включён ли он в Android."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Службе распознавания не удалось подключиться к сети."
        SERVICE_TIMEOUT -> "Служба распознавания не ответила."
        else -> "Не удалось запустить распознавание. Проверь «Голосовой ввод» в настройках."
    }
}

// One user tap starts at most one attempt per available engine. Destroyed engines cannot deliver
// results into a later recording, even if they post a late callback after cancel().
class SpeechInput(
    private val context: Context,
    private val report: (String) -> Unit,
    private val warn: (String) -> Unit,
    private val external: () -> Boolean,
    private val done: (String) -> Unit,
    private val progress: (String?, Float?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var timeout: Runnable? = null

    fun stop() {
        timeout?.let { handler.removeCallbacks(it) }
        timeout = null
        val old = recognizer ?: return
        recognizer = null
        runCatching { old.cancel() }
        runCatching { old.destroy() }
    }

    fun listen(mode: String) {
        stop()
        val order = context.speechServices().order(mode)
        if (order.isEmpty()) {
            val text =
                if (mode == "auto")
                    "Android не нашёл службу распознавания речи. Проверь «Голосовой ввод» в настройках."
                else "Режим «${voiceModes[mode]}» недоступен. Выбери «Авто» в настройках."
            report(text)
            fail(text)
            return
        }
        start(order)
    }

    private fun fail(text: String) {
        warn(text)
        done("")
    }

    private fun start(order: List<String>) {
        val mode = order.first()
        if (mode == "window") {
            if (!external()) {
                val text =
                    "Android не открыл окно распознавания. Проверь установленную речевую службу."
                report(text)
                fail(text)
            }
            return
        }
        fun failure(code: Int) {
            stop()
            val granted = context.canRecord()
            val text = speechIssue(code, granted)
            report("${voiceModes[mode]} · $code. $text")
            if (order.size > 1 && retrySpeech(code, granted)) start(order.drop(1)) else fail(text)
        }
        val local = mode == "local"
        try {
            val engine =
                if (local && Build.VERSION.SDK_INT >= 31)
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                else SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = engine
            fun watchdog(ms: Long, error: Int = SERVICE_TIMEOUT) {
                if (recognizer !== engine) return
                timeout?.let { handler.removeCallbacks(it) }
                timeout =
                    Runnable { if (recognizer === engine) failure(error) }
                        .also {
                            handler.postDelayed(it, ms)
                        }
            }
            engine.setRecognitionListener(
                object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) =
                        watchdog(20000, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)

                    override fun onBeginningOfSpeech() = watchdog(60000)

                    override fun onEndOfSpeech() = watchdog(12000)

                    override fun onRmsChanged(rmsdB: Float) {
                        if (recognizer === engine && rmsdB.isFinite())
                            progress(null, (rmsdB + 2f) / 12f)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (recognizer !== engine) return
                        val words =
                            partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                ?.take(300) ?: return
                        progress(if (Secrets.matches(words)) "…" else words, null)
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit

                    override fun onError(error: Int) {
                        if (recognizer === engine) failure(error)
                    }

                    override fun onResults(results: Bundle?) {
                        if (recognizer !== engine) return
                        val text =
                            results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                        if (text.isEmpty()) failure(SpeechRecognizer.ERROR_NO_MATCH)
                        else {
                            stop()
                            done(text)
                        }
                    }
                }
            )
            watchdog(8000)
            engine.startListening(
                speechIntent(local).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            )
        } catch (_: RuntimeException) {
            failure(START_FAILED)
        }
    }
}

// Called on the main thread only while diagnostics are open. This asks for capabilities,
// without starting the microphone or downloading a language model.
@RequiresApi(33)
suspend fun checkRussian(context: Context, local: Boolean): String {
    val unknown = "нет сведений"
    val recognizer =
        try {
            if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)
        } catch (_: RuntimeException) {
            return unknown
        }
    try {
        return withTimeoutOrNull(3500) {
            suspendCancellableCoroutine { result ->
                recognizer.checkRecognitionSupport(
                    speechIntent(local),
                    context.mainExecutor,
                    object : RecognitionSupportCallback {
                        override fun onError(error: Int) {
                            if (result.isActive) result.resume("нет сведений (код $error)")
                        }

                        override fun onSupportResult(support: RecognitionSupport) {
                            fun List<String>.russian() = any {
                                it.replace('_', '-').substringBefore('-').equals("ru", true)
                            }
                            val answer =
                                when {
                                    support.installedOnDeviceLanguages.russian() -> "установлен"
                                    !local && support.onlineLanguages.russian() ->
                                        "доступен по сети"
                                    support.pendingOnDeviceLanguages.russian() ->
                                        "загрузка запланирована"
                                    support.supportedOnDeviceLanguages.russian() -> "нужно скачать"
                                    support.installedOnDeviceLanguages.isEmpty() &&
                                        support.onlineLanguages.isEmpty() &&
                                        support.supportedOnDeviceLanguages.isEmpty() -> unknown
                                    else -> "не указан службой"
                                }
                            if (result.isActive) result.resume(answer)
                        }
                    },
                )
            }
        } ?: unknown
    } catch (_: IllegalStateException) {
        return unknown
    } catch (_: SecurityException) {
        return unknown
    } finally {
        runCatching { recognizer.destroy() }
    }
}
