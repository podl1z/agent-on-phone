package dev.phone.agent

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri

@Composable
fun History(vm: Agent) {
    var search by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<Dialog?>(null) }
    val list =
        remember(vm.history, search) {
            vm.history.filter { d ->
                search.isBlank() || d.messages.any { it.content.contains(search, true) }
            }
        }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
    ) {
        item {
            OutlinedTextField(
                search,
                { search = it },
                Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                placeholder = { Text("Поиск по диалогам") },
                shape = RoundedCornerShape(18.dp),
            )
        }
        if (list.isEmpty())
            item {
                Caption(
                    if (vm.history.isEmpty()) "Здесь появятся твои диалоги." else "Совпадений нет."
                )
            }
        items(list, key = { it.id }) { d ->
            Glass(click = { vm.select(d) }) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BadgeIcon(
                        Icons.AutoMirrored.Rounded.Chat,
                        if (vm.current.id == d.id) colors.primary else muted,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            d.title,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Medium,
                        )
                        Caption(dateLabel(d.updated, true))
                    }
                    IconButton(onClick = { removing = d }, enabled = !vm.working) {
                        Icon(Icons.Rounded.DeleteOutline, "Удалить чат", tint = muted)
                    }
                }
            }
        }
    }
    removing?.let { d ->
        Confirm(
            "Удалить диалог?",
            "Сообщения будут удалены с телефона. Отдельно сохранённые факты останутся в памяти.",
            "Удалить",
            { removing = null },
        ) {
            vm.removeChat(d)
            removing = null
        }
    }
}

