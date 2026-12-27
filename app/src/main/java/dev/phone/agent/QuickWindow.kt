package dev.phone.agent

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun QuickWindow(vm: Agent, host: MainActivity, listening: Boolean) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val distance = with(LocalDensity.current) { 94.dp.toPx() }
    val offset by animateFloatAsState(drag, spring(stiffness = 1000f), label = "panel offset")
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(220, easing = LinearOutSlowInEasing)) }
    fun minimize() {
        if (closing) return
        closing = true
        host.quiet()
        vm.leaveChat()
        scope.launch {
            progress.animateTo(0f, tween(125))
            host.finish()
        }
    }
    BackHandler {
        when {
            host.dialogStatus.active -> host.endDialog()
            listening || host.speaking -> host.quiet()
            else -> minimize()
        }
    }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(.62f * progress.value),
                        .14f to Color.Black.copy(.35f * progress.value),
                        .9f to Color.Black.copy(.35f * progress.value),
                        1f to Color.Black.copy(.55f * progress.value),
                    )
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = "Свернуть окно",
                    onClick = ::minimize,
                )
        )
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .safeDrawingPadding()
                .imePadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val dense = maxHeight < 280.dp
            val h =
                if (maxHeight < 500.dp) maxHeight else (maxHeight * .58f).coerceIn(400.dp, 514.dp)
            val shape = RoundedCornerShape(if (dense) 20.dp else 30.dp)
            val dark = colors.background.luminance() < .5f
            Surface(
                modifier =
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().height(h).graphicsLayer {
                        translationY = offset + (1f - progress.value) * distance
                        alpha = progress.value
                    },
                color = colors.background,
                shape = shape,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(.74f)),
                shadowElevation = 18.dp,
            ) {
                Column(
                    Modifier.fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFF31C4AC).copy(if (dark) .14f else .09f),
                                    Color.Transparent,
                                    Color(0xFF8872E8).copy(.13f),
                                )
                            )
                        )
                        .padding(horizontal = 14.dp)
                        .padding(bottom = if (dense) 2.dp else 12.dp)
                ) {
                    if (h >= 158.dp) {
                        Column(
                            Modifier.fillMaxWidth()
                                .draggable(
                                    orientation = Orientation.Vertical,
                                    state =
                                        rememberDraggableState {
                                            drag = (drag + it).coerceAtLeast(0f)
                                        },
                                    onDragStopped = { velocity ->
                                        if (drag > distance || velocity > 1500f) minimize()
                                        else drag = 0f
                                    },
                                )
                        ) {
                            if (!dense)
                                Box(
                                    Modifier.align(Alignment.CenterHorizontally)
                                        .padding(top = 10.dp, bottom = 3.dp)
                                        .size(36.dp, 4.dp)
                                        .background(muted.copy(.36f), CircleShape)
                                )
                            Row(
                                Modifier.fillMaxWidth().height(if (dense) 44.dp else 58.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (
                                    (vm.current.messages.isNotEmpty() || dense) &&
                                        !host.dialogStatus.active
                                ) {
                                    Orbit(Modifier.size(42.dp), listening)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                                    Text(
                                        "Agent on Phone",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!dense)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                Modifier.size(6.dp)
                                                    .background(
                                                        if (vm.online) colors.primary
                                                        else colors.secondary,
                                                        CircleShape,
                                                    )
                                            )
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                if (vm.online)
                                                    vm.model?.title
                                                        ?: vm.profile.model.ifBlank { "ChatGPT" }
                                                else "На устройстве",
                                                color = muted,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                }
                                IconButton(
                                    onClick = {
                                        host.quiet()
                                        vm.newChat()
                                    },
                                    enabled = !vm.working && vm.pending == null,
                                ) {
                                    Icon(Icons.Rounded.Add, "Новый чат")
                                }
                                IconButton(onClick = host::expand) {
                                    Icon(
                                        Icons.Rounded.OpenInFull,
                                        "Развернуть чат",
                                        Modifier.size(20.dp),
                                    )
                                }
                                IconButton(onClick = ::minimize) {
                                    Icon(Icons.Rounded.KeyboardArrowDown, "Свернуть")
                                }
                            }
                        }
                    }
                    if (!vm.loaded || !vm.prefs.seen) {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Orbit(Modifier.size(100.dp))
                            if (vm.loaded) {
                                Caption("Сначала выбери профиль или локальный режим.")
                                Spacer(Modifier.height(12.dp))
                                Primary("Открыть Agent on Phone") { host.expand() }
                            } else if (!vm.working) {
                                TextButton(onClick = vm::start) { Text("Повторить запуск") }
                            }
                        }
                    } else Box(Modifier.weight(1f).fillMaxWidth()) { Chat(vm, host, listening) }
                }
            }
        }
    }
}

@Composable
fun QuickGreeting(modifier: Modifier, listening: Boolean, vm: Agent, host: MainActivity) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val heightAvailable = maxHeight
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (heightAvailable >= 130.dp)
                Orbit(Modifier.size((heightAvailable - 112.dp).coerceIn(60.dp, 150.dp)), listening)
            if (heightAvailable >= 48.dp)
                Text(
                    if (listening) "Слушаю…" else "Чем помочь?",
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    lineHeight = 29.sp,
                    letterSpacing = (-.45).sp,
                )
            if (heightAvailable >= 193.dp && !listening) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = {
                            host.quiet()
                            vm.send("Проложи маршрут домой")
                        },
                        label = { Text("Домой") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.NearMe,
                                null,
                                Modifier.size(16.dp),
                                tint = colors.primary,
                            )
                        },
                        enabled = !vm.working,
                        shape = CircleShape,
                    )
                    AssistChip(
                        onClick = {
                            host.quiet()
                            vm.send("Поставь таймер на 15 минут")
                        },
                        label = { Text("15 минут") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Timer,
                                null,
                                Modifier.size(16.dp),
                                tint = colors.tertiary,
                            )
                        },
                        enabled = !vm.working,
                        shape = CircleShape,
                    )
                }
            }
        }
    }
}
