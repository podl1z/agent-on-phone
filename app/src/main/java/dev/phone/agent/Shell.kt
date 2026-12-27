package dev.phone.agent

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun AppScreen(vm: Agent, host: MainActivity, listening: Boolean) {
    val dark =
        when (vm.prefs.theme) {
            "dark" -> true
            "light" -> false
            else -> isSystemInDarkTheme()
        }
    SideEffect {
        val window = host.window
        WindowCompat.getInsetsController(window, window.decorView).apply {
            // The compact panel sits above a dimmed app of unknown brightness.
            isAppearanceLightStatusBars = !dark && !host.compact
            isAppearanceLightNavigationBars = !dark && !host.compact
        }
    }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val onTop =
        lifecycle == Lifecycle.State.RESUMED &&
            androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(vm.browser, onTop) {
        if (onTop)
            vm.browser?.let {
                vm.opened()
                if (!host.signIn(it)) vm.cancel()
            }
    }
    LaunchedEffect(vm.speech, onTop) {
        if (onTop)
            vm.speech?.let {
                vm.clearSpeech()
                if (vm.prefs.speak) host.speak(it)
            }
    }
    LaunchedEffect(vm.pending, vm.working, onTop) {
        val p = vm.pending
        if (p is Pending.Launch && !vm.working && onTop) host.launch(p.option)
    }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    LaunchedEffect(drawer.targetValue) {
        if (drawer.targetValue == DrawerValue.Open) host.quiet()
    }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun openMenu() {
        host.quiet()
        focus.clearFocus()
        keyboard?.hide()
        scope.launch { drawer.open() }
    }
    fun back() {
        when {
            host.dialogStatus.active -> host.endDialog()
            listening -> host.quiet()
            vm.reviewing -> vm.backToText()
            vm.page == Page.TRANSFER -> vm.navigate(Page.MEMORY)
            vm.page != Page.CHAT -> vm.navigate(Page.CHAT)
            vm.canStop -> vm.cancel()
        }
    }
    BackHandler(
        !host.compact &&
            !drawer.isOpen &&
            (vm.page != Page.CHAT || listening || host.dialogStatus.active || vm.canStop)
    ) {
        back()
    }
    AgentTheme(dark, transparent = host.compact) {
        Box(Modifier.fillMaxSize()) {
            when {
                host.compact -> QuickWindow(vm, host, listening)
                !vm.loaded ->
                    Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Orbit(Modifier.size(140.dp), true)
                        if (!vm.working)
                            TextButton(onClick = vm::start) { Text("Повторить запуск") }
                    }
                !vm.prefs.seen -> Welcome(vm)
                else ->
                    ModalNavigationDrawer(
                        drawerContent = {
                            ModalDrawerSheet(
                                Modifier.widthIn(max = 328.dp),
                                drawerContainerColor = colors.surface,
                            ) {
                                Column(
                                    Modifier.fillMaxHeight()
                                        .padding(16.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Orbit(Modifier.size(68.dp))
                                        Column {
                                            Text(
                                                "Agent on Phone",
                                                fontSize = 19.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Caption(
                                                if (vm.online) "Подписка ChatGPT"
                                                else "Локальный режим"
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(20.dp))
                                    Primary("Новый чат", !vm.working) {
                                        vm.newChat()
                                        scope.launch { drawer.close() }
                                    }
                                    Spacer(Modifier.height(18.dp))
                                    listOf(
                                            Page.CHAT to Icons.AutoMirrored.Rounded.Chat,
                                            Page.HISTORY to Icons.Rounded.History,
                                            Page.MEMORY to Icons.Rounded.AutoAwesomeMotion,
                                            Page.TOOLS to Icons.Rounded.Widgets,
                                            Page.QUICK to Icons.Rounded.TouchApp,
                                            Page.SETTINGS to Icons.Rounded.Settings,
                                        )
                                        .forEach { (page, icon) ->
                                            val selected =
                                                vm.page == page ||
                                                    (vm.page == Page.TRANSFER &&
                                                        page == Page.MEMORY)
                                            NavigationDrawerItem(
                                                label = { Text(page.title) },
                                                selected = selected,
                                                icon = { Icon(icon, null) },
                                                badge =
                                                    if (page == Page.MEMORY) {
                                                        { Text(vm.profile.facts.size.toString()) }
                                                    } else null,
                                                colors =
                                                    NavigationDrawerItemDefaults.colors(
                                                        selectedContainerColor =
                                                            colors.primary.copy(.12f),
                                                        selectedTextColor = colors.primary,
                                                        selectedIconColor = colors.primary,
                                                    ),
                                                onClick = {
                                                    vm.navigate(page)
                                                    scope.launch { drawer.close() }
                                                },
                                            )
                                        }
                                    Spacer(Modifier.height(18.dp))
                                    HorizontalDivider(color = colors.outlineVariant)
                                    Label("Недавние")
                                    vm.history.take(5).forEach { d ->
                                        Text(
                                            d.title,
                                            Modifier.fillMaxWidth()
                                                .clickable {
                                                    vm.select(d)
                                                    scope.launch { drawer.close() }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 13.dp),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = muted,
                                        )
                                    }
                                }
                            }
                        },
                        drawerState = drawer,
                        gesturesEnabled =
                            drawer.isOpen || (vm.page != Page.TRANSFER && !vm.waiting),
                    ) {
                        Column(
                            Modifier.fillMaxSize()
                                .safeDrawingPadding()
                                .imePadding()
                                .padding(horizontal = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Row(
                                Modifier.widthIn(max = 760.dp)
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (vm.page == Page.CHAT)
                                    Round(Icons.Rounded.Menu, "Меню", ::openMenu)
                                else Round(Icons.AutoMirrored.Rounded.ArrowBack, "Назад", ::back)
                                Column(
                                    Modifier.weight(1f).clip(radius).clickable(
                                        enabled = vm.page == Page.CHAT
                                    ) {
                                        host.quiet()
                                        vm.navigate(Page.SETTINGS)
                                    },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        if (vm.page == Page.CHAT) "Agent on Phone"
                                        else vm.page.title,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (vm.page == Page.CHAT)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                Modifier.size(6.dp)
                                                    .background(
                                                        if (vm.online) colors.primary
                                                        else colors.secondary,
                                                        CircleShape,
                                                    )
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                if (vm.online)
                                                    vm.model?.title
                                                        ?: vm.profile.model.ifEmpty { "ChatGPT" }
                                                else "На устройстве",
                                                color = muted,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                }
                                when (vm.page) {
                                    Page.CHAT,
                                    Page.HISTORY ->
                                        Round(
                                            Icons.Rounded.Add,
                                            "Новый чат",
                                            {
                                                host.quiet()
                                                vm.newChat()
                                            },
                                            !vm.working,
                                        )
                                    Page.MEMORY ->
                                        Round(
                                            Icons.Rounded.FileDownload,
                                            "Перенести память",
                                            { vm.navigate(Page.TRANSFER) },
                                        )
                                    else -> Round(Icons.Rounded.Menu, "Меню", ::openMenu)
                                }
                            }
                            Box(Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth()) {
                                when (vm.page) {
                                    Page.CHAT -> Chat(vm, host, listening)
                                    Page.MEMORY -> Library(vm, host)
                                    Page.TRANSFER -> Transfer(vm, host)
                                    Page.HISTORY -> History(vm)
                                    Page.TOOLS -> Actions(vm, host)
                                    Page.QUICK -> QuickSettings(vm, host)
                                    Page.SETTINGS -> SettingsScreen(vm, host)
                                }
                            }
                            if (vm.working && vm.page != Page.CHAT && !vm.waiting)
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
            }
            // Only the active host presents dialogs and notices from the shared session.
            if (lifecycle != Lifecycle.State.RESUMED) return@Box
            if (vm.notice.isNotBlank()) {
                LaunchedEffect(vm.notice) {
                    delay(5300)
                    vm.show("")
                }
                Snackbar(
                    Modifier.align(
                            if (host.dialogStatus.active) Alignment.TopCenter
                            else Alignment.BottomCenter
                        )
                        .safeDrawingPadding()
                        .imePadding()
                        .padding(12.dp),
                    action = {
                        TextButton(onClick = { vm.show("") }) {
                            Text("ОК", color = colors.background)
                        }
                    },
                    containerColor = colors.onSurface,
                    contentColor = colors.background,
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text(vm.notice)
                }
            }
            if (vm.waiting)
                AlertDialog(
                    onDismissRequest = vm::cancel,
                    title = { Text("Вход через ChatGPT") },
                    text = {
                        Column {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Spacer(Modifier.height(18.dp))
                            Text(
                                "Заверши вход в браузере и вернись в приложение. Время ожидания — пять минут."
                            )
                        }
                    },
                    confirmButton = { TextButton(onClick = vm::cancel) { Text("Отменить") } },
                )
            if (vm.usageWelcome && !vm.working)
                AlertDialog(
                    onDismissRequest = vm::understood,
                    title = { Text("Подписка подключена") },
                    text = {
                        Text(
                            "Запросы к моделям используют лимиты ChatGPT. Проверь ограничения приложения и разрешение расходовать дополнительные кредиты в настройках ChatGPT."
                        )
                    },
                    confirmButton = { TextButton(onClick = vm::understood) { Text("Понятно") } },
                    dismissButton = {
                        TextButton(onClick = { host.link(USAGE) }) { Text("Управлять лимитами") }
                    },
                )
            if (vm.limited)
                AlertDialog(
                    onDismissRequest = { vm.limited = false },
                    title = { Text("Лимит исчерпан") },
                    text = {
                        Text(
                            "Проверь лимит приложения и общий остаток в ChatGPT. Локальные команды по-прежнему доступны."
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                vm.limited = false
                                host.link(USAGE)
                            }
                        ) {
                            Text("Управлять лимитами")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { vm.limited = false }) { Text("Закрыть") }
                    },
                )
            Prompts(vm, host)
        }
    }
}

@Composable
private fun Welcome(vm: Agent) {
    Box(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "AGENT ON PHONE",
                fontSize = 12.sp,
                letterSpacing = 3.sp,
                fontWeight = FontWeight.Bold,
                color = colors.primary,
            )
            Orbit(Modifier.size(212.dp))
            Text(
                "Твой личный агент",
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-.8).sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Запоминает важное, открывает приложения и строит маршруты по одной фразе.",
                textAlign = TextAlign.Center,
                fontSize = 16.sp,
                lineHeight = 23.sp,
                color = muted,
            )
            Spacer(Modifier.height(24.dp))
            Glass {
                Entry(
                    Icons.Rounded.Shield,
                    "Память на телефоне",
                    "Разовый перенос из ChatGPT. История и факты хранятся в зашифрованном виде.",
                )
                Entry(
                    Icons.Rounded.AutoAwesome,
                    "В пределах подписки",
                    "При общении с GPT в OpenAI отправляются запрос, недавние сообщения и подходящие факты. Доступ зависит от аккаунта и региона.",
                    colors.secondary,
                )
            }
            Spacer(Modifier.height(24.dp))
            SignIn(vm)
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = vm::local, enabled = !vm.working) {
                Text("Продолжить локально", color = muted)
            }
        }
    }
}