@Composable
fun Actions(vm: Agent, host: MainActivity) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Heading("Что я умею")
        Caption(
            "Нажми на пример, чтобы подставить его в поле ввода. Перед отправкой можно изменить текст."
        )
        fun tryIt(text: String) {
            vm.draft = text
            vm.navigate(Page.CHAT)
        }
        Glass {
            Entry(
                Icons.Rounded.NearMe,
                "Построй маршрут до дачи",
                "Яндекс Карты · машина, транспорт, пешком",
            ) {
                tryIt("Построй маршрут до дачи")
            }
            Entry(
                Icons.Rounded.Timer,
                "Засеки полтора часа",
                "Системный таймер · до 24 часов",
                colors.tertiary,
            ) {
                tryIt("Засеки полтора часа")
            }
            Entry(Icons.Rounded.Apps, "Открой Telegram", "Запуск по названию", colors.secondary) {
                tryIt("Открой Telegram")
            }
            Entry(Icons.Rounded.AutoAwesomeMotion, "Запомни, что я люблю кофе", "Личная память") {
                tryIt("Запомни, что я люблю кофе")
            }
        }
        Label("Доступ к устройству")
        Glass {
            Caption(
                "Геопозиция запрашивается для маршрута, микрофон — при нажатии на кнопку записи. Если есть несколько совпадений, агент предложит выбрать."
            )
            Entry(Icons.Rounded.AdminPanelSettings, "Разрешения Android") {
                host.safe {
                    host.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            "package:${host.packageName}".toUri(),
                        )
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: Agent, host: MainActivity) {
    var logout by remember { mutableStateOf(false) }
    var modelPicker by remember { mutableStateOf(false) }
    val account = vm.registration
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Label("Аккаунт")
        Glass {
            if (account == null) {
                Text("Локальный режим", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Caption(
                    "После входа откроется отдельный профиль. Перенести локальные факты можно через экспорт и импорт в разделе «Память»."
                )
                Spacer(Modifier.height(10.dp))
                Caption(
                    "Для общения с GPT приложение передаёт OpenAI запрос, недавние сообщения и подходящие факты. Используются лимиты подключённого плана."
                )
                Spacer(Modifier.height(14.dp))
                SignIn(vm)
            } else {
                Text(
                    account.email.ifBlank { "ChatGPT" },
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Caption(
                    when {
                        vm.online -> "Используется подписка ChatGPT"
                        vm.expired -> "Сессия истекла"
                        else -> "Нет доступа к подписке"
                    }
                )
                if (!vm.online) {
                    Spacer(Modifier.height(12.dp))
                    Primary(
                        if (vm.expired) "Войти повторно" else "Разрешить использование подписки",
                        !vm.working,
                    ) {
                        vm.login(account, !vm.expired)
                    }
                } else {
                    Entry(
                        Icons.Rounded.AutoAwesome,
                        "Модель",
                        vm.model?.title ?: vm.profile.model.ifEmpty { "Загрузить модели" },
                    ) {
                        if (vm.models.isEmpty()) vm.reload() else modelPicker = true
                    }
                    Entry(
                        Icons.Rounded.Speed,
                        "Управлять лимитами",
                        "Настройки ChatGPT",
                        colors.secondary,
                    ) {
                        host.link(USAGE)
                    }
                    Entry(Icons.Rounded.Refresh, "Обновить список моделей") { vm.reload() }
                    TextButton(onClick = { vm.login(account) }, enabled = !vm.working) {
                        Text("Войти повторно")
                    }
                }
                Entry(
                    Icons.AutoMirrored.Rounded.Logout,
                    "Выйти из аккаунта",
                    color = colors.error,
                ) {
                    if (!vm.working) logout = true
                }
            }
        }
        Label("Приложения")
        AppSettings(vm)
        Label("Быстрый вызов")
        Glass {
            Entry(Icons.Rounded.TouchApp, "Окно поверх приложений", "Планета, плитка и ярлык") {
                vm.navigate(Page.QUICK)
            }
        }
        Label("Голос и оформление")
        Glass {
            VoiceSettings(vm, host)
            Entry(
                Icons.AutoMirrored.Rounded.VolumeUp,
                "Озвучивать ответы",
                action = {
                    Switch(
                        vm.prefs.speak,
                        { checked ->
                            if (!checked) host.quiet()
                            vm.settings(vm.prefs.copy(speak = checked))
                        },
                        enabled = !vm.working,
                    )
                },
            )
            Caption(
                "Используется речевая служба Android. При отсутствии локального распознавания данные могут передаваться поставщику службы."
            )
            Spacer(Modifier.height(18.dp))
            Text("Тема", fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("system" to "Система", "dark" to "Тёмная", "light" to "Светлая").forEach {
                    (key, title) ->
                    FilterChip(
                        vm.prefs.theme == key,
                        { vm.settings(vm.prefs.copy(theme = key)) },
                        { Text(title) },
                        enabled = !vm.working,
                    )
                }
            }
        }
        Label("Данные")
        Glass {
            Entry(
                Icons.Rounded.Lock,
                "Управление памятью",
                "Фактов на устройстве: ${vm.profile.facts.size}",
            ) {
                vm.navigate(Page.MEMORY)
            }
            Caption(
                "История и факты зашифрованы и хранятся на телефоне. Облачной синхронизации нет. При удалении приложения данные пропадут. Резервную копию памяти можно сохранить вручную."
            )
            Spacer(Modifier.height(10.dp))
            Caption(
                "Маршруты передаются Яндекс Картам. Для поиска координат используется геокодер Android."
            )
        }
        Caption(
            "Agent on Phone · ${BuildConfig.VERSION_NAME}",
            Modifier.align(Alignment.CenterHorizontally),
        )
    }
    if (logout)
        Confirm(
            "Выйти?",
            "Токены входа будут удалены. Диалоги и память останутся на этом телефоне в профиле аккаунта.",
            "Выйти",
            { logout = false },
        ) {
            logout = false
            vm.logout()
        }
    if (modelPicker)
        AlertDialog(
            onDismissRequest = { modelPicker = false },
            title = { Text("Доступные модели") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    vm.models.forEach { model ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    vm.model(model.id)
                                    modelPicker = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(model.title, Modifier.weight(1f))
                            if (model == vm.model)
                                Icon(Icons.Rounded.Check, null, tint = colors.primary)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { modelPicker = false }) { Text("Закрыть") } },
        )
}
