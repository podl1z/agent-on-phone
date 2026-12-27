package dev.phone.agent

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    private var windowDialog = false
    // Activity results may arrive before the host resumes. Never submit while hidden.
    private var returnedSpeech: String? = null
    private var dialogChat: String? = null
    private var micTurn: Long? = null
    private var automatic = false
    private var nextListen: Job? = null
    private var startWhenFocused: String? = null
    var dialogStatus by mutableStateOf(DialogStatus())
        private set

    private val dialog = VoiceDialog(DialogPort())
    private val dialogPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            if (!allowed) {
                startWhenFocused = null
                vm.voiceIssue = MIC_DENIED
                vm.show(MIC_DENIED)
            } else startIfReady()
        }
    private val speechWindow =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val chat = windowChat ?: return@registerForActivityResult
            windowChat = null
            val externalDialog = windowDialog
            windowDialog = false
            // A translucent speech window can return without ever stopping this activity.
            waitingForSpeech = false
            if (vm.current.id != chat || (externalDialog && micTurn == null)) {
                dialog.finish()
                return@registerForActivityResult
            }
            if (result.resultCode == RESULT_OK) {
                val text =
                    result.data
                        ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                        ?.firstOrNull()
                        .orEmpty()
                        .trim()
                if (text.isEmpty()) vm.show("Не расслышал. Попробуй ещё раз.")
                if (externalDialog) {
                    returnedSpeech = text
                    startIfReady()
                } else recognized(text)
            } else {
                dialog.finish()
                if (result.resultCode == RESULT_CANCELED) return@registerForActivityResult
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
                if (micTurn != null && automatic) {
                    dialog.pause("Для системного окна нажми «Продолжить».")
                    true
                } else {
                    windowChat = vm.current.id
                    windowDialog = micTurn != null
                    runCatching { speechWindow.launch(speechIntent()) }
                        .onFailure {
                            windowChat = null
                            windowDialog = false
                        }
                        .isSuccess
                }
            },
            { recognized(it) },
            { words, level -> micTurn?.let { dialog.progress(it, words, level) } },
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
        windowDialog = savedInstanceState?.getBoolean("windowDialog") == true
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

    private fun recognized(text: String, external: Boolean = false) {
        waitingForSpeech = false
        micTurn?.let {
            if (dialogChat == vm.current.id && (external || hasWindowFocus()))
                dialog.heard(it, text, external)
            else dialog.finish()
            return
        }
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
        startWhenFocused = null
        if (dialogStatus.active) {
            if (dialogStatus.phase == DialogPhase.THINKING) vm.leaveChat()
            dialog.finish()
            return
        }
        stopAudio()
    }

    private fun stopAudio() {
        returnedSpeech = null
        nextListen?.cancel()
        nextListen = null
        micTurn = null
        waitingForSpeech = false
        input.stop()
        voice.stop()
    }

    fun beginDialog() {
        if (vm.working || vm.pending != null || windowChat != null || vm.draft.isNotBlank()) return
        startWhenFocused = vm.current.id
        if (vm.prefs.voiceMode != "window" && !canRecord()) {
            dialogPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else startIfReady()
    }

    private fun startIfReady() {
        if (
            !hasWindowFocus() ||
                !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        )
            return
        returnedSpeech?.let {
            returnedSpeech = null
            if (micTurn != null) recognized(it, external = true)
            return
        }
        val chat = startWhenFocused ?: return
        startWhenFocused = null
        if (
            vm.current.id != chat ||
                vm.working ||
                vm.pending != null ||
                vm.draft.isNotBlank() ||
                (!compact && vm.page != Page.CHAT) ||
                (vm.prefs.voiceMode != "window" && !canRecord())
        )
            return
        vm.clearSpeech()
        dialogChat = chat
        dialog.start()
    }

    fun pauseDialog() = dialog.pause()

    fun endDialog() {
        if (dialogStatus.phase == DialogPhase.THINKING && vm.canStop) vm.cancel()
        quiet()
    }

    private inner class DialogPort : VoiceDialog.Port {
        override fun render(status: DialogStatus) {
            dialogStatus = status
            if (!status.active) dialogChat = null
        }

        override fun stopAudio() = this@MainActivity.stopAudio()

        override fun listen(token: Long, automatic: Boolean) {
            if (
                !hasWindowFocus() ||
                    dialogChat != vm.current.id ||
                    vm.pending != null ||
                    vm.working ||
                    vm.draft.isNotBlank()
            ) {
                dialog.finish()
                return
            }
            this@MainActivity.automatic = automatic
            micTurn = token
            input.listen(vm.prefs.voiceMode)
        }

        override fun submit(token: Long, text: String) {
            lifecycleScope.launch {
                val response = vm.dialogTurn(text)
                if (dialog.current(token, DialogPhase.THINKING)) {
                    if (dialogChat == vm.current.id && hasWindowFocus())
                        dialog.answered(token, response)
                    else dialog.finish()
                }
            }
        }

        override fun speak(token: Long, text: String) {
            voice.speak(text) { dialog.playbackFinished(token, it) }
        }

        override fun afterPlayback(token: Long) {
            nextListen = lifecycleScope.launch {
                delay(400)
                nextListen = null
                dialog.ready(token)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) startIfReady()
        else if (windowChat == null && dialogStatus.active) dialog.finish()
    }

    override fun onPostResume() {
        super.onPostResume()
        startIfReady()
    }

    override fun onPause() {
        if (windowChat == null) dialog.finish()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("windowChat", windowChat)
        outState.putBoolean("windowDialog", windowDialog)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        if (windowChat == null) quiet()
        access.activityStopped()
        if (!isChangingConfigurations && !access.inAgent) vm.leaveChat()
        super.onStop()
    }

    override fun onDestroy() {
        dialog.finish()
        input.stop()
        voice.close()
        super.onDestroy()
    }
}
