package dev.phone.agent

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun dateLabel(time: Long, full: Boolean = false): String =
    Instant.ofEpochMilli(time)
        .atZone(ZoneId.systemDefault())
        .format(
            DateTimeFormatter.ofPattern(
                if (full) "d MMM · HH:mm" else "HH:mm",
                Locale.forLanguageTag("ru-RU"),
            )
        )

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chat(vm: Agent, host: MainActivity, listening: Boolean) {
    val typing = WindowInsets.isImeVisible
    val frame by animateFloatAsState(if (typing) 0f else 1f, tween(170), label = "composer frame")
    val focus = LocalFocusManager.current
    val current = vm.current
    val dialog = host.dialogStatus
    val messages = current.messages
    val state = rememberLazyListState()
    val waiting = vm.working && vm.busy != "Сохраняю"
    LaunchedEffect(current.id, messages.size, waiting) {
        if (messages.isNotEmpty()) state.scrollToItem(0)
    }
    Column(Modifier.fillMaxSize()) {
        if (dialog.active && messages.isEmpty())
            ConversationPanel(host, dialog, Modifier.weight(1f).fillMaxWidth(), true)
        else if (messages.isEmpty() && host.compact)
            QuickGreeting(Modifier.weight(1f).fillMaxWidth(), listening, vm, host)
        else if (messages.isEmpty())
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val orbSize =
                    when {
                        typing -> (maxHeight - 106.dp).coerceIn(0.dp, 128.dp)
                        maxHeight < 515.dp -> 142.dp
                        else -> 200.dp
                    }
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (orbSize > 0.dp) Orbit(Modifier.size(orbSize), listening)
                    Text(
                        if (listening) "Слушаю…" else "Чем помочь?",
                        fontSize = 31.sp,
                        lineHeight = 38.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-.8).sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (vm.online) "Задай вопрос или дай команду"
                        else "Напиши команду или нажми на микрофон",
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = muted,
                        textAlign = TextAlign.Center,
                    )
                    if (!typing) {
                        Spacer(Modifier.height(26.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Shortcut("Маршрут", "До дома", Icons.Rounded.NearMe, colors.primary) {
                                host.quiet()
                                vm.send("Проложи маршрут домой")
                            }
                            Shortcut("Таймер", "15 минут", Icons.Rounded.Timer, colors.tertiary) {
                                host.quiet()
                                vm.send("Поставь таймер на 15 минут")
                            }
                            Shortcut(
                                "Память",
                                "Мои факты",
                                Icons.Rounded.AutoAwesomeMotion,
                                colors.secondary,
                            ) {
                                host.quiet()
                                vm.navigate(Page.MEMORY)
                            }
                        }
                        if (!vm.profile.skipIntro && vm.profile.facts.isEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(colors.primary.copy(.08f))
                                    .border(
                                        1.dp,
                                        colors.primary.copy(.17f),
                                        RoundedCornerShape(20.dp),
                                    )
                                    .clickable {
                                        host.quiet()
                                        vm.navigate(Page.TRANSFER)
                                    }
                                    .padding(
                                        start = 15.dp,
                                        top = 14.dp,
                                        bottom = 14.dp,
                                        end = 4.dp,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.MoveToInbox, null, tint = colors.primary)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Перенести память из ChatGPT",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        "Текст или файл со сводкой",
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        color = muted,
                                    )
                                }
                                IconButton(onClick = vm::skip) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        "Скрыть",
                                        tint = muted,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        else
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                state = state,
                reverseLayout = true,
                contentPadding = PaddingValues(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Bottom),
            ) {
                if (waiting || vm.stream.isNotBlank())
                    item("working") {
                        if (vm.stream.isNotEmpty()) Bubble(Message(vm.stream), host, null)
                        else
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Orbit(Modifier.size(58.dp), true)
                                Caption(vm.busy + "…")
                            }
                    }
                itemsIndexed(messages.asReversed(), key = { _, msg -> msg.id }) { i, msg ->
                    val retry =
                        if (msg.kind == "error" && msg.web.isEmpty() && i == 0)
                            messages.lastOrNull { it.user }?.content
                        else null
                    Bubble(
                        msg,
                        host,
                        if (retry == null || dialog.active) null
                        else {
                            { vm.draft = retry }
                        },
                    )
                }
            }
        if (dialog.active) {
            if (messages.isNotEmpty())
                ConversationPanel(host, dialog, Modifier.fillMaxWidth(), false)
            return@Column
        }
        if (host.speaking)
            TextButton(
                onClick = host::quiet,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Icon(Icons.Rounded.StopCircle, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Остановить озвучивание")
            }
        if (messages.isEmpty() && waiting) Caption(vm.busy + "…", Modifier.padding(6.dp))
        if (listening && messages.isNotEmpty())
            Caption("Слушаю…", Modifier.padding(8.dp), colors.primary)
        val shape = RoundedCornerShape((28f * frame).dp)
        fun submit() {
            focus.clearFocus()
            host.quiet()
            vm.send()
        }
        Row(
            Modifier.fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceContainerHigh.copy(.87f * frame))
                .border(
                    1.dp,
                    if (listening) colors.primary.copy(alpha = frame)
                    else colors.outlineVariant.copy(.75f * frame),
                    shape,
                )
                .padding(
                    start = (6 + 12 * frame).dp,
                    end = (7 * frame).dp,
                    top = 7.dp,
                    bottom = 7.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                vm.draft,
                { vm.draft = it.take(12000) },
                Modifier.weight(1f).padding(vertical = 8.dp),
                maxLines = if (host.compact) 3 else if (typing) 4 else 6,
                enabled = !listening,
                textStyle =
                    TextStyle(color = colors.onSurface, fontSize = 16.sp, lineHeight = 22.sp),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                decorationBox = { field ->
                    if (vm.draft.isEmpty())
                        Text(if (listening) "Говори…" else "Сообщение…", color = muted)
                    field()
                },
            )
            if (!listening && !vm.working && vm.draft.isBlank() && vm.pending == null)
                IconButton(
                    onClick = {
                        focus.clearFocus()
                        host.beginDialog()
                    },
                    modifier = Modifier.padding(end = 4.dp),
                ) {
                    Icon(Icons.Rounded.GraphicEq, "Голосовой диалог", tint = colors.secondary)
                }
            if (!listening && !vm.working && vm.draft.isNotBlank())
                IconButton(
                    onClick = {
                        focus.clearFocus()
                        host.listen()
                    }
                ) {
                    Icon(Icons.Rounded.Mic, "Диктовать", tint = muted)
                }
            val stop = listening || vm.canStop
            val mic = vm.draft.isBlank() && !stop
            IconButton(
                onClick = {
                    when {
                        listening -> host.quiet()
                        vm.canStop -> vm.cancel()
                        mic -> {
                            focus.clearFocus()
                            host.listen()
                        }
                        else -> submit()
                    }
                },
                enabled = !vm.working || stop,
                modifier =
                    Modifier.size(46.dp)
                        .background(if (stop) colors.secondary else colors.primary, CircleShape),
            ) {
                Icon(
                    when {
                        stop -> Icons.Rounded.Stop
                        mic -> Icons.Rounded.Mic
                        else -> Icons.Rounded.ArrowUpward
                    },
                    when {
                        stop -> "Остановить"
                        mic -> "Говорить"
                        else -> "Отправить"
                    },
                    tint = colors.onPrimary,
                )
            }
        }
        if (!typing && !host.compact)
            Box(
                Modifier.fillMaxWidth()
                    .clickable { if (vm.online) host.link(USAGE) else vm.navigate(Page.SETTINGS) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (vm.online) "Подписка ChatGPT  ·  Управлять лимитами"
                    else "Локальный режим  ·  Подключить ChatGPT",
                    color = muted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
    }
}