@Composable
fun SignIn(vm: Agent) {
    vm.prefs.accounts.forEach { saved ->
        OutlinedButton(
            onClick = { vm.login(saved) },
            enabled = !vm.working,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Войти · " + saved.email.ifBlank { "Сохранённый аккаунт" })
        }
    }
    Primary(
        if (vm.prefs.accounts.isEmpty()) "Войти через ChatGPT" else "Другой аккаунт ChatGPT",
        !vm.working,
    ) {
        vm.login()
    }
}

@Composable
private fun Prompts(vm: Agent, host: MainActivity) {
    when (val p = vm.pending) {
        is Pending.Resume -> {
            val label =
                when {
                    p.option.app != null -> "Открыть приложение «${p.option.label}»?"
                    p.option.web.isNotEmpty() ->
                        "Передать маршрут до «${p.option.label}» в Яндекс Карты?"
                    else -> "Поставить таймер на ${p.option.label}?"
                }
            Confirm("Продолжить действие?", label, "Выполнить", vm::cancel) {
                vm.choose(p.option)
            }
        }
        is Pending.Allow ->
            Confirm("Выполнить команду?", p.task.description, "Выполнить", vm::cancel) {
                vm.execute(p.task)
            }
        is Pending.Location ->
            AlertDialog(
                onDismissRequest = vm::cancel,
                title = { Text("Откуда едем?") },
                text = {
                    Text(
                        "Разреши определить начальную точку для маршрута или введи её вручную. Координаты будут переданы Яндекс Картам."
                    )
                },
                confirmButton = {
                    TextButton(onClick = { host.locate(p.task) }) { Text("Моё местоположение") }
                },
                dismissButton = {
                    TextButton(onClick = { vm.execute(p.task, checked = true) }) {
                        Text("Указать вручную")
                    }
                },
            )
        is Pending.EditPlace -> {
            var value by remember(p) { mutableStateOf(if (p.start) "" else p.task.target) }
            AlertDialog(
                onDismissRequest = vm::cancel,
                title = { Text(if (p.start) "Точка отправления" else "Уточни адрес") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Caption(
                            if (p.start)
                                "Не удалось определить местоположение. Укажи адрес или координаты старта."
                            else
                                "Адрес не найден. Попробуй добавить город или вставь координаты из Карт."
                        )
                        OutlinedTextField(
                            value,
                            { value = it.take(300) },
                            singleLine = true,
                            label = { Text("Адрес или широта, долгота") },
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = value.isNotBlank() && !Secrets.matches(value),
                        onClick = {
                            if (p.start) vm.execute(p.task, value.trim(), true)
                            else vm.execute(p.task.copy(target = value.trim()), p.from, true)
                        },
                    ) {
                        Text("Продолжить")
                    }
                },
                dismissButton = { TextButton(onClick = vm::cancel) { Text("Отмена") } },
            )
        }
        is Pending.Pick ->
            if (p.options.appQuery.isNotBlank()) {
                AppPicker(vm, p.options, vm::cancel)
            } else
                AlertDialog(
                    onDismissRequest = vm::cancel,
                    title = { Text(p.options.title) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            p.options.choices.forEach { opt ->
                                Text(
                                    opt.label,
                                    Modifier.fillMaxWidth()
                                        .clickable { vm.choose(opt) }
                                        .padding(vertical = 15.dp),
                                )
                                HorizontalDivider()
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = vm::cancel) { Text("Отмена") } },
                )
        is Pending.Forget ->
            Confirm(
                "Удалить из памяти?",
                p.items.take(4).joinToString("\n") { it.label } +
                    "\n\nВсего записей: ${p.items.size}. История чатов сохранится.",
                "Удалить",
                vm::cancel,
            ) {
                vm.deleteFacts(p.items, true)
            }
        else -> Unit
    }
}
