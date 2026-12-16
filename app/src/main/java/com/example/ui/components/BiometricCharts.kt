package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.data.MeasurementSessionEntity
import com.example.rppg.PoincarePoint
import com.example.rppg.SpectrumBin
import com.example.rppg.VitalTrendPoint
import com.example.ui.theme.LocalBiometricPalette
import java.util.Locale

@Composable
fun RealtimeWaveformChart(
  title: String,
  subtitle: String,
  samples: List<Float>,
  accentColor: Color,
  peakIndices: List<Int> = emptyList(),
  isActive: Boolean = false,
  emptyHint: String = "Start scan to stream waveform",
  modifier: Modifier = Modifier,
) {
  val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
  val zeroLineColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
  val pulseTransition = rememberInfiniteTransition(label = "waveform_pulse")
  val glowAlpha by
    pulseTransition.animateFloat(
      initialValue = 0.35f,
      targetValue = 0.9f,
      animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
      label = "glow_alpha",
    )

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Surface(
            modifier = Modifier.size(8.dp),
            shape = CircleShape,
            color = if (isActive) accentColor.copy(alpha = glowAlpha) else accentColor.copy(alpha = 0.45f),
          ) {}
          Spacer(modifier = Modifier.width(8.dp))
          Text(text = title, style = MaterialTheme.typography.titleMedium)
        }
        Text(
          text = subtitle,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      Box(modifier = Modifier.fillMaxWidth().height(108.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val w = size.width
          val h = size.height
          val midY = h / 2f

          val rows = 4
          for (r in 1 until rows) {
            val y = (h / rows) * r
            drawLine(
              color = if (r == rows / 2) zeroLineColor else gridColor,
              start = Offset(0f, y),
              end = Offset(w, y),
              strokeWidth = if (r == rows / 2) 1.4f else 1f,
            )
          }
          val cols = 6
          for (c in 1 until cols) {
            val x = (w / cols) * c
            drawLine(color = gridColor, start = Offset(x, 0f), end = Offset(x, h), strokeWidth = 1f)
          }

          if (samples.size < 2) {
            drawLine(
              color = accentColor.copy(alpha = 0.25f),
              start = Offset(0f, midY),
              end = Offset(w, midY),
              strokeWidth = 2.dp.toPx(),
            )
            return@Canvas
          }

          val stepX = w / (samples.size - 1).coerceAtLeast(1)
          val amplitude = h * 0.40f
          val linePath = Path()
          val fillPath = Path()

          fun yAt(idx: Int): Float = midY - samples[idx].coerceIn(-1.1f, 1.1f) * amplitude

          val firstY = yAt(0)
          linePath.moveTo(0f, firstY)
          fillPath.moveTo(0f, h)
          fillPath.lineTo(0f, firstY)

          for (i in 1 until samples.size) {
            val prevX = (i - 1) * stepX
            val prevY = yAt(i - 1)
            val currX = i * stepX
            val currY = yAt(i)
            val ctrlX = (prevX + currX) * 0.5f
            linePath.cubicTo(ctrlX, prevY, ctrlX, currY, currX, currY)
            fillPath.cubicTo(ctrlX, prevY, ctrlX, currY, currX, currY)
          }
          fillPath.lineTo(w, h)
          fillPath.close()

          drawPath(
            path = fillPath,
            brush =
              Brush.verticalGradient(
                colors = listOf(accentColor.copy(alpha = 0.28f), accentColor.copy(alpha = 0.01f)),
                startY = 0f,
                endY = h,
              ),
          )

          drawPath(
            path = linePath,
            color = accentColor,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
          )

          for (pIdx in peakIndices) {
            if (pIdx in samples.indices) {
              val px = pIdx * stepX
              val py = yAt(pIdx)
              drawCircle(color = accentColor.copy(alpha = 0.30f), radius = 5.dp.toPx(), center = Offset(px, py))
              drawCircle(color = accentColor, radius = 2.5.dp.toPx(), center = Offset(px, py))
            }
          }

          if (isActive) {
            val lastX = (samples.size - 1) * stepX
            val lastY = yAt(samples.size - 1)
            drawCircle(
              color = accentColor.copy(alpha = 0.35f * glowAlpha),
              radius = 7.dp.toPx(),
              center = Offset(lastX, lastY),
            )
            drawCircle(color = accentColor, radius = 3.2.dp.toPx(), center = Offset(lastX, lastY))
          }
        }

        if (samples.size < 2) {
          Text(
            text = emptyHint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center),
          )
        }
      }
    }
  }
}

