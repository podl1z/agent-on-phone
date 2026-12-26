package dev.phone.agent

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun AppIcon(pkg: String) {
    val context = LocalContext.current
    val icon by
        produceState<ImageBitmap?>(null, pkg) {
            value =
                withContext(Dispatchers.IO) {
                    runCatching {
                        context.packageManager
                            .getApplicationIcon(pkg)
                            .toBitmap(112, 112)
                            .asImageBitmap()
                    }
                        .getOrNull()
                }
        }
    val size = Modifier.size(36.dp)
    icon?.let { Image(it, null, size) } ?: Icon(Icons.Rounded.Apps, null, size, tint = muted)
}

@Composable
fun AppSettings(vm: Agent) {
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    val aliases = vm.profile.appAliases
    Glass {
        Entry(Icons.Rounded.AddCircle, "Добавить название", "Например, «универ» для HSE App X") {
            if (!vm.working) adding = true
        }
        if (aliases.isEmpty())
            Caption(
                "Если подойдут несколько приложений, я предложу выбрать и запомнить нужное. Названия хранятся в этом профиле."
            )
        for ((name, pkg) in aliases) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(pkg)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    Caption(pkg)
                }
                IconButton(onClick = { removing = name }, enabled = !vm.working) {
                    Icon(Icons.Rounded.DeleteOutline, "Удалить название $name", tint = muted)
                }
            }
        }
    }
    if (adding) AppPicker(vm, null) { adding = false }
    removing?.let { name ->
        Confirm(
            "Удалить название?",
            "Уберу привязку «$name». Само приложение останется на телефоне.",
            "Удалить",
            { removing = null },
        ) {
            vm.setAlias(name, null)
            removing = null
        }
    }
}

@Composable
fun AppPicker(vm: Agent, options: Options?, dismiss: () -> Unit) {
    val manual = options == null
    val suggestions = remember(options) { options?.choices?.mapNotNull { it.app }.orEmpty() }
    var showAll by remember(options) { mutableStateOf(suggestions.isEmpty()) }
    var search by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<AppInfo?>(null) }
    var name by remember { mutableStateOf("") }
    val list by
        produceState<List<AppInfo>?>(null, showAll) {
            if (showAll)
                value =
                    try {
                        vm.apps()
                    } catch (_: SecurityException) {
                        emptyList()
                    }
        }
    val filtered =
        remember(showAll, list, search) {
            if (!showAll) suggestions
            else
                list?.filter {
                    search.isBlank() ||
                        it.label.contains(search, true) ||
                        it.pkg.contains(search, true) ||
                        appKey(it.label).contains(appKey(search))
                }
        }
    val chosen = selected
    if (chosen != null) {
        val label = cleanAppName(name)
        val valid = appKey(label).isNotBlank() && Task("app", label).valid
        val replacing = vm.profile.appAliases.keys.firstOrNull { appKey(it) == appKey(label) }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("Как называть «${chosen.label}»?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        name,
                        { name = it.take(96) },
                        label = { Text("Своё название") },
                        singleLine = true,
                    )
                    Caption(
                        when {
                            name.isBlank() -> "Например, «универ»"
                            !valid -> "Укажи название без ссылок и секретных данных."
                            replacing != null -> "Заменит привязку «$replacing» в этом профиле."
                            else -> "Скажи «Открой $label»."
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.setAlias(label, chosen.pkg)
                        dismiss()
                    },
                    enabled = valid && !vm.working,
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Назад") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (manual) "Выбери приложение" else "Какое приложение открыть?") },
        text = {
            Column {
                if (!manual && suggestions.isEmpty())
                    Caption("Не нашёл «${options?.appQuery}». Выбери ярлык из списка.")
                if (showAll)
                    OutlinedTextField(
                        search,
                        { search = it.take(96) },
                        singleLine = true,
                        label = { Text("Поиск приложений") },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    )
                if (!manual)
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(save, role = Role.Checkbox) { save = it }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(save, null)
                        Spacer(Modifier.width(10.dp))
                        Caption("Запомнить для «${options?.appQuery}»")
                    }
                when {
                    filtered == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    filtered.isEmpty() ->
                        Caption(
                            if (search.isBlank())
                                "Android не показал приложения. Проверь разрешения и профиль телефона."
                            else "Совпадений нет."
                        )
                    else ->
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                            items(filtered, key = { it.pkg }) { app ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            if (manual) selected = app
                                            else
                                                vm.chooseApp(
                                                    app,
                                                    if (save) options?.appQuery.orEmpty() else "",
                                                )
                                        }
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AppIcon(app.pkg)
                                    Column(Modifier.padding(start = 12.dp)) {
                                        Text(
                                            app.label,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            app.pkg,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = muted,
                                        )
                                    }
                                }
                            }
                        }
                }
            }
        },
        confirmButton = {
            if (!showAll) TextButton(onClick = { showAll = true }) { Text("Все приложения") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отмена") } },
    )
}
