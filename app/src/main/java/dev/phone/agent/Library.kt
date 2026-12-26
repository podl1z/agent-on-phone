package dev.phone.agent

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Library(vm: Agent, host: MainActivity) {
    var search by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<Fact?>(null) }
    var deleting by remember { mutableStateOf<Fact?>(null) }
    var export by remember { mutableStateOf(false) }
    val facts = vm.profile.facts
    val entries =
        remember(search, facts, group) {
            facts.filter {
                (group.isEmpty() || it.group == group) && it.label.contains(search, true)
            }
        }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
    ) {
        item {
            Glass {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BadgeIcon(Icons.Rounded.AutoAwesomeMotion, colors.secondary, 48)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Личная память", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Caption("На устройстве · ${facts.size} записей")
                    }
                    IconButton(onClick = { edit = Fact("", "", "Обо мне") }) {
                        Icon(Icons.Rounded.Add, "Добавить факт", tint = colors.primary)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Caption(
                    "Агент запоминает устойчивые факты, включая адреса. Пароли, коды и данные карт сюда добавлять нельзя."
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        onClick = { vm.navigate(Page.TRANSFER) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Перенести")
                    }
                    OutlinedButton(
                        onClick = { export = true },
                        enabled = facts.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Экспорт")
                    }
                }
            }
        }
        if (facts.isNotEmpty())
            item {
                OutlinedTextField(
                    search,
                    { search = it },
                    Modifier.fillMaxWidth(),
                    placeholder = { Text("Найти запись") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                )
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    (listOf("") + categories.filter { group -> facts.any { it.group == group } })
                        .forEach { label ->
                            FilterChip(
                                selected = label == group,
                                onClick = { group = label },
                                label = { Text(label.ifEmpty { "Все" }) },
                            )
                        }
                }
            }
        if (entries.isEmpty())
            item {
                Caption(
                    if (facts.isEmpty())
                        "Пока нет записей. Начни с переноса или напиши «Запомни, что меня зовут Саша»."
                    else "Ничего не найдено.",
                    Modifier.padding(vertical = 12.dp),
                )
            }
        items(entries, key = { it.id }) { f ->
            Glass(click = { edit = f }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Caption(f.group, color = colors.secondary)
                        if (f.title != f.group)
                            Text(f.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    }
                    IconButton(onClick = { edit = f }) {
                        Icon(
                            Icons.Rounded.Edit,
                            "Изменить",
                            tint = muted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = { deleting = f }) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            "Удалить",
                            tint = muted,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Text(f.value, fontSize = 15.sp, lineHeight = 22.sp)
            }
        }
    }
    edit?.let { f ->
        FactEditor(f, { edit = null }) {
            vm.editFact(it)
            edit = null
        }
    }
    deleting?.let { f ->
        Confirm(
            "Забыть запись?",
            f.label + "\n\nИстория диалогов останется на телефоне.",
            "Забыть",
            { deleting = null },
        ) {
            vm.deleteFacts(listOf(f))
            deleting = null
        }
    }
    if (export)
        Confirm(
            "Экспортировать память?",
            "Файл Markdown будет содержать открытый текст, включая сохранённые адреса. Выбери безопасную папку.",
            "Создать файл",
            { export = false },
        ) {
            export = false
            host.export()
        }
}

@Composable
fun FactEditor(f: Fact, cancel: () -> Unit, done: (Fact) -> Unit) {
    var title by remember(f) { mutableStateOf(f.title) }
    var body by remember(f) { mutableStateOf(f.value) }
    var group by remember(f) { mutableStateOf(f.group) }
    val draft = f.copy(title = title.trim(), value = body.trim(), group = group)
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(if (f.title.isBlank()) "Новый факт" else "Изменить факт") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    title,
                    { title = it.take(96) },
                    label = { Text("Название") },
                    singleLine = true,
                )
                OutlinedTextField(
                    body,
                    { body = it.replace('\n', ' ').take(1500) },
                    label = { Text("Значение") },
                    minLines = 2,
                    maxLines = 5,
                )
                if (Secrets.matches("$title $body"))
                    Caption("Похоже на секретные данные.", color = colors.error)
                Caption("Категория")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { label ->
                        FilterChip(group == label, { group = label }, { Text(label) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { done(draft) }, enabled = draft.valid) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = cancel) { Text("Отмена") } },
    )
}

