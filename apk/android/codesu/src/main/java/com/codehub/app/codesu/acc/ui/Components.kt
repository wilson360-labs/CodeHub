package com.codehub.app.codesu.acc.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.draw.drawWithContent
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

/** One-shot slider confirmation. Track quiet, thumb deliberate, check morph on commit. */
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
    var dragged by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    var endHaptic by remember { mutableStateOf(false) }
    val smoothOffset by animateFloatFixed(dragged, spring(dampingRatio = .72f, stiffness = 700f))
    val smoothColor by animateColorFixed(if (enabled) c.acc else c.line, tween(180))
    val check by animateFloatFixed(if (armed) 1f else 0f, tween(160))
    val height = 58.dp
    val edge = 5.dp
    val thumbSize = 48.dp

    BoxWithConstraints(
        modifier.fillMaxWidth().height(height).clip(CircleShape)
            .background(if (enabled) c.surface else c.bg)
            .border(1.dp, c.mute.copy(alpha = .18f), CircleShape)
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
                detectDragGestures(
                    onDragStart = { endHaptic = false },
                    onDragEnd = {
                        if (enabled && !armed && dragged >= maxOffset * .82f) {
                            dragged = maxOffset
                            armed = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else dragged = 0f
                        endHaptic = false
                    },
                    onDragCancel = { dragged = 0f; endHaptic = false },
                ) { change, amount ->
                    change.consume()
                    if (!enabled || armed) return@detectDragGestures
                    dragged = (dragged + amount.x).coerceIn(0f, maxOffset)
                    if (dragged >= maxOffset * .82f && !endHaptic) {
                        endHaptic = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val maxOffset = with(density) { (maxWidth - thumbSize - edge * 2f).toPx().coerceAtLeast(1f) }
        val offsetDp = with(density) { smoothOffset.toDp() }
        val fillWidth = with(density) {
            (smoothOffset + thumbSize.toPx() + edge.toPx()).toDp().coerceAtMost(maxWidth)
        }
        val progress = (smoothOffset / maxOffset).coerceIn(0f, 1f)
        val labelAlpha = (1f - progress / .22f).coerceAtLeast(0f)
        var shine by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(enabled, armed) {
            if (!enabled || armed) {
                shine = 0f
                return@LaunchedEffect
            }
            while (true) withFrameNanos { shine = (it % 1_800_000_000L) / 1_800_000_000f }
        }
        Box(Modifier.fillMaxHeight().width(fillWidth).align(Alignment.CenterStart).background(smoothColor))
        LaunchedEffect(armed) {
            if (armed) {
                delay(140)
                onComplete()
                delay(200)
                dragged = 0f
                armed = false
            }
        }
        Text(
            if (armed) tr("Listo", "Done") else text,
            style = AccType.button,
            color = if (enabled && progress >= .24f) c.onAcc else if (enabled) c.ink else c.ink.copy(alpha = .72f),
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(start = 52.dp, end = 12.dp)
                .alpha(if (armed) 1f else labelAlpha)
                .graphicsLayer(alpha = .99f)
                .drawWithContent {
                    drawContent()
                    if (enabled && !armed && shine > 0f && progress < .06f) {
                        val x = size.width * (shine * 2.2f - .6f)
                        drawRect(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, Color.White.copy(alpha = .55f), Color.Transparent),
                                startX = x - size.width * .25f, endX = x + size.width * .25f,
                            ),
                            blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop,
                        )
                    }
                },
        )
        Box(
            Modifier.offset { IntOffset(offsetDp.roundToPx(), 0) }
                .padding(start = edge).size(thumbSize).shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(if (enabled) c.surface else c.bg),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(19.dp)) {
                val strokeWidth = 2.2.dp.toPx()
                val iconColor = if (enabled) c.acc else c.mute
                if (check < 1f) {
                    for (index in 0..1) {
                        val x = size.width * (.12f + index * .38f)
                        val path = Path().apply {
                            moveTo(x, size.height * .22f)
                            lineTo(x + size.width * .26f, size.height * .5f)
                            lineTo(x, size.height * .78f)
                        }
                        drawPath(
                            path, iconColor.copy(alpha = 1f - check),
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }
                if (check > 0f) {
                    val path = Path().apply {
                        moveTo(size.width * .12f, size.height * .52f)
                        lineTo(size.width * .44f, size.height * .78f)
                        lineTo(size.width * .88f, size.height * .24f)
                    }
                    drawPath(
                        path, iconColor.copy(alpha = check),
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
    val fg = when { ghost -> c.ink; enabled -> c.onAcc; else -> c.ink.copy(alpha = .72f) }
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
            .background(bg)
            .then(if (ghost) Modifier.border(1.dp, c.line, shape) else Modifier)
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
            .background(if (ghost) Color.Transparent else c.acc)
            .then(if (ghost) Modifier.border(1.dp, c.line, shape) else Modifier)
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
            Text("$number", style = AccType.smallSemi, color = if (state == BadgeState.Current) c.acc else c.mute)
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
            color = c.acc,
            modifier = Modifier.padding(top = 8.dp).clickable(onClick = onBack).padding(vertical = 10.dp, horizontal = 4.dp),
        )
        Text(title, style = AccType.h1, color = c.ink, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
        content()
    }
}
