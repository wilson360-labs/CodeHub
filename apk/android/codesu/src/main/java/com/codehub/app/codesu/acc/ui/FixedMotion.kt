package com.codehub.app.codesu.acc.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.asState
import androidx.compose.runtime.remember
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** Escala fija 1x: las animaciones de CodeSu ignoran "Escala de animación" del sistema. */
object FixedMotionScale : MotionDurationScale {
    override val scaleFactor: Float = 1f
}

@Composable
fun animateFloatFixed(
    target: Float,
    spec: AnimationSpec<Float> = tween(220),
): State<Float> {
    val anim = remember { Animatable(target) }
    LaunchedEffect(target) { withContext(FixedMotionScale) { anim.animateTo(target, spec) } }
    return anim.asState()
}

@Composable
fun animateColorFixed(target: Color, spec: AnimationSpec<Float> = tween(200)): State<Color> {
    val from = remember { arrayOf(target) }
    val to = remember { arrayOf(target) }
    val frac = remember { Animatable(1f) }
    LaunchedEffect(target) {
        from[0] = lerp(from[0], to[0], frac.value)
        to[0] = target
        withContext(FixedMotionScale) { frac.snapTo(0f); frac.animateTo(1f, spec) }
    }
    val out = remember { androidx.compose.runtime.mutableStateOf(target) }
    // el estado derivado se recalcula en cada frame de la animación
    out.value = lerp(from[0], to[0], frac.value)
    return out
}

val SpringSnappy: AnimationSpec<Float> = spring(dampingRatio = 0.62f, stiffness = 520f)

/** animateContentSize que no depende de la escala de animación del sistema. */
fun androidx.compose.ui.Modifier.fixedContentSize(): androidx.compose.ui.Modifier = androidx.compose.ui.composed {
    val anim = remember { Animatable(-1f) }
    val target = remember { androidx.compose.runtime.mutableFloatStateOf(-1f) }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { target.floatValue }.collectLatest { t ->
            if (t < 0f) return@collectLatest
            if (anim.value < 0f) anim.snapTo(t)
            else withContext(FixedMotionScale) { anim.animateTo(t, spring(dampingRatio = .85f, stiffness = 700f)) }
        }
    }
    androidx.compose.ui.layout.layout { m, c ->
        val p = m.measure(c)
        target.floatValue = p.height.toFloat()
        val h = if (anim.value < 0f) p.height else anim.value.toInt()
        layout(p.width, h) { p.place(0, 0) }
    }
}
