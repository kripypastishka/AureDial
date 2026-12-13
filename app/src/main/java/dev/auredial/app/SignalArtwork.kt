package dev.auredial.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@Composable
private fun signalPhase(active: Boolean, durationMillis: Int): State<Float>? {
    if (!active) return null
    return rememberInfiniteTransition(label = "Signal rhythm").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis, easing = LinearEasing)),
        label = "Signal phase",
    )
}

@Composable
internal fun CallSignal(modifier: Modifier, accent: Color, ringing: Boolean) {
    val phase = signalPhase(ringing, 2600)
    Canvas(modifier) {
        val progress = phase?.value ?: 0f
        val radius = size.minDimension / 2f
        repeat(2) { index ->
            val t = (progress + index * 0.5f) % 1f
            drawCircle(accent.copy(alpha = 0.28f * (1f - t)),
                radius * (0.67f + t * 0.31f), style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
internal fun VoiceWave(modifier: Modifier, accent: Color, playing: Boolean) {
    val phase = signalPhase(playing, 1200)
    Canvas(modifier) {
        val progress = phase?.value ?: 0f
        val strokes = 29
        val spacing = size.width / strokes
        repeat(strokes) { index ->
            val t = index.toFloat() / (strokes - 1)
            val envelope = 0.18f + 0.82f * sin(PI.toFloat() * t)
            val variation = abs(sin(index * 0.89f + 0.32f)) * if (playing) 0.67f else 0.40f
            val motion = if (playing) 0.26f * abs(sin(index * 0.54f + progress * (2 * PI).toFloat())) else 0f
            val extent = size.height * envelope * (0.08f + variation + motion) * 0.49f
            val x = (index + 0.5f) * spacing
            drawLine(accent.copy(alpha = 0.46f + 0.44f * envelope),
                Offset(x, size.height / 2f - extent), Offset(x, size.height / 2f + extent),
                strokeWidth = minOf(3.dp.toPx(), spacing * 0.56f), cap = StrokeCap.Round)
        }
    }
}
