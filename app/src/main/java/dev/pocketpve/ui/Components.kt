package dev.pocketpve.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import android.graphics.drawable.ColorDrawable
import dev.pocketpve.ui.theme.Ink
import dev.pocketpve.ui.theme.Mono

@Composable
fun Wordmark() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ClusterMark(Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("CleanPVE", style = MaterialTheme.typography.titleMedium, color = Ink.text)
    }
}

@Composable
fun ClusterMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val paint = Ink.text
        val r = size.minDimension * 0.12f
        val top = Offset(size.width / 2f, size.height * 0.28f)
        val left = Offset(size.width * 0.28f, size.height * 0.72f)
        val right = Offset(size.width * 0.72f, size.height * 0.72f)
        val stroke = Stroke(width = size.minDimension * 0.06f, cap = StrokeCap.Round)
        drawLine(paint, top, left, stroke.width, cap = StrokeCap.Round)
        drawLine(paint, top, right, stroke.width, cap = StrokeCap.Round)
        drawLine(paint, left, right, stroke.width, cap = StrokeCap.Round)
        listOf(top, left, right).forEach { center ->
            drawCircle(paint, r, center)
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier.padding(start = 4.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelSmall,
        color = Ink.tertiary,
    )
}

@Composable
fun PocketField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    secret: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = true,
) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Ink.secondary, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = placeholder?.let { hint -> { Text(hint, color = Ink.tertiary) } },
            singleLine = singleLine,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = keyboard,
            keyboardActions = actions,
            shape = RoundedCornerShape(16.dp),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink.text),
            colors = fieldColors(),
        )
    }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Ink.text,
    unfocusedTextColor = Ink.text,
    focusedContainerColor = Ink.field,
    unfocusedContainerColor = Ink.field,
    disabledContainerColor = Ink.field,
    cursorColor = Color.White,
    focusedBorderColor = Ink.focus,
    unfocusedBorderColor = Ink.line,
    focusedPlaceholderColor = Ink.tertiary,
    unfocusedPlaceholderColor = Ink.tertiary,
    errorBorderColor = Ink.danger,
)

@Composable
fun SearchField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink.text),
        cursorBrush = SolidColor(Color.White),
        singleLine = true,
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(Ink.field)
                    .border(1.dp, Ink.line, RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, color = Ink.tertiary, style = MaterialTheme.typography.bodyLarge)
                    inner()
                }
            }
        },
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, loading: Boolean = false) {
    Box(
        modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) Ink.white else Ink.chip)
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Ink.black, strokeWidth = 2.dp)
        } else {
            Text(text, color = if (enabled) Ink.black else Ink.tertiary, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun GhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Ink.text) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, Ink.lineStrong, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Ink.field)
            .padding(4.dp),
    ) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) Ink.white else Color.Transparent)
                    .clickable(role = Role.Button) { onSelect(value) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (on) Ink.black else Ink.secondary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Ink.white else Ink.surface)
            .border(1.dp, if (selected) Ink.white else Ink.line, RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        color = if (selected) Ink.black else Ink.secondary,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
fun SurfaceCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Ink.surface)
            .border(1.dp, Ink.line, RoundedCornerShape(18.dp))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun NoteCard(text: String, tone: Tone = Tone.Neutral, modifier: Modifier = Modifier) {
    val (bg, fg, line) = when (tone) {
        Tone.Neutral -> Triple(Ink.field, Ink.secondary, Ink.line)
        Tone.Warn -> Triple(Ink.warnBg, Ink.warn, Ink.warn.copy(alpha = 0.35f))
        Tone.Danger -> Triple(Ink.dangerBg, Ink.danger, Ink.danger.copy(alpha = 0.35f))
    }
    Text(
        text,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, line, RoundedCornerShape(16.dp))
            .padding(14.dp),
        color = fg,
        style = MaterialTheme.typography.bodyMedium,
    )
}

