package dev.phone.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import java.util.Locale

open class MainActivity : ComponentActivity() {
    val compact
        get() = this is QuickActivity

    internal val access
        get() = (application as AgentApp).quick

    private val vm
        get() = (application as AgentApp).agent

    var speaking by mutableStateOf(false)
        private set

    private val voice by lazy {
        Voice(this, vm::show) { active -> runOnUiThread { speaking = active } }
    }
    private var waitingForSpeech by mutableStateOf(false)
    private var windowChat: String? = null
    private val speechWindow =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val chat = windowChat ?: return@registerForActivityResult
            windowChat = null
            // A translucent speech window can return without ever stopping this activity.
            waitingForSpeech = false
            if (vm.current.id != chat) return@registerForActivityResult
            if (result.resultCode == RESULT_OK) {
                val text =
                    result.data
                        ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                        ?.firstOrNull()
                        .orEmpty()
                        .trim()
                if (text.isEmpty()) vm.show("Не расслышал. Попробуй ещё раз.")
                recognized(text)
            } else if (result.resultCode != RESULT_CANCELED) {
                vm.voiceIssue = "Системное окно · код ${result.resultCode}"
                vm.show("Служба распознавания не вернула текст.")
            }
        }
    private val input by lazy {
        SpeechInput(
            this,
            { vm.voiceIssue = it },
            vm::show,
            {
                windowChat = vm.current.id
                runCatching { speechWindow.launch(speechIntent()) }
                    .onFailure { windowChat = null }
                    .isSuccess
            },
            ::recognized,
        )
    }
    private var locationTask: Task? = null
    private val recording =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            if (allowed && (compact || vm.page == Page.CHAT)) listen()
            else if (!allowed) {
                vm.voiceIssue = MIC_DENIED
                vm.show(MIC_DENIED)
            }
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
        windowChat = savedInstanceState?.getString("windowChat")
        if (compact) {
            val overScrim = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            enableEdgeToEdge(statusBarStyle = overScrim, navigationBarStyle = overScrim)
        } else enableEdgeToEdge()
        if (!compact) access.publishShortcut()
        setContent { AppScreen(vm, this, waitingForSpeech) }
    }

    override fun onStart() {
        super.onStart()
        access.activityStarted()
    }

    fun expand() {
        quiet()
        if (vm.loaded && vm.prefs.seen && vm.page != Page.TRANSFER) vm.navigate(Page.CHAT)
        if (
            safe {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                )
            }
        )
            finish()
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
        if ((vm.pending as? Pending.Launch)?.option !== option || isFinishing) return
        val success =
            if (option.app == null)
                safe {
                    val intent = Intent(option.intent)
                    if (compact) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                }
            else
                (listOf(option.app.pkg) + option.alternatives).any { pkg ->
                    openApp(pkg, Intent(option.intent).setPackage(pkg))
                }
        vm.result(option, success)
        if (compact && success) finish()
    }

    private fun openApp(pkg: String, launcher: Intent): Boolean {
        // Always target the chosen package. Never send a generic deep link to another client.
        if (
            runCatching {
                startActivity(packageManager.getLaunchIntentForPackage(pkg) ?: launcher)
            }
                .isSuccess
        )
            return true
        if (
            Build.VERSION.SDK_INT >= 33 &&
                runCatching {
                    startIntentSender(
                        packageManager.getLaunchIntentSenderForPackage(pkg),
                        null,
                        0,
                        0,
                        0,
                    )
                }
                    .isSuccess
        )
            return true
        return (pkg in telegramPackages || pkg == telegramX) &&
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, "tg://".toUri()).setPackage(pkg))
            }
                .isSuccess
    }

    fun listen() {
        if (waitingForSpeech) {
            quiet()
            return
        }
        if (vm.working || vm.pending != null || windowChat != null) return
        if (vm.prefs.voiceMode != "window" && !canRecord()) {
            recording.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        voice.stop()
        waitingForSpeech = true
        input.listen(vm.prefs.voiceMode)
    }

    private fun recognized(text: String) {
        waitingForSpeech = false
        if (
            text.isNotBlank() &&
                (compact || vm.page == Page.CHAT) &&
                !vm.working &&
                vm.pending == null
        ) {
            if (vm.draft.isBlank()) vm.send(text) else vm.draft += " $text"
        }
    }

    fun speak(text: String) {
        if (!waitingForSpeech) voice.speak(text)
    }

    fun quiet() {
        waitingForSpeech = false
        input.stop()
        voice.stop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("windowChat", windowChat)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        quiet()
        access.activityStopped()
        if (!isChangingConfigurations && !access.inAgent) vm.leaveChat()
        super.onStop()
    }

    override fun onDestroy() {
        input.stop()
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
    private var speaker: TextToSpeech? = null
    private var next = ""
    private var ready = false
    private val ru = Locale.forLanguageTag("ru-RU")

    fun stop() {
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

    fun speak(text: String) {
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

                                @Suppress("OVERRIDE_DEPRECATION")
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
