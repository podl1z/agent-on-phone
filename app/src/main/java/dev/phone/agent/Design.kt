package dev.phone.agent

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Night =
    darkColorScheme(
        background = Color(0xFF090E16),
        surface = Color(0xFF111923),
        surfaceContainer = Color(0xFF17212F),
        surfaceContainerHigh = Color(0xFF1B2736),
        surfaceVariant = Color(0xFF222E40),
        primary = Color(0xFF81EFD4),
        onPrimary = Color(0xFF04362D),
        secondary = Color(0xFFB7AAFF),
        tertiary = Color(0xFFFFBB91),
        onSurface = Color(0xFFF2F6FB),
        onBackground = Color(0xFFF2F6FB),
        onSurfaceVariant = Color(0xFFA8B5C8),
        outline = Color(0xFF8DA0B7),
        outlineVariant = Color(0xFF344153),
        error = Color(0xFFFFA29E),
    )
private val Day =
    lightColorScheme(
        background = Color(0xFFF5F8FC),
        surface = Color.White,
        surfaceContainer = Color(0xFFF0F4FA),
        surfaceContainerHigh = Color(0xFFEBEFF8),
        surfaceVariant = Color(0xFFDFE8F4),
        primary = Color(0xFF006958),
        onPrimary = Color.White,
        secondary = Color(0xFF5848B3),
        tertiary = Color(0xFFA44A18),
        onSurface = Color(0xFF142238),
        onBackground = Color(0xFF142238),
        onSurfaceVariant = Color(0xFF53627A),
        outline = Color(0xFF62738C),
        outlineVariant = Color(0xFFC9D2E0),
    )
val colors
    @Composable get() = MaterialTheme.colorScheme
val muted
    @Composable get() = colors.onSurfaceVariant
val radius = RoundedCornerShape(24.dp)

@Composable
fun AgentTheme(dark: Boolean, transparent: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Night else Day) {
        if (transparent) {
            content()
            return@MaterialTheme
        }
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.matchParentSize()) {
                    val a = if (dark) 0.13f else 0.09f
                    drawRect(
                        Brush.radialGradient(
                            listOf(Color(0xFF3BC6BF).copy(a), Color.Transparent),
                            Offset(size.width * .09f, 0f),
                            size.width * .97f,
                        )
                    )
                    drawRect(
                        Brush.radialGradient(
                            listOf(Color(0xFF8462F6).copy(a), Color.Transparent),
                            Offset(size.width, size.height * .52f),
                            size.width * .94f,
                        )
                    )
                }
                content()
            }
        }
    }
}

@Composable
fun Orbit(modifier: Modifier = Modifier, lively: Boolean = false) {
    val animate = rememberInfiniteTransition(label = "orbit")
    val phase by
        animate.animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(if (lively) 1950 else 14500, easing = LinearEasing)),
            label = "phase",
        )
    val dark = colors.background.luminance() < 0.5
    Canvas(modifier) {
        val t = phase * 2 * PI.toFloat()
        val r = size.minDimension * .29f * (1f + .024f * sin(t * 2))
        val c = center
        fun p(dx: Float, dy: Float) = Offset(c.x + r * dx, c.y + r * dy)
        val aqua = Color(0xFF65FFE0)
        val lilac = Color(0xFFA084FF)
        drawCircle(
            Brush.radialGradient(
                listOf(aqua.copy(.24f), lilac.copy(.09f), Color.Transparent),
                c,
                r * 1.65f,
            ),
            r * 1.65f,
        )
        for (i in 0..28) {
            val a = i * 2.4f
            val radius = 1.28f + (i * 37 % 100) * .009f
            drawCircle(
                (if (dark) Color.White else Color(0xFF585499)).copy(.28f + .24f * sin(a + t)),
                (.009f + .008f * (i % 3)) * r,
                p(cos(a) * radius, sin(a) * radius * .81f),
            )
        }
        fun arc(angle: Float, rx: Float, ry: Float, front: Boolean, wide: Boolean) {
            rotate(angle, c) {
                val line =
                    Path().apply {
                        arcTo(Rect(p(-rx, -ry), p(rx, ry)), if (front) 0f else 180f, 180f, true)
                    }
                val brush =
                    Brush.linearGradient(
                        listOf(lilac, Color(0xFFE0FCFF), aqua),
                        p(-rx, 0f),
                        p(rx, 0f),
                    )
                drawPath(
                    line,
                    brush,
                    alpha = if (wide) .92f else .43f,
                    style = Stroke(r * (if (wide) .033f else .014f)),
                )
                if (wide && (sin(t) > 0) == front) {
                    val dot = p(cos(t) * rx, sin(t) * ry)
                    drawCircle(
                        Brush.radialGradient(listOf(aqua, Color.Transparent), dot, r * .18f),
                        r * .18f,
                        dot,
                    )
                    drawCircle(Color(0xFFEFFFFF), r * .055f, dot)
                }
            }
        }
        arc(26f, 1.52f, .61f, false, false)
        arc(-23f, 1.81f, .5f, false, true)
        drawCircle(
            Brush.radialGradient(
                listOf(
                    Color(0xFFEFFFFC),
                    aqua,
                    Color(0xFF2EB8C0),
                    Color(0xFF30519E),
                    Color(0xFF302756),
                    Color(0xFF907AF2),
                ),
                p(-.34f, -.5f),
                r * 1.61f,
            ),
            r,
            c,
        )
        clipOrb(c, r) {
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0xFF100E53).copy(.82f), Color.Transparent),
                    p(.18f, .31f),
                    r * .93f,
                ),
                r,
                c,
            )
            drawCircle(
                Brush.radialGradient(
                    listOf(lilac.copy(.95f), Color.Transparent),
                    p(.63f, .73f),
                    r * .95f,
                ),
                r,
                c,
            )
            for (i in 0..16) {
                val a = i / 16f
                val wave =
                    Path().apply {
                        moveTo(p(-1.3f, .6f - a).x, p(0f, .6f - a).y)
                        cubicTo(
                            p(-.71f, 0f).x,
                            p(0f, -1.34f + a * .4f).y,
                            p(.32f, 0f).x,
                            p(0f, 1f - a * .5f + .18f * sin(t)).y,
                            p(1.15f, 0f).x,
                            p(0f, -.55f + a * .5f).y,
                        )
                    }
                drawPath(wave, Color.White.copy(.07f + a * .085f), style = Stroke(r * .008f))
            }
        }
        drawCircle(
            Brush.linearGradient(
                listOf(Color.White, aqua.copy(.25f), lilac),
                p(-.6f, -.7f),
                p(.7f, .8f),
            ),
            r,
            c,
            style = Stroke(r * .018f),
        )
        arc(26f, 1.52f, .61f, true, false)
        arc(-23f, 1.81f, .5f, true, true)
        drawCircle(lilac, r * .06f, p(-1.12f, -.83f))
    }
}

