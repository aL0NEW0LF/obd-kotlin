package io.github.al0new0lf.carscanner.ui.gauge

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.LiveReading
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** The dial covers 240°, open at the bottom (Compose angles: 0° = 3 o'clock, clockwise). */
private const val START_ANGLE = 150f
private const val SWEEP_ANGLE = 240f

private val TRACK_WIDTH = 8.dp
private val MAJOR_TICK = 8.dp
private val MINOR_TICK = 4.dp
private val TICK_GAP = 4.dp
private val MARKER_RADIUS = 6.dp
private val MARKER_RING = 2.dp

/**
 * Round gauge card: 240° dial with ticks, the value as a filled arc, and the number in the middle.
 * The arc animates between polls so it moves smoothly even at ~1 refresh per second.
 */
@Composable
fun RoundGaugeCard(
    label: String,
    spec: GaugeSpec,
    reading: LiveReading?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val value = reading?.takeIf { it.available }?.value?.replace(',', '.')?.toFloatOrNull()
    val shownValue = when {
        reading == null -> "…"
        value == null -> "—"
        else -> reading.value
    }
    val description = stringResource(R.string.live_gauge_description, label, shownValue, spec.unit)

    Card(
        onClick = onClick,
        modifier = modifier.clearAndSetSemantics {
            contentDescription = description
        },
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .padding(12.dp),
        ) {
            GaugeDial(spec = spec, value = value, ringColor = containerColor, modifier = Modifier.fillMaxSize())
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    shownValue,
                    style = MaterialTheme.typography.headlineMedium,
                    color = if (value == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    spec.unit,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun GaugeDial(spec: GaugeSpec, value: Float?, ringColor: Color, modifier: Modifier = Modifier) {
    val fraction by animateFloatAsState(
        targetValue = value?.let(spec::fraction) ?: 0f,
        animationSpec = tween(durationMillis = 400, easing = LinearOutSlowInEasing),
        label = "gauge",
    )
    val ticks = remember(spec) { spec.ticks() }
    val textMeasurer = rememberTextMeasurer()

    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val tickColor = MaterialTheme.colorScheme.outline
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val valueColor = MaterialTheme.colorScheme.primary
    val redColor = MaterialTheme.colorScheme.error
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = labelColor)
    val hintStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.outline)

    Canvas(modifier) {
        val track = TRACK_WIDTH.toPx()
        val radius = min(size.width, size.height) / 2f - track / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val arcTopLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2, radius * 2)

        fun arc(color: Color, fromFraction: Float, toFraction: Float, cap: StrokeCap) {
            drawArc(
                color = color,
                startAngle = START_ANGLE + SWEEP_ANGLE * fromFraction,
                sweepAngle = SWEEP_ANGLE * (toFraction - fromFraction),
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = track, cap = cap),
            )
        }

        // Track, then the red zone on top of it (butt cap on the inner end so it starts exactly at redFrom).
        arc(trackColor, 0f, 1f, StrokeCap.Round)
        spec.redFrom?.let { arc(redColor.copy(alpha = 0.45f), spec.fraction(it), 1f, StrokeCap.Butt) }

        // Ticks and labels inside the track.
        val tickOuter = radius - track / 2f - TICK_GAP.toPx()
        for (tick in ticks) {
            val angle = Math.toRadians((START_ANGLE + SWEEP_ANGLE * tick.fraction).toDouble())
            val dir = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            val length = if (tick.label != null) MAJOR_TICK.toPx() else MINOR_TICK.toPx()
            drawLine(
                color = tickColor,
                start = center + dir * tickOuter,
                end = center + dir * (tickOuter - length),
                strokeWidth = 1.dp.toPx(),
            )
            if (tick.label != null) {
                val layout = textMeasurer.measure(tick.label, labelStyle)
                val labelRadius = tickOuter - MAJOR_TICK.toPx() - 2.dp.toPx() -
                    maxOf(layout.size.width, layout.size.height) / 2f
                val c = center + dir * labelRadius
                drawText(layout, topLeft = Offset(c.x - layout.size.width / 2f, c.y - layout.size.height / 2f))
            }
        }

        // Scale hint in the open bottom of the dial, between the "0" and max labels.
        spec.scaleHint?.let { hint ->
            val layout = textMeasurer.measure(hint, hintStyle)
            drawText(
                layout,
                topLeft = Offset(center.x - layout.size.width / 2f, center.y + radius * 0.62f - layout.size.height / 2f),
            )
        }

        // Value arc + end marker (accent dot with a ring in the card colour, like the charts).
        if (value != null) {
            val color = if (spec.isInRedZone(value)) redColor else valueColor
            if (fraction > 0f) arc(color, 0f, fraction, StrokeCap.Round)
            drawMarker(center, radius, fraction, color, ringColor)
        }
    }
}

private fun DrawScope.drawMarker(center: Offset, radius: Float, fraction: Float, color: Color, ringColor: Color) {
    val angle = Math.toRadians((START_ANGLE + SWEEP_ANGLE * fraction).toDouble())
    val p = center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
    drawCircle(ringColor, radius = MARKER_RADIUS.toPx() + MARKER_RING.toPx(), center = p)
    drawCircle(color, radius = MARKER_RADIUS.toPx(), center = p)
}