@Composable
fun FftSpectrumChart(
  title: String,
  bins: List<SpectrumBin>,
  peakHrHz: Float?,
  peakRrHz: Float?,
  modifier: Modifier = Modifier,
) {
  val bio = LocalBiometricPalette.current
  val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        val peakSummary =
          buildString {
            peakRrHz?.let { append("RR ${String.format(Locale.US, "%.2f", it)}Hz") }
            if (peakRrHz != null && peakHrHz != null) append(" • ")
            peakHrHz?.let { append("HR ${String.format(Locale.US, "%.2f", it)}Hz") }
          }.ifEmpty { "0.1–3.4 Hz PSD" }
        Text(
          text = peakSummary,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      Box(modifier = Modifier.fillMaxWidth().height(118.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val w = size.width
          val h = size.height
          for (r in 1..3) {
            val y = (h / 4f) * r
            drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1f)
          }
          if (bins.isEmpty()) return@Canvas

          val minHz = bins.first().freqHz
          val maxHz = bins.last().freqHz
          val spanHz = (maxHz - minHz).coerceAtLeast(0.5f)
          val dividerX = (((0.65f - minHz) / spanHz).coerceIn(0f, 1f)) * w

          // Shaded bands: Resp (0.10-0.65 Hz) and Cardiac (0.65-3.40 Hz)
          drawRect(
            color = bio.respMint.copy(alpha = 0.06f),
            topLeft = Offset.Zero,
            size = Size(dividerX, h),
          )
          drawRect(
            color = bio.heartPulse.copy(alpha = 0.05f),
            topLeft = Offset(dividerX, 0f),
            size = Size(w - dividerX, h),
          )

          val barGap = 2.dp.toPx()
          val barW = ((w / bins.size) - barGap).coerceAtLeast(2f)
          bins.forEachIndexed { idx, bin ->
            val x = idx * (w / bins.size)
            val barH = (bin.magnitude.coerceIn(0.02f, 1f)) * (h * 0.88f)
            val color = if (bin.freqHz < 0.65f) bio.respMint else bio.heartPulse
            drawRoundRect(
              color = color.copy(alpha = 0.85f),
              topLeft = Offset(x, h - barH),
              size = Size(barW, barH),
              cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )
          }

          peakHrHz?.let { f ->
            val px = (((f - minHz) / spanHz).coerceIn(0f, 1f)) * w
            drawLine(
              color = bio.heartPulse,
              start = Offset(px, 0f),
              end = Offset(px, h),
              strokeWidth = 1.6.dp.toPx(),
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
            )
          }
          peakRrHz?.let { f ->
            val px = (((f - minHz) / spanHz).coerceIn(0f, 1f)) * w
            drawLine(
              color = bio.respMint,
              start = Offset(px, 0f),
              end = Offset(px, h),
              strokeWidth = 1.6.dp.toPx(),
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
            )
          }
        }

        if (bins.isEmpty()) {
          Text(
            text = "Spectrum renders after 4s calibration…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center),
          )
        }
      }

      Spacer(modifier = Modifier.height(6.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        LegendDotLabel(color = bio.respMint, label = "Resp Band (0.12–0.60 Hz)")
        LegendDotLabel(color = bio.heartPulse, label = "Cardiac Band (0.70–3.20 Hz)")
      }
    }
  }
}

@Composable
fun PoincarePlotChart(
  title: String,
  points: List<PoincarePoint>,
  readinessScore: Int?,
  modifier: Modifier = Modifier,
) {
  val bio = LocalBiometricPalette.current
  val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
  val diagColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Text(
          text = readinessScore?.let { "Readiness $it/100" } ?: "IBI[n] vs IBI[n+1]",
          style = MaterialTheme.typography.labelMedium,
          color = if (readinessScore != null) bio.signalGood else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      Box(modifier = Modifier.fillMaxWidth().height(136.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val w = size.width
          val h = size.height
          for (i in 1..3) {
            drawLine(color = gridColor, start = Offset(0f, h * i / 4f), end = Offset(w, h * i / 4f), strokeWidth = 1f)
            drawLine(color = gridColor, start = Offset(w * i / 4f, 0f), end = Offset(w * i / 4f, h), strokeWidth = 1f)
          }
          // Line of identity (IBI_n == IBI_{n+1})
          drawLine(
            color = diagColor,
            start = Offset(0f, h),
            end = Offset(w, 0f),
            strokeWidth = 1.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
          )

          if (points.isEmpty()) return@Canvas
          val minMs = 400f
          val maxMs = 1300f
          val span = maxMs - minMs

          points.forEach { pt ->
            val nx = ((pt.ibiN - minMs) / span).coerceIn(0.04f, 0.96f)
            val ny = ((pt.ibiNext - minMs) / span).coerceIn(0.04f, 0.96f)
            val cx = nx * w
            val cy = h - ny * h
            drawCircle(color = bio.spo2Cyan.copy(alpha = 0.25f), radius = 6.dp.toPx(), center = Offset(cx, cy))
            drawCircle(color = bio.spo2Cyan, radius = 3.dp.toPx(), center = Offset(cx, cy))
          }
        }

        if (points.isEmpty()) {
          Text(
            text = "Collecting beat-to-beat RR intervals…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center),
          )
        }
      }
    }
  }
}