@Composable
fun Transfer(vm: Agent, host: MainActivity) {
    val result = vm.review
    val focus = LocalFocusManager.current
    if (result != null) {
        Review(vm, result)
        return
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Heading("Начни со сводки")
            Caption("Перенеси знакомые факты один раз. Дальше агент будет запоминать новое сам.")
            Glass {
                Text("1. Подготовь текст в ChatGPT", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Caption(
                    "Скопируй запрос и отправь в обычный чат. Сводка может быть неполной, её можно дополнить вручную."
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        host
                            .getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Запрос", transferPrompt))
                        vm.show("Запрос скопирован.")
                    }
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("Скопировать запрос")
                }
            }
            Text("2. Вставь ответ или выбери файл", fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                vm.transfer,
                { vm.transfer = it.take(256 * 1024) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text("## Места\n- Дача: город, улица, дом\n\n## Обо мне\n- Имя: Саша")
                },
                shape = RoundedCornerShape(20.dp),
                minLines = 5,
                maxLines = 9,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { host.file() }, enabled = !vm.working) {
                    Icon(Icons.Rounded.AttachFile, null, Modifier.size(18.dp))
                    Text("TXT или Markdown")
                }
                Spacer(Modifier.weight(1f))
                Caption("до 256 КБ")
            }
            Caption(
                "Разбор выполняется на телефоне. Не вставляй секреты. Перед сохранением ты сможешь проверить каждую запись."
            )
        }
        Primary("Проверить факты", vm.transfer.isNotBlank() && !vm.working) {
            focus.clearFocus()
            vm.preview()
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Review(vm: Agent, result: ImportResult) {
    var facts by remember(result) { mutableStateOf(result.facts) }
    var ids by remember(result) { mutableStateOf(facts.map { it.id }.toSet()) }
    var edit by remember { mutableStateOf<Fact?>(null) }
    val slots = remember(vm.profile.facts) { vm.profile.facts.associateBy { it.slot } }
    val selected = facts.filter { it.id in ids }
    val conflicts = selected.groupingBy { it.slot }.eachCount().filterValues { it > 1 }.keys
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Heading("Проверь записи")
                Caption(
                    "Выбрано ${selected.size} из ${facts.size}. Пропущено строк и повторов: ${result.omitted}. Нажми на текст для правки."
                )
                TextButton(
                    onClick = {
                        ids =
                            if (ids.size == facts.size) emptySet() else facts.map { it.id }.toSet()
                    }
                ) {
                    Text(if (ids.size == facts.size) "Снять выделение" else "Выбрать все")
                }
            }
            items(facts, key = { it.id }) { f ->
                Glass(click = { edit = f }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Caption(f.group, color = colors.secondary)
                            Text(f.label)
                            if (f.id in ids && f.slot in conflicts)
                                Caption("Конфликт значений", color = colors.error)
                            slots[f.slot]?.let { old ->
                                Caption(
                                    if (old.value == f.value) "Уже в памяти"
                                    else "Заменит «${old.value}»",
                                    color = colors.tertiary,
                                )
                            }
                        }
                        Checkbox(f.id in ids, { ids = if (it) ids + f.id else ids - f.id })
                    }
                }
            }
        }
        if (conflicts.isNotEmpty())
            Caption(
                "Названия записей совпадают. Измени название или убери повтор.",
                color = colors.error,
            )
        Primary(
            "Сохранить · ${selected.size}",
            selected.isNotEmpty() && !vm.working && conflicts.isEmpty(),
        ) {
            vm.saveImport(selected)
        }
        Spacer(Modifier.height(12.dp))
    }
    edit?.let { f ->
        FactEditor(f, { edit = null }) { updated ->
            facts = facts.map { if (it.id == f.id) updated else it }
            edit = null
        }
    }
}
