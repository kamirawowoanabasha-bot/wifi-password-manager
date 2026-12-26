package com.jarvis.perso

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarvis.perso.JarvisState.Phase
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Allure de l'orbe selon ce que fait Jarvis : taille, vitesse de la sphère, lumière, vitesse des anneaux. */
internal class Look(val size: Float, val spin: Float, val light: Float, val rings: Float) { val slow get() = spin < 0.2f }

private const val RESTING_MS = 22L

internal fun look(phase: Phase) = when (phase) {
    Phase.OFF -> Look(0.82f, 0.05f, 0.32f, 0.04f)
    Phase.LOADING -> Look(0.64f, 1.3f, 0.65f, 1.6f)
    Phase.WAITING -> Look(0.90f, 0.16f, 0.86f, 0.18f)
    Phase.LISTENING -> Look(1.0f, 0.28f, 1.0f, 0.4f)
    Phase.WORKING -> Look(0.78f, 1.05f, 0.92f, 1.9f)
    Phase.SPEAKING -> Look(0.95f, 0.34f, 1.0f, 0.55f)
}

/** L'orbe de Jarvis : une sphère de points entourée d'anneaux, qui bouge avec la voix que l'on entend. */
@Composable
fun Reactor(phase: Phase, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val calm by setting { calm }
    val accent = if (phase == Phase.OFF) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary
    val sphere = remember { Sphere(look(phase)) }
    val target by rememberUpdatedState(look(phase))
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(calm) {
        var last = 0L
        while (true) {
            withInfiniteAnimationFrameNanos { now ->
                val moved = sphere.step(if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f), target, JarvisState.level.value, calm)
                last = now
                if (moved) frame.longValue = now
            }
            // Au repos, la sphère tourne lentement : une trentaine d'images par seconde suffisent, trois fois moins que ce que l'écran demande.
            if (target.slow && JarvisState.level.value < 0.01f) delay(RESTING_MS)
        }
    }
    Box(
        modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = "Orbe de Jarvis" }
            .drawWithCache {
                val glow = Glow(accent)
                onDrawBehind { frame.longValue; with(sphere) { draw(accent, glow) } }
            },
    )
}

/** Lumières de l'orbe : elles s'éteignent en douceur, sans bord visible. */
internal class Glow(accent: Color) {
    val halo = Brush.radialGradient(0f to accent.copy(alpha = 0.46f), 0.45f to accent.copy(alpha = 0.17f), 0.75f to accent.copy(alpha = 0.05f), 1f to Color.Transparent)
    val core = Brush.radialGradient(0f to lerp(accent, Color.White, 0.85f), 0.16f to lerp(accent, Color.White, 0.35f).copy(alpha = 0.80f), 0.42f to accent.copy(alpha = 0.30f), 1f to Color.Transparent)
}

/** Les points de la sphère et leur mouvement. Rien n'est recréé d'une image à l'autre. */
internal class Sphere(start: Look) {
    private var time = 4f
    private var bulk = start.size
    private var spin = start.spin
    private var light = start.light
    private var rings = start.rings
    private var turn = 0.6f
    private var ringTurn = 24f
    private var level = 0f

    /** Le volume des derniers instants : il part du haut et descend de chaque côté. */
    private val past = FloatArray(BARS / 2 + 1)
    private var sinceShift = 0f

    private val screen = Array(LAYERS) { FloatArray(POINTS * 2) }
    private val counts = IntArray(LAYERS)
    private val lines = FloatArray(maxOf(BARS, TICKS) * 4)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    /** Renvoie faux si rien n'a bougé : inutile alors de redessiner. */
    fun step(dt: Float, target: Look, voice: Float, calm: Boolean): Boolean {
        val ease = 1 - exp(-dt * 3.5f)
        bulk += (target.size - bulk) * ease
        spin += (target.spin - spin) * ease
        light += (target.light - light) * ease
        rings += (target.rings - rings) * ease
        level += (voice - level) * (1 - exp(-dt * if (voice > level) 26f else 9f))
        sinceShift += dt
        while (sinceShift > SHIFT_S) { sinceShift -= SHIFT_S; for (i in past.size - 1 downTo 1) past[i] = past[i - 1] * 0.985f; past[0] = level }
        if (calm) return voice > 0.01f || level > 0.01f || past.any { it > 0.01f } || abs(target.size - bulk) + abs(target.light - light) > 0.004f
        time += dt
        turn += dt * spin
        ringTurn += dt * rings * 40
        return true
    }

    fun DrawScope.draw(accent: Color, glow: Glow) {
        val full = size.minDimension / 2
        scale(0.86f + 0.14f * level) { drawCircle(glow.halo, full, alpha = light) }
        rings(accent, full)
        val radius = full * 0.55f * bulk * (1 + 0.10f * level + 0.012f * sin(time * 1.6f))
        project(radius, center)
        scale(radius / full * (0.62f + 0.55f * level)) { drawCircle(glow.core, full, alpha = (0.42f + 0.5f * level) * light) }
        drawIntoCanvas { points(it.nativeCanvas, accent, density) }
    }

