package dev.phone.agent

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ConversationPanel(host: MainActivity, state: DialogStatus, modifier: Modifier, empty: Boolean) {
    val phase = state.phase
    val accent by
        animateColorAsState(
            when (phase) {
                DialogPhase.LISTENING -> colors.primary
                DialogPhase.THINKING -> colors.tertiary
                DialogPhase.SPEAKING -> colors.secondary
                else -> muted
            },
            label = "dialog phase",
        )
    val scale by animateFloatAsState(1f + .21f * state.level, tween(105), label = "voice level")
    val subtitle =
        state.partial.ifBlank {
            state.hint.ifBlank {
                when (phase) {
                    DialogPhase.LISTENING -> "Скажи «Пауза» или «Стоп»"
                    DialogPhase.SPEAKING -> "После ответа снова слушаю"
                    DialogPhase.THINKING -> "Микрофон выключен"
                    else -> "Микрофон выключен"
                }
            }
        }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val available = maxHeight
        val hero = empty && available >= 225.dp
        Column(
            Modifier.widthIn(max = 480.dp)
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(accent.copy(.105f), colors.secondary.copy(.055f))
                    ),
                    radius,
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (hero) {
                Orbit(
                    Modifier.size((available - 155.dp).coerceIn(72.dp, 192.dp)).scale(scale),
                    phase != DialogPhase.PAUSED,
                )
                Text(
                    state.phase.title,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
                Text(
                    subtitle,
                    Modifier.padding(top = 4.dp, bottom = 12.dp),
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = muted,
                )
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Orbit(Modifier.size(58.dp).scale(scale), phase != DialogPhase.PAUSED)
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(
                            state.phase.title,
                            color = accent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                        )
                        Text(
                            subtitle,
                            color = muted,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (phase != DialogPhase.THINKING) {
                    val resume = phase == DialogPhase.PAUSED
                    val interrupt = phase == DialogPhase.SPEAKING
                    Button(
                        onClick = {
                            if (resume || interrupt) host.beginDialog() else host.pauseDialog()
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary,
                            ),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        Icon(
                            if (resume) Icons.Rounded.PlayArrow
                            else if (interrupt) Icons.Rounded.Mic else Icons.Rounded.Pause,
                            null,
                            Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (resume) "Продолжить" else if (interrupt) "Перебить" else "Пауза",
                            fontSize = 14.sp,
                        )
                    }
                }
                if (phase == DialogPhase.SPEAKING) {
                    IconButton(
                        onClick = host::pauseDialog,
                        modifier = Modifier.background(colors.secondary.copy(.13f), CircleShape),
                    ) {
                        Icon(Icons.Rounded.Pause, "Пауза", tint = colors.secondary)
                    }
                }
                FilledTonalButton(
                    onClick = host::endDialog,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    colors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = colors.error.copy(.12f),
                            contentColor = colors.error,
                        ),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Icon(Icons.Rounded.Stop, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Завершить", fontSize = 14.sp)
                }
            }
        }
    }
}
