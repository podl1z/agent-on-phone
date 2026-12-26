package dev.phone.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val vm: Agent by viewModels()
    var speaking by mutableStateOf(false)
        private set

    private val voice by lazy {
        Voice(this, vm::show) { active -> runOnUiThread { speaking = active } }
    }
    private var waitingForSpeech by mutableStateOf(false)
    private var locationTask: Task? = null
    private val recording =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            if (allowed && vm.page == Page.CHAT) listen()
            else if (!allowed) vm.show("Микрофон недоступен. Команду можно ввести текстом.")
        }
    private val location =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val task = locationTask ?: (vm.pending as? Pending.Location)?.task
            locationTask = null
            if (task != null && vm.pending is Pending.Location) vm.execute(task, checked = true)
        }
    private val openFile =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && vm.page == Page.TRANSFER) vm.importFile(uri)
        }
    private val saveFile =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
            if (uri != null && vm.page == Page.MEMORY) vm.export(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppScreen(vm, this, waitingForSpeech) }
    }

    fun file() = safe {
        openFile.launch(arrayOf("text/*", "application/octet-stream", "application/markdown"))
    }

    fun export() = safe { saveFile.launch("agent-memory.md") }

    fun locate(task: Task) {
        locationTask = task
        location.launch(
            arrayOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
            )
        )
    }

    fun safe(block: () -> Unit): Boolean =
        try {
            block()
            true
        } catch (_: Exception) {
            vm.show("Не найдено приложение для этого действия.")
            false
        }

    fun link(url: String, forceBrowser: Boolean = false) = safe {
        startActivity(if (forceBrowser) Phone.webOnly(url) else Phone.browser(url))
    }

    fun signIn(url: String) = safe {
        require(url.startsWith("https://auth.openai.com/"))
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, url.toUri())
    }

    fun launch(option: Option) {
        vm.result(option, safe { startActivity(option.intent) })
    }

    fun listen() {
        if (waitingForSpeech) {
            quiet()
            return
        }
        if (vm.working) return
        if (
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            recording.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        waitingForSpeech = true
        voice.listen {
            waitingForSpeech = false
            if (it.isNotBlank() && vm.page == Page.CHAT) {
                if (vm.draft.isBlank()) vm.send(it) else vm.draft += " $it"
            }
        }
    }

    fun speak(text: String) = voice.speak(text)

    fun quiet() {
        waitingForSpeech = false
        voice.stop()
    }

    override fun onStop() {
        quiet()
        super.onStop()
    }

    override fun onDestroy() {
        voice.close()
        super.onDestroy()
    }
}

class Voice(
    private val context: Context,
    private val warn: (String) -> Unit,
    private val playback: (Boolean) -> Unit,
) {
    @Volatile private var utterance = ""
    private var recognizer: SpeechRecognizer? = null
    private var speaker: TextToSpeech? = null
    private var next = ""
    private var ready = false
    private val ru = Locale.forLanguageTag("ru-RU")

    fun stop() {
        recognizer?.let {
            recognizer = null
            it.cancel()
            it.destroy()
        }
        next = ""
        utterance = ""
        playback(false)
        speaker?.stop()
    }

    fun close() {
        stop()
        speaker?.shutdown()
        speaker = null
        ready = false
    }

    fun listen(result: (String) -> Unit) {
        stop()
        val onDevice =
            Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        start(onDevice, result)
    }

    private fun start(local: Boolean, done: (String) -> Unit) {
        try {
            val engine =
                when {
                    local && Build.VERSION.SDK_INT >= 31 ->
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    SpeechRecognizer.isRecognitionAvailable(context) ->
                        SpeechRecognizer.createSpeechRecognizer(context)
                    else -> {
                        warn("Установи службу распознавания речи с поддержкой русского языка.")
                        done("")
                        return
                    }
                }
            recognizer = engine
            engine.setRecognitionListener(
                object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit

                    override fun onBeginningOfSpeech() = Unit

                    override fun onRmsChanged(rmsdB: Float) = Unit

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() = Unit

                    override fun onPartialResults(partialResults: Bundle?) = Unit

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit

                    override fun onError(error: Int) {
                        if (recognizer !== engine) return
                        stop()
                        if (local && error in listOf(4, 5, 12, 13)) {
                            start(false, done)
                            return
                        }
                        warn(
                            when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH,
                                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                    "Не расслышал. Попробуй ещё раз."
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                                    "Нужен доступ к микрофону."
                                else ->
                                    "Распознавание недоступно. Проверь русский голосовой пакет и соединение."
                            }
                        )
                        done("")
                    }

                    override fun onResults(results: Bundle?) {
                        if (recognizer !== engine) return
                        val text =
                            results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                .orEmpty()
                        stop()
                        done(text)
                    }
                }
            )
            engine.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, ru.toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, local)
            )
        } catch (_: RuntimeException) {
            stop()
            warn("Не удалось запустить распознавание.")
            done("")
        }
    }

    fun speak(text: String) {
        if (recognizer != null) return
        next = text.take(TextToSpeech.getMaxSpeechInputLength())
        if (speaker == null) {
            speaker =
                TextToSpeech(context) { status ->
                    val tts = speaker ?: return@TextToSpeech
                    ready = status == TextToSpeech.SUCCESS && tts.setLanguage(ru) >= 0
                    if (ready) {
                        tts.setOnUtteranceProgressListener(
                            object : UtteranceProgressListener() {
                                override fun onStart(id: String) {
                                    if (id == utterance) playback(true)
                                }

                                override fun onDone(id: String) {
                                    if (id == utterance) playback(false)
                                }

                                @Deprecated("Compatibility callback")
                                override fun onError(id: String) {
                                    if (id == utterance) playback(false)
                                }
                            }
                        )
                        play()
                    } else {
                        warn("Озвучивание недоступно. Проверь русский голосовой пакет.")
                        tts.shutdown()
                        speaker = null
                    }
                }
        } else if (ready) play()
    }

    private fun play() {
        if (next.isNotBlank()) {
            utterance = uid()
            if (
                speaker?.speak(next, TextToSpeech.QUEUE_FLUSH, null, utterance) ==
                    TextToSpeech.ERROR
            ) {
                playback(false)
                warn("Не удалось озвучить ответ.")
            }
        }
        next = ""
    }
}