    private fun DrawScope.rings(accent: Color, full: Float) {
        drawIntoCanvas { canvas ->
            // Graduations, comme sur un cadran.
            for (i in 0 until TICKS) {
                val angle = (i * 2 * PI / TICKS).toFloat() + ringTurn * 0.004f
                line(i, center, angle, full * if (i % 6 == 0) 0.925f else 0.95f, full * 0.975f)
            }
            paint.color = accent.copy(alpha = 0.34f * light).toArgb()
            paint.strokeWidth = 1.1f * density
            canvas.nativeCanvas.drawLines(lines, 0, TICKS * 4, paint)
            // La voix, tout autour de la sphère.
            for (i in 0 until BARS) {
                val from = abs(if (i > BARS / 2) i - BARS else i)
                val wave = past[from] * (0.62f + 0.38f * sin(i * 2.399f + time * 5f))
                line(i, center, (i * 2 * PI / BARS - PI / 2).toFloat(), full * 0.655f, full * (0.665f + 0.175f * wave.coerceIn(0f, 1f)))
            }
            paint.color = accent.copy(alpha = (0.30f + 0.65f * level).coerceAtMost(0.95f) * light).toArgb()
            paint.strokeWidth = 2.2f * density
            canvas.nativeCanvas.drawLines(lines, 0, BARS * 4, paint)
        }
        val thin = Stroke(1.2.dp.toPx())
        val thick = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
        fun arc(at: Float, start: Float, sweep: Float, alpha: Float, stroke: Stroke) =
            drawArc(accent.copy(alpha = alpha * light), start, sweep, false, center - Offset(full * at, full * at), Size(full * at * 2, full * at * 2), style = stroke)
        drawCircle(accent.copy(alpha = 0.16f * light), full * 0.88f, style = thin)
        arc(0.88f, ringTurn, 74f, 0.85f, thick)
        arc(0.88f, ringTurn + 180, 38f, 0.55f, thick)
        arc(0.905f, -ringTurn * 0.6f, 120f, 0.30f, thin)
        arc(0.905f, -ringTurn * 0.6f + 190, 60f, 0.30f, thin)
        // Deux orbites inclinées, avec leur électron.
        for (n in 0..1) rotate(if (n == 0) 28f else -34f) {
            scale(1f, 0.30f) { drawCircle(accent.copy(alpha = 0.20f * light), full * 0.70f * bulk, style = thin) }
            val angle = ringTurn * 0.05f * (if (n == 0) 1 else -1) + n * 2.2f
            drawCircle(lerp(accent, Color.White, 0.6f).copy(alpha = light), 2.6.dp.toPx(), center + Offset(cos(angle) * full * 0.70f * bulk, sin(angle) * full * 0.70f * bulk * 0.30f))
        }
    }

    private fun line(i: Int, center: Offset, angle: Float, from: Float, to: Float) {
        val x = cos(angle); val y = sin(angle)
        lines[i * 4] = center.x + x * from; lines[i * 4 + 1] = center.y + y * from; lines[i * 4 + 2] = center.x + x * to; lines[i * 4 + 3] = center.y + y * to
    }

    /** Tourne la sphère, la déforme avec la voix, et range les points du plus loin au plus proche. */
    private fun project(radius: Float, center: Offset) {
        counts.fill(0)
        val cosTurn = cos(turn); val sinTurn = sin(turn)
        val swell = 0.04f + 0.21f * level
        for (i in 0 until POINTS) {
            val x = CLOUD[i * 3]; val y = CLOUD[i * 3 + 1]; val z = CLOUD[i * 3 + 2]
            // Deux vagues qui se déforment l'une l'autre : le mouvement ne se répète jamais vraiment.
            val r = 1 + swell * (0.62f * sin(2.5f * x + time * 1.7f + 1.1f * sin(1.8f * y + time)) + 0.38f * sin(3.6f * y - time * 2.1f + 1.2f * sin(2.2f * z - time * 0.7f)))
            val x1 = (x * cosTurn + z * sinTurn) * r
            val z1 = (z * cosTurn - x * sinTurn) * r
            val y1 = y * r
            val y2 = y1 * COS_TILT - z1 * SIN_TILT
            val z2 = y1 * SIN_TILT + z1 * COS_TILT
            val near = 1 / (1 - 0.22f * z2)
            val layer = ((z2 + 1.15f) / 2.3f * LAYERS).toInt().coerceIn(0, LAYERS - 1)
            val at = counts[layer]++ * 2
            screen[layer][at] = center.x + x1 * radius * near
            screen[layer][at + 1] = center.y + y2 * radius * near
        }
    }

    private fun points(canvas: Canvas, accent: Color, density: Float) {
        for (layer in 0 until LAYERS) {
            val depth = (layer + 0.5f) / LAYERS
            val wide = (1.1f + 1.7f * depth + 0.7f * level) * density
            // Les points les plus proches ont leur propre halo.
            if (depth > 0.5f) {
                paint.color = accent.copy(alpha = (0.08f + 0.14f * level) * light).toArgb()
                paint.strokeWidth = wide * 3.4f
                canvas.drawPoints(screen[layer], 0, counts[layer] * 2, paint)
            }
            paint.color = lerp(accent, Color.White, 0.65f * depth * depth * (0.6f + 0.4f * level)).copy(alpha = ((0.16f + 0.84f * depth * depth) * light).coerceAtMost(1f)).toArgb()
            paint.strokeWidth = wide
            canvas.drawPoints(screen[layer], 0, counts[layer] * 2, paint)
        }
    }

    private companion object {
        const val POINTS = 1_100
        const val LAYERS = 7
        const val BARS = 96
        const val TICKS = 90
        const val SHIFT_S = 0.018f
        val COS_TILT = cos(0.42f)
        val SIN_TILT = sin(0.42f)

        /** Points répartis également sur une sphère (spirale de Fibonacci). */
        val CLOUD = FloatArray(POINTS * 3).also { cloud ->
            val golden = PI * (3 - sqrt(5.0))
            for (i in 0 until POINTS) {
                val y = 1 - 2 * (i + 0.5) / POINTS
                val r = sqrt(1 - y * y)
                cloud[i * 3] = (r * cos(golden * i)).toFloat(); cloud[i * 3 + 1] = y.toFloat(); cloud[i * 3 + 2] = (r * sin(golden * i)).toFloat()
            }
        }
    }
}
