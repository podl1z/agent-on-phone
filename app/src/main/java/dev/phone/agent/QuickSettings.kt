package dev.phone.agent

import android.Manifest
import android.app.StatusBarManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon as SystemIcon
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun QuickSettings(vm: Agent, host: MainActivity) {
    val access = host.access
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var refresh by remember { mutableIntStateOf(0) }
    var enablingPlanet by rememberSaveable { mutableStateOf(false) }
    var diagnostic by rememberSaveable { mutableStateOf(false) }
    val overlay = remember(lifecycle, refresh) { Settings.canDrawOverlays(host) }
    val allowed = remember(lifecycle, refresh) { access.canPost() }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refresh++
            if (enablingPlanet) {
                access.setPlanetEnabled(true)
                if (!granted)
                    vm.show("Планета включена. Если уведомления скрыты, отключить её можно здесь.")
            } else if (granted && access.canPost()) access.setNoticeEnabled(true)
            else vm.show("Показ уведомлений отключён в Android.")
            enablingPlanet = false
        }
    fun enable(planet: Boolean) {
        if (
            Build.VERSION.SDK_INT >= 33 &&
                host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
        ) {
            enablingPlanet = planet
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (planet) access.setPlanetEnabled(true)
        else if (access.canPost()) access.setNoticeEnabled(true)
        else vm.show("Разреши уведомления в настройках Android.")
    }
    val grant =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refresh++
            if (Settings.canDrawOverlays(host)) enable(true)
            else
                vm.show(
                    "Показ поверх приложений не разрешён. Можно пользоваться плиткой или ярлыком."
                )
        }
    fun requestPlanet() {
        if (Settings.canDrawOverlays(host)) enable(true)
        else
            host.safe {
                val intent =
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        "package:${host.packageName}".toUri(),
                    )
                try {
                    grant.launch(intent)
                } catch (_: RuntimeException) {
                    grant.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                }
            }
    }
    fun preview() {
        host.safe { host.startActivity(access.intent(EntryPoint.PREVIEW)) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Glass {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Orbit(Modifier.size(78.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("Окно агента", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Caption("Общий чат и черновик. Микрофон включается по нажатию.")
                }
            }
            Spacer(Modifier.height(12.dp))
            Primary("Попробовать окно") { preview() }
        }
        Label("Поверх приложений")
        Glass {
            Entry(
                Icons.Rounded.Public,
                "Плавающая планета",
                if (access.planet && access.serviceRunning) "Включена вне агента"
                else if (overlay) "Показ разрешён" else "Нужно разрешение Android",
                action = {
                    Switch(
                        access.planet,
                        { if (it) requestPlanet() else access.setPlanetEnabled(false) },
                    )
                },
            )
            Caption(
                if (access.planet)
                    "Выйди из агента. Коснись планеты для вызова, перетащи к краю или удерживай для отключения."
                else
                    "Разреши показ поверх других приложений для Agent on Phone. Агент не читает экран."
            )
            if (access.planet && !access.serviceRunning) {
                TextButton(onClick = ::requestPlanet) { Text("Запустить снова") }
            }
            if (access.issue.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Caption(access.issue, color = colors.error)
            }
        }
        Label("Другие способы")
        Glass {
            Entry(
                Icons.Rounded.GridView,
                "Плитка «Агент»",
                if (access.tileAdded) "Добавлена в шторку" else "Открывает чат из быстрых настроек",
                colors.secondary,
            ) {
                addTile(host, vm)
            }
            Entry(
                Icons.AutoMirrored.Rounded.AddToHomeScreen,
                "Ярлык «Окно агента»",
                "Добавить на рабочий стол",
            ) {
                if (!access.pin())
                    vm.show("Удерживай значок приложения и перетащи «Окно агента» на рабочий стол.")
            }
            Entry(
                Icons.Rounded.NotificationsNone,
                "Уведомление",
                if (access.planet) "Показывается, пока работает планета"
                else "Открывать чат из шторки",
                colors.tertiary,
                action = {
                    Switch(
                        access.planet || access.notice,
                        { if (it) enable(false) else access.setNoticeEnabled(false) },
                        enabled = !access.planet,
                    )
                },
            )
            if (!allowed && (access.planet || access.notice || Build.VERSION.SDK_INT >= 33)) {
                TextButton(
                    onClick = {
                        host.safe {
                            host.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, host.packageName)
                            )
                        }
                    }
                ) {
                    Text("Разрешить уведомления в Android")
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Caption(
                "Для кнопки громкости выбери ярлык «Окно агента» в программе переназначения. Плитка и ярлык работают без планеты."
            )
        }
        if (access.planet || access.notice)
            Glass {
                Entry(
                    Icons.Rounded.RestartAlt,
                    "После перезагрузки",
                    "Вернуть выбранный вызов при загрузке Android",
                    action = { Switch(access.restore, access::setRestoreEnabled) },
                )
                if (access.restore)
                    Caption(
                        "На OriginOS проверь разрешение на автозапуск. Если прошивка остановит службу, включи планету заново."
                    )
            }
        AssistantRole(host)
        Glass {
            Entry(
                Icons.Rounded.Troubleshoot,
                "Диагностика вызова",
                "Служба, разрешения и последний запуск",
            ) {
                diagnostic = true
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    if (diagnostic)
        AlertDialog(
            onDismissRequest = { diagnostic = false },
            title = { Text("Диагностика вызова") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Status("Поверх приложений", overlay)
                    Status("Служба планеты", access.serviceRunning)
                    Status("Уведомления", allowed)
                    Status("Плитка", access.tileAdded)
                    HorizontalDivider()
                    if (access.requested > 0) {
                        Text("Запрос · ${access.lastSource}", fontWeight = FontWeight.SemiBold)
                        Caption(timeOf(access.requested))
                        Caption(
                            if (access.visible > 0) "Окно показано · ${timeOf(access.visible)}"
                            else "Окно ещё не показано"
                        )
                        if (access.visible < access.requested)
                            Caption(
                                "Вызов получен, показ окна пока не подтверждён.",
                                color = colors.error,
                            )
                    } else
                        Caption(
                            "Вызовов ещё не было. Нажми «Попробовать окно» или вызови его с рабочего стола."
                        )
                    if (access.issue.isNotBlank()) Caption(access.issue, color = colors.error)
                    Caption(
                        "Если после нажатия кнопки время не меняется, запрос не дошёл до агента. Проверь назначение кнопки и разрешение OriginOS на всплывающие окна в фоне."
                    )
                    Caption("Действие для переназначения кнопки")
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(host.packageName + ".SHOW_ASSISTANT", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { diagnostic = false }) { Text("Готово") } },
            dismissButton = {
                TextButton(
                    onClick = {
                        host.safe {
                            host.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    "package:${host.packageName}".toUri(),
                                )
                            )
                        }
                    }
                ) {
                    Text("Настройки Android")
                }
            },
        )
}

@Composable
private fun Status(title: String, on: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, Modifier.weight(1f))
        Text(if (on) "Да" else "Нет", color = if (on) colors.primary else muted)
    }
}

