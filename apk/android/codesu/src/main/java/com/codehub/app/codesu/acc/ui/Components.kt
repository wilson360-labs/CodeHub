package com.codehub.app.codesu.acc.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.codehub.app.codesu.R
import com.codehub.app.codesu.acc.tr

/** Rounded surface that groups rows. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().fixedContentSize().clip(RoundedCornerShape(20.dp)).background(Acc.colors.surface),
        content = content,
    )
}

@Composable
fun Hairline() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Acc.colors.line))
}

@Composable
fun ListRow(
    title: String,
    sub: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val c = Acc.colors
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = AccType.bodyMedium, color = c.ink)
            if (sub != null) Text(sub, style = AccType.small, color = c.mute)
        }
        trailing?.invoke()
    }
}

@Composable
fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Acc.colors
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = AccType.bodyMedium, color = c.ink)
            if (sub != null) Text(sub, style = AccType.small, color = c.mute)
        }
        AccSwitch(checked, null)
    }
}

/** Pass [onChange] for a switch that handles its own taps, null when the row does. Estilo iOS/MIUI. */
@Composable
fun AccSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?) {
    val c = Acc.colors
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val t by animateFloatFixed(if (checked) 1f else 0f, SpringSnappy)
    val stretch by animateFloatFixed(if (pressed) 1f else 0f, spring(dampingRatio = .6f, stiffness = 700f))
    val trackColor by animateColorFixed(if (checked) c.acc else c.line, tween(220))
    var wave by remember { mutableFloatStateOf(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(checked) {
        if (first) { first = false; return@LaunchedEffect }
        wave = 0f
        var start = 0L
        while (wave < 1f) {
            withFrameNanos { n ->
                if (start == 0L) start = n
                wave = ((n - start) / 450_000_000f).coerceAtMost(1f)
            }
        }
    }
    val tap = if (onChange != null) {
        Modifier
            .toggleable(
                value = checked, role = Role.Switch, interactionSource = src, indication = null,
                onValueChange = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onChange(it) },
            )
            .pointerInput(checked) {
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        if (total > 8f && !checked) onChange(true)
                        else if (total < -8f && checked) onChange(false)
                    },
                ) { change, amount -> change.consume(); total += amount }
            }
            .padding(vertical = 11.dp, horizontal = 4.dp)
    } else Modifier
    Box(tap) {
        val w = 46.dp; val h = 28.dp; val pad = 2.dp
        val thumbH = h - pad * 2
        val thumbW = thumbH + thumbH * .24f * stretch
        val x = pad + (w - pad * 2 - thumbW) * t
        Box(Modifier.size(w, h).clip(RoundedCornerShape(h / 2)).background(trackColor)) {
            if (wave < 1f) {
                Canvas(Modifier.size(w, h)) {
                    val cx = (pad + thumbH / 2 + (w - pad * 2 - thumbH) * t).toPx()
                    drawCircle(Color.White.copy(alpha = .35f * (1f - wave)), (size.width + size.height) * wave, androidx.compose.ui.geometry.Offset(cx, size.height / 2))
                }
            }
            Box(
                Modifier.offset(x = x, y = pad).size(thumbW, thumbH)
                    .shadow(3.dp, CircleShape).clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

/** One-shot slider confirmation. Flat track, native arrow knob, check morph on commit. */
@Composable
fun SlideToAction(
    text: String,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = Acc.colors
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var settleOffset by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    var endHaptic by remember { mutableStateOf(false) }
    val smoothOffset by animateFloatFixed(settleOffset, spring(dampingRatio = .82f, stiffness = 520f))
    val shownOffset = if (dragging || armed) dragOffset else smoothOffset
    val smoothColor by animateColorFixed(if (enabled) c.acc else c.line, tween(180))
    val check by animateFloatFixed(if (armed) 1f else 0f, tween(160))
    val height = 58.dp
    val edge = 5.dp
    val thumbSize = 48.dp

    BoxWithConstraints(
        modifier.fillMaxWidth().height(height).clip(CircleShape)
            .background(if (enabled) c.surface else c.bg)
            .border(1.5.dp, Brush.horizontalGradient(
                listOf(c.ok.copy(alpha = .56f), c.ok, c.ok.copy(alpha = .56f))), CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = text
                onClick {
                    if (enabled && !armed) { onComplete(); true } else false
                }
            }
            .pointerInput(enabled, armed) {
                val thumb = with(density) { thumbSize.toPx() }
                val side = with(density) { edge.toPx() }
                val maxOffset = (size.width - thumb - side * 2f).coerceAtLeast(1f)
                detectHorizontalDragGestures(
                    onDragStart = {
                        if (!enabled || armed) return@detectHorizontalDragGestures
                        dragging = true
                        endHaptic = false
                    },
                    onDragEnd = {
                        val thumb = with(density) { thumbSize.toPx() }
                        val side = with(density) { edge.toPx() }
                        val maxOffset = (size.width - thumb - side * 2f).coerceAtLeast(1f)
                        dragging = false
                        if (enabled && !armed && dragOffset >= maxOffset * .82f) {
                            dragOffset = maxOffset
                            settleOffset = maxOffset
                            armed = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else {
                            dragOffset = 0f
                            settleOffset = 0f
                        }
                        endHaptic = false
                    },
                    onDragCancel = {
                        dragging = false
                        dragOffset = 0f
                        settleOffset = 0f
                        endHaptic = false
                    },
                ) { change, amount ->
                    change.consume()
                    if (!enabled || armed) return@detectHorizontalDragGestures
                    val thumb = with(density) { thumbSize.toPx() }
                    val side = with(density) { edge.toPx() }
                    val maxOffset = (size.width - thumb - side * 2f).coerceAtLeast(1f)
                    dragOffset = (dragOffset + amount).coerceIn(0f, maxOffset)
                    if (dragOffset >= maxOffset * .82f && !endHaptic) {
                        endHaptic = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val offsetDp = with(density) { shownOffset.toDp() }
        val fillWidth = with(density) {
            if (shownOffset <= 1f) 0.dp
            else (shownOffset + thumbSize.toPx() / 2f).toDp().coerceAtMost(maxWidth)
        }
        val labelAlpha by animateFloatFixed(if (shownOffset > 0.5f) 0f else 1f, tween(120))
        if (fillWidth > 0.dp) {
            Box(Modifier.fillMaxHeight().width(fillWidth).align(Alignment.CenterStart).background(
                Brush.horizontalGradient(listOf(c.acc.copy(alpha = .80f), smoothColor, c.acc))))
        }
        LaunchedEffect(armed) {
            if (armed) {
                delay(140)
                onComplete()
                delay(200)
                dragOffset = 0f
                settleOffset = 0f
                armed = false
            }
        }
        Text(
            if (armed) tr("Listo", "Done") else text,
            style = AccType.button,
            color = Color.White,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (armed) 0.dp else thumbSize + edge * 2f)
                .alpha(if (armed) 1f else labelAlpha),
        )
        Box(
            Modifier.align(Alignment.CenterStart)
                .offset { IntOffset(offsetDp.roundToPx(), 0) }
                .padding(start = edge).size(thumbSize)
                .clip(CircleShape)
                .background(if (enabled) Color.White else c.surface)
                .border(1.5.dp, if (enabled) c.ok else c.line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(20.dp)) {
                val iconColor = if (enabled) c.ok else Color.White
                val strokeWidth = 2.4.dp.toPx()
                if (check < 1f) {
                    val arrow = Path().apply {
                        moveTo(size.width * .14f, size.height * .5f)
                        lineTo(size.width * .8f, size.height * .5f)
                        moveTo(size.width * .56f, size.height * .24f)
                        lineTo(size.width * .84f, size.height * .5f)
                        lineTo(size.width * .56f, size.height * .76f)
                    }
                    drawPath(
                        arrow, iconColor.copy(alpha = 1f - check),
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                if (check > 0f) {
                    val done = Path().apply {
                        moveTo(size.width * .12f, size.height * .52f)
                        lineTo(size.width * .44f, size.height * .78f)
                        lineTo(size.width * .88f, size.height * .24f)
                    }
                    drawPath(
                        done, iconColor.copy(alpha = check),
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
    }
}

@Composable
fun Chevron() {
    val color = Acc.colors.mute
    Canvas(Modifier.size(8.dp, 13.dp)) {
        val w = 2.dp.toPx()
        val p = Path().apply {
            moveTo(w / 2, w / 2)
            lineTo(size.width - w / 2, size.height / 2)
            lineTo(w / 2, size.height - w / 2)
        }
        drawPath(p, color, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun RadioDot(selected: Boolean) {
    val c = Acc.colors
    Box(
        Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (selected) c.acc else c.line, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(c.acc))
    }
}

/** Small circular refresh control; disabled while a cache scan is already running. */
@Composable
fun RefreshButton(scanning: Boolean, onClick: () -> Unit) {
    val c = Acc.colors
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(c.surface)
            .clickable(enabled = !scanning, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_acc_refresh),
            contentDescription = tr("Actualizar tamaño de caché", "Refresh cache size"),
            tint = if (scanning) c.mute else c.ink,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    ghost: Boolean = false,
) {
    val c = Acc.colors
    val shape = RoundedCornerShape(16.dp)
    val bg = when { ghost -> Color.Transparent; enabled -> c.acc; else -> c.line }
    val fg = Color.White
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatFixed(if (pressed && enabled) .975f else 1f, spring(dampingRatio = .7f, stiffness = 620f))
    val haptic = LocalHapticFeedback.current
    Box(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (!ghost && enabled) Modifier.shadow(3.dp, shape) else Modifier)
            .clip(shape)
            .then(if (ghost) Modifier.background(bg) else Modifier.background(
                Brush.horizontalGradient(listOf(c.acc, c.acc.copy(red = (c.acc.red * .78f).coerceIn(0f, 1f))), 0f, 720f), shape))
            .then(Modifier.border(1.5.dp, if (ghost) c.ok.copy(alpha = .65f) else c.ok, shape))
            .clickable(
                enabled = enabled || ghost,
                role = Role.Button,
                interactionSource = src,
                indication = null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = AccType.button, color = fg, maxLines = 1)
    }
}

@Composable
fun SmallButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, ghost: Boolean = false) {
    val c = Acc.colors
    val shape = RoundedCornerShape(12.dp)
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatFixed(if (pressed) .96f else 1f, spring(dampingRatio = .7f, stiffness = 640f))
    val haptic = LocalHapticFeedback.current
    Box(
        modifier
            .height(44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .then(if (ghost) Modifier.background(Color.Transparent) else Modifier.background(
                Brush.horizontalGradient(listOf(c.acc, c.acc.copy(red = (c.acc.red * .78f).coerceIn(0f, 1f))), 0f, 560f), shape))
            .then(Modifier.border(1.5.dp, if (ghost) c.ok.copy(alpha = .65f) else c.ok, shape))
            .clickable(
                role = Role.Button,
                interactionSource = src,
                indication = null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = AccType.title, color = if (ghost) c.ink else c.onAcc, maxLines = 1)
    }
}

enum class BadgeState { Done, Current, Off }

@Composable
fun StepBadge(state: BadgeState, number: Int) {
    val c = Acc.colors
    val ring = if (state == BadgeState.Off) c.line else c.acc
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (state == BadgeState.Done) c.acc else Color.Transparent)
            .border(2.dp, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (state == BadgeState.Done) {
            Canvas(Modifier.size(14.dp)) {
                val p = Path().apply {
                    moveTo(size.width * 0.2f, size.height * 0.52f)
                    lineTo(size.width * 0.42f, size.height * 0.74f)
                    lineTo(size.width * 0.8f, size.height * 0.3f)
                }
                drawPath(p, c.onAcc, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        } else {
            Text("$number", style = AccType.smallSemi, color = if (state == BadgeState.Current) c.ok else Color.White)
        }
    }
}

@Composable
fun Tag(text: String) {
    val c = Acc.colors
    Text(
        text,
        style = AccType.small,
        color = c.mute,
        modifier = Modifier
            .border(1.dp, c.line, RoundedCornerShape(99.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val c = Acc.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bg).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val on = value == selected
            val shape = RoundedCornerShape(9.dp)
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(shape)
                    .background(if (on) c.surface else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, c.line, shape) else Modifier)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(value) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = if (on) AccType.smallSemi else AccType.small,
                    color = if (on) c.ink else c.mute,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Full-screen page with a back link and a large title. */
@Composable
fun SubScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = Acc.colors
    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)
    ) {
        Text(
            tr("Atrás", "Back"),
            style = AccType.bodyMedium,
        color = c.ok,
            modifier = Modifier.padding(top = 8.dp).clickable(onClick = onBack).padding(vertical = 10.dp, horizontal = 4.dp),
        )
        Text(title, style = AccType.h1, color = c.ink, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
        content()
    }
}
