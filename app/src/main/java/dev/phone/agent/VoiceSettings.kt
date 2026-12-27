package dev.phone.agent

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.RecognitionService
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun VoiceSettings(vm: Agent, host: MainActivity) {
    var show by remember { mutableStateOf(false) }
    Text("Голосовой ввод", fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        voiceModes.forEach { (key, title) ->
            FilterChip(
                vm.prefs.voiceMode == key,
                { vm.settings(vm.prefs.copy(voiceMode = key)) },
                { Text(title) },
                enabled = !vm.working,
            )
        }
    }
    Caption(
        when (vm.prefs.voiceMode) {
            "local" -> "Только распознавание на телефоне. Нужен установленный пакет русского языка."
            "system" -> "Выбранная в Android служба распознавания речи."
            "window" ->
                "Ввод в отдельном окне Android. Разрешение на микрофон может запросить сама служба."
            else -> "Сначала на телефоне. При сбое попробую службу Android, затем её окно."
        }
    )
    Entry(Icons.Rounded.GraphicEq, "Диагностика голоса", "Микрофон, службы и русский язык") {
        show = true
    }
    Caption(
        "Значок звуковой волны рядом с микрофоном запускает диалог. Агент читает ответы вслух и снова слушает. В режиме «Системное окно» нажимай «Продолжить» после каждого ответа."
    )
    if (show) VoiceDiagnostics(vm, host) { show = false }
}

@Composable
private fun VoiceDiagnostics(vm: Agent, host: MainActivity, close: () -> Unit) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val services = remember(lifecycle) { host.speechServices() }
    val granted = remember(lifecycle) { host.canRecord() }
    var local by remember { mutableStateOf("") }
    var system by remember { mutableStateOf("") }
    var providers by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    LaunchedEffect(lifecycle) {
        if (lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
        providers =
            withContext(Dispatchers.IO) {
                val pm = host.packageManager
                runCatching {
                        pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                            .map { it.serviceInfo.applicationInfo }
                            .distinctBy { it.packageName }
                            .map { it.loadLabel(pm).toString() to it.packageName }
                    }
                    .getOrDefault(emptyList())
            }
        if (Build.VERSION.SDK_INT >= 33) {
            local = if (services.local) checkRussian(host, true) else ""
            system = if (services.system) checkRussian(host, false) else ""
        }
    }
    fun details(pkg: String) {
        host.safe {
            host.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", pkg, null),
                )
            )
        }
    }
    fun availability(on: Boolean) = if (on) "доступно" else "недоступно"
    fun language(value: String) =
        if (Build.VERSION.SDK_INT < 33) "нет сведений" else value.ifBlank { "проверяю…" }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Диагностика голоса") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Микрофон агента · " + if (granted) "разрешён" else "запрещён",
                    color = if (granted) colors.primary else colors.error,
                )
                Text("На устройстве · ${availability(services.local)}")
                if (services.local) Caption("Русский · ${language(local)}")
                Text("Служба Android · " + if (services.system) "доступна" else "недоступна")
                if (services.system) Caption("Русский · ${language(system)}")
                Text("Системное окно · ${availability(services.window)}")
                if (vm.voiceIssue.isNotBlank()) {
                    HorizontalDivider()
                    Text("Последний сбой", fontWeight = FontWeight.SemiBold)
                    Caption(vm.voiceIssue)
                }
                HorizontalDivider()
                Caption(
                    "Проверь общий переключатель микрофона в Android и разрешения речевой службы. Если служба недоступна, попробуй «Системное окно»."
                )
                providers.forEach { (label, pkg) ->
                    Entry(Icons.Rounded.Settings, label, pkg) { details(pkg) }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Готово") } },
        dismissButton = {
            TextButton(onClick = { details(host.packageName) }) { Text("Разрешения агента") }
        },
    )
}