@Composable
private fun AssistantRole(host: MainActivity) {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val held =
        remember(state) {
            Build.VERSION.SDK_INT >= 29 &&
                runCatching {
                        host
                            .getSystemService(RoleManager::class.java)
                            .isRoleHeld(RoleManager.ROLE_ASSISTANT)
                    }
                    .getOrDefault(false)
        }
    // ROLE_ASSISTANT can be available but not requestable. Let Android display the picker.
    fun openSettings() {
        host.safe {
            try {
                host.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            } catch (_: RuntimeException) {
                host.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }
    }
    var offer by rememberSaveable { mutableStateOf(false) }
    Glass {
        Entry(
            Icons.Rounded.Assistant,
            "Системный помощник",
            if (held) "Уже назначен · изменить" else "По желанию · системные жесты",
        ) {
            if (held) openSettings() else offer = true
        }
    }
    if (offer)
        Confirm(
            "Выбор помощника",
            "В настройках Android можно выбрать Agent on Phone вместо текущего помощника. Доступ к тексту и снимкам экрана не требуется. На OriginOS выбор может находиться в «Экранном контексте», а жесты могут не сработать.",
            "Открыть настройки",
            { offer = false },
        ) {
            offer = false
            openSettings()
        }
}

private fun timeOf(value: Long) =
    DateTimeFormatter.ofPattern("dd.MM · HH:mm:ss")
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(value))

private fun addTile(host: MainActivity, vm: Agent) {
    val hint = "Открой редактирование плиток в шторке и добавь «Агент»."
    if (Build.VERSION.SDK_INT < 33) {
        vm.show(hint)
        return
    }
    try {
        host.getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(host, QuickTile::class.java),
            host.getString(R.string.quick_tile),
            SystemIcon.createWithResource(host, R.drawable.ic_quick),
            host.mainExecutor,
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                    host.access.setTilePresent(true)
                    vm.show("Плитка «Агент» уже в шторке.")
                }
                else -> vm.show(hint)
            }
        }
    } catch (_: RuntimeException) {
        vm.show(hint)
    }
}