@Composable
fun GuidedBreathingPacerCard(
  modifier: Modifier = Modifier,
) {
  val bio = LocalBiometricPalette.current
  val transition = rememberInfiniteTransition(label = "breathing_pacer")
  // 10-second cycle (6 BrPM coherence pace): 0..0.4 inhale, 0.4..1.0 exhale
  val phase by
    transition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(tween(10_000, easing = LinearEasing), RepeatMode.Restart),
      label = "breath_phase",
    )

  val isInhale = phase < 0.4f
  val expansion =
    if (isInhale) {
      FastOutSlowInEasing.transform(phase / 0.4f)
    } else {
      1f - FastOutSlowInEasing.transform((phase - 0.4f) / 0.6f)
    }

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, bio.respMint.copy(alpha = 0.45f)),
    tonalElevation = 1.dp,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Box(modifier = Modifier.size(60.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val maxR = size.minDimension / 2f
          val minR = maxR * 0.42f
          val currentR = minR + (maxR - minR) * expansion
          drawCircle(color = bio.respMint.copy(alpha = 0.16f), radius = maxR)
          drawCircle(color = bio.respMint.copy(alpha = 0.35f), radius = currentR)
          drawCircle(color = bio.respMint, radius = currentR * 0.55f)
        }
      }
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = if (isInhale) "Inhale slowly (4s)" else "Exhale gently (6s)",
          style = MaterialTheme.typography.titleMedium,
          color = bio.respMint,
        )
        Text(
          text = "6 BrPM coherence pacer • stabilizes breathing & boosts HRV",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
fun LiveTrendChart(
  title: String,
  trendPoints: List<VitalTrendPoint>,
  modifier: Modifier = Modifier,
) {
  val bio = LocalBiometricPalette.current
  val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
          LegendDotLabel(color = bio.heartPulse, label = "BPM")
          LegendDotLabel(color = bio.spo2Cyan, label = "SpO2")
          LegendDotLabel(color = bio.respMint, label = "RR")
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      Box(modifier = Modifier.fillMaxWidth().height(112.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val w = size.width
          val h = size.height
          for (r in 1..3) {
            val y = (h / 4f) * r
            drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1f)
          }

          if (trendPoints.size < 2) return@Canvas

          val stepX = w / (trendPoints.size - 1).coerceAtLeast(1)

          fun drawNormalizedSeries(values: List<Float>, minVal: Float, maxVal: Float, color: Color) {
            val span = (maxVal - minVal).coerceAtLeast(1f)
            val path = Path()
            values.forEachIndexed { i, v ->
              val norm = ((v - minVal) / span).coerceIn(0.05f, 0.95f)
              val x = i * stepX
              val y = h - norm * h
              if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
              path = path,
              color = color,
              style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
          }

          drawNormalizedSeries(trendPoints.map { it.heartRateBpm }, 45f, 155f, bio.heartPulse)
          drawNormalizedSeries(trendPoints.map { it.spo2Percent }, 88f, 100f, bio.spo2Cyan)
          drawNormalizedSeries(trendPoints.map { it.respRateBrpm }, 6f, 32f, bio.respMint)
        }

        if (trendPoints.size < 2) {
          Text(
            text = "Collecting multi-vital trend samples…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center),
          )
        }
      }
    }
  }
}

@Composable
fun SessionHistoryTrendChart(
  sessions: List<MeasurementSessionEntity>,
  modifier: Modifier = Modifier,
) {
  val bio = LocalBiometricPalette.current
  val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
  val ordered = sessions.take(15).reversed()

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = "Recent Biometric Trend", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          LegendDotLabel(color = bio.heartPulse, label = "BPM")
          LegendDotLabel(color = bio.spo2Cyan, label = "SpO2")
          LegendDotLabel(color = bio.respMint, label = "RR")
        }
      }
      Spacer(modifier = Modifier.height(10.dp))

      Canvas(modifier = Modifier.fillMaxWidth().height(110.dp)) {
        val w = size.width
        val h = size.height
        for (r in 1..3) {
          val y = (h / 4f) * r
          drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1f)
        }
        if (ordered.isEmpty()) return@Canvas

        val stepX = if (ordered.size == 1) w / 2f else w / (ordered.size - 1)

        fun plot(values: List<Float>, minV: Float, maxV: Float, color: Color) {
          val span = (maxV - minV).coerceAtLeast(1f)
          val path = Path()
          values.forEachIndexed { idx, v ->
            val x = if (ordered.size == 1) w / 2f else idx * stepX
            val y = h - (((v - minV) / span).coerceIn(0.08f, 0.92f) * h)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            drawCircle(color = color, radius = 3.5.dp.toPx(), center = Offset(x, y))
          }
          if (ordered.size > 1) {
            drawPath(
              path = path,
              color = color,
              style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
          }
        }

        plot(ordered.map { it.avgHeartRateBpm }, 45f, 150f, bio.heartPulse)
        plot(ordered.map { it.avgSpo2Percent }, 88f, 100f, bio.spo2Cyan)
        plot(ordered.map { it.avgRespRateBrpm }, 6f, 32f, bio.respMint)
      }
    }
  }
}

@Composable
private fun LegendDotLabel(color: Color, label: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Surface(modifier = Modifier.size(7.dp), shape = CircleShape, color = color) {}
    Spacer(modifier = Modifier.width(4.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