private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.clipOrb(
    c: Offset,
    r: Float,
    draw: () -> Unit,
) {
    drawContext.canvas.save()
    drawContext.canvas.clipPath(Path().apply { addOval(Rect(c, r)) })
    draw()
    drawContext.canvas.restore()
}

@Composable
fun Glass(
    modifier: Modifier = Modifier,
    click: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = colors.background.luminance() < .5f
    Column(
        modifier
            .fillMaxWidth()
            .clip(radius)
            .background(
                Brush.linearGradient(
                    listOf(
                        colors.surfaceContainerHigh.copy(if (dark) .76f else .5f),
                        colors.surface.copy(.82f),
                    )
                )
            )
            .border(1.dp, colors.outlineVariant.copy(.55f), radius)
            .then(if (click != null) Modifier.clickable(onClick = click) else Modifier)
            .padding(18.dp),
        content = content,
    )
}

@Composable
fun BadgeIcon(icon: ImageVector, tint: Color = colors.primary, size: Int = 40) {
    Box(
        Modifier.size(size.dp).background(tint.copy(.13f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size((size * .53).dp))
    }
}

@Composable
fun Round(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    active: Boolean = true,
    tint: Color = colors.onSurface,
) {
    IconButton(
        onClick = onClick,
        enabled = active,
        modifier =
            Modifier.size(46.dp)
                .background(colors.surfaceContainerHigh.copy(.72f), CircleShape)
                .border(1.dp, colors.outlineVariant.copy(.4f), CircleShape),
    ) {
        Icon(
            icon,
            label,
            tint = if (active) tint else muted.copy(.4f),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
fun Heading(text: String) {
    Text(
        text,
        fontSize = 28.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-.7).sp,
        lineHeight = 34.sp,
    )
}

@Composable
fun Caption(text: String, modifier: Modifier = Modifier, color: Color = muted) =
    Text(text, modifier, fontSize = 14.sp, lineHeight = 20.sp, color = color)

@Composable
fun Label(text: String) {
    Text(
        text.uppercase(),
        Modifier.padding(start = 5.dp, top = 10.dp, bottom = 2.dp),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = muted,
        letterSpacing = 1.5.sp,
    )
}

@Composable
fun Primary(text: String, enabled: Boolean = true, click: () -> Unit) {
    Button(
        onClick = click,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        shape = RoundedCornerShape(18.dp),
    ) {
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable
fun Entry(
    icon: ImageVector,
    title: String,
    detail: String = "",
    color: Color = colors.primary,
    action: (@Composable () -> Unit)? = null,
    click: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .then(if (click != null) Modifier.clickable(onClick = click) else Modifier)
            .padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BadgeIcon(icon, color)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 16.sp)
            if (detail.isNotEmpty()) Caption(detail)
        }
        if (action != null) action()
        else if (click != null) Icon(Icons.Rounded.ChevronRight, null, tint = muted)
    }
}

@Composable
fun Confirm(title: String, detail: String, ok: String, cancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(title) },
        text = { Text(detail) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(ok) } },
        dismissButton = { TextButton(onClick = cancel) { Text("Отмена") } },
    )
}