@Composable
private fun RowScope.Shortcut(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    click: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.weight(1f)
            .clip(shape)
            .background(
                Brush.linearGradient(listOf(tint.copy(.115f), colors.surfaceContainer.copy(.82f)))
            )
            .border(1.dp, tint.copy(.2f), shape)
            .clickable(onClick = click)
            .padding(horizontal = 11.dp, vertical = 14.dp)
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(14.dp))
        Text(
            title,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            subtitle,
            color = muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Bubble(msg: Message, host: MainActivity, retry: (() -> Unit)?) {
    val accent =
        when (msg.kind) {
            "error" -> colors.error
            "memory" -> colors.secondary
            else -> colors.primary
        }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (msg.user) Alignment.End else Alignment.Start,
    ) {
        if (!msg.user)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    when (msg.kind) {
                        "task" -> Icons.Rounded.Widgets
                        "action" -> Icons.Rounded.CheckCircle
                        "memory" -> Icons.Rounded.AutoAwesomeMotion
                        "error" -> Icons.Rounded.Info
                        else -> Icons.Rounded.AutoAwesome
                    },
                    null,
                    Modifier.size(16.dp),
                    tint = accent,
                )
                Text(
                    when (msg.kind) {
                        "action" -> "Действие"
                        "task" -> "Команда"
                        "memory" -> "Память"
                        "error" -> "Подсказка"
                        else -> "Агент"
                    },
                    color = accent,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                )
                Text(dateLabel(msg.time), fontSize = 11.sp, color = muted)
            }
        Box(
            if (msg.user)
                Modifier.padding(start = 34.dp)
                    .background(
                        colors.primary.copy(.13f),
                        RoundedCornerShape(21.dp, 21.dp, 5.dp, 21.dp),
                    )
                    .padding(horizontal = 16.dp, vertical = 11.dp)
            else Modifier.padding(top = 6.dp, end = 6.dp)
        ) {
            SelectionContainer {
                val styled =
                    remember(msg.content, msg.user) {
                        buildAnnotatedString {
                            if (msg.user) append(msg.content)
                            else {
                                var start = 0
                                Regex("""\*\*([^*\n]+)\*\*|\u0060([^\u0060\n]+)\u0060""")
                                    .findAll(msg.content)
                                    .forEach {
                                        append(msg.content.substring(start, it.range.first))
                                        val bold = it.value.startsWith("*")
                                        withStyle(
                                            if (bold) SpanStyle(fontWeight = FontWeight.Bold)
                                            else SpanStyle(fontFamily = FontFamily.Monospace)
                                        ) {
                                            append(it.groupValues[if (bold) 1 else 2])
                                        }
                                        start = it.range.last + 1
                                    }
                                append(msg.content.substring(start))
                            }
                        }
                    }
                Text(styled, fontSize = 16.sp, lineHeight = 24.sp)
            }
        }
        if (msg.web.isNotEmpty())
            TextButton(onClick = { host.link(msg.web, true) }) { Text("Маршрут в браузере") }
        if (retry != null) TextButton(onClick = retry) { Text("Вернуть в поле ввода") }
    }
}