enum class Tone { Neutral, Warn, Danger }

@Composable
fun StatusPill(status: String) {
    val (bg, fg) = statusColors(status)
    Row(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(RoundedCornerShape(99.dp)).background(fg))
        Spacer(Modifier.width(6.dp))
        Text(status.replaceFirstChar { it.uppercase() }, color = fg, style = MaterialTheme.typography.labelSmall)
    }
}

fun statusColors(status: String): Pair<Color, Color> = when (status) {
    "running" -> Ink.okBg to Ink.ok
    "paused", "suspended" -> Ink.warnBg to Ink.paused
    "unknown" -> Ink.warnBg to Ink.warn
    else -> Ink.chip to Ink.secondary
}

@Composable
fun Meter(label: String, fraction: Float, caption: String, color: Color) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), label = label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(36.dp), color = Ink.tertiary, style = MaterialTheme.typography.labelMedium)
        Box(
            Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(Ink.track),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animated)
                    .background(color),
            )
        }
        Text(
            caption,
            modifier = Modifier.width(96.dp),
            color = Ink.secondary,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
fun Skeleton(height: Int = 112) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Ink.surface),
    )
}

@Composable
fun Sparkline(points: List<Pair<Long, Double>>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(150.dp)) {
        val grid = Ink.line
        for (step in 1..3) {
            val y = size.height * step / 4f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
        if (points.size < 2) return@Canvas
        val minT = points.first().first.toFloat()
        val maxT = points.last().first.toFloat().let { if (it <= minT) minT + 1f else it }
        val maxV = points.maxOf { it.second }.let { if (it <= 0.0) 1.0 else it }
        fun x(t: Long) = ((t - minT) / (maxT - minT)) * size.width
        fun y(v: Double) = size.height - (v / maxV).toFloat() * (size.height - 8f) - 4f
        val line = Path()
        points.forEachIndexed { index, (t, v) ->
            val px = x(t)
            val py = y(v)
            if (index == 0) line.moveTo(px, py) else line.lineTo(px, py)
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(x(points.last().first), size.height)
            lineTo(x(points.first().first), size.height)
            close()
        }
        drawPath(fill, color.copy(alpha = 0.16f))
        drawPath(line, color, style = Stroke(width = 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun PocketDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        Box(Modifier.fillMaxSize().fullScreenSafeInsets().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Ink.surface)
                    .border(1.dp, Ink.line, RoundedCornerShape(22.dp))
                    .padding(20.dp),
                content = content,
            )
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    danger: Boolean = false,
    match: String? = null,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    PocketDialog(onDismiss) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = Ink.text)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Ink.secondary)
        if (match != null) {
            Spacer(Modifier.height(14.dp))
            PocketField("Type $match to confirm", typed, { typed = it })
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton("Cancel", onDismiss, Modifier.weight(1f))
            val enabled = match == null || typed == match
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (!enabled) Ink.chip else if (danger) Ink.danger else Ink.white)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onConfirm),
                contentAlignment = Alignment.Center,
            ) {
                Text(confirm, color = if (!enabled) Ink.tertiary else if (danger) Ink.black else Ink.black, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun IconAction(icon: ImageVector, label: String, enabled: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp)) {
        Box(
            Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (enabled) Ink.field else Ink.surface)
                .border(1.dp, if (danger && enabled) Ink.danger.copy(alpha = 0.45f) else Ink.line, RoundedCornerShape(16.dp))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = if (!enabled) Ink.tertiary else if (danger) Ink.danger else Ink.text)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = if (enabled) Ink.secondary else Ink.tertiary, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
    }
}

@Composable
fun KeyChip(label: String, active: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) Ink.white else Ink.field)
            .border(1.dp, if (active) Ink.white else Ink.line, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        color = if (active) Ink.black else Ink.text,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
fun EmptyText(text: String) {
    Text(text, color = Ink.secondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 24.dp))
}
