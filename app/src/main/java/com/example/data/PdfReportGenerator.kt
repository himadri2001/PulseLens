package com.example.data

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PdfReportGenerator {

  fun generateSessionReportBytes(session: MeasurementSessionEntity): ByteArray {
    val doc = PdfDocument()
    val pageWidth = 595 // A4 points at 72 dpi
    val pageHeight = 842
    val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create()
    val page = doc.startPage(pageInfo)
    val canvas: Canvas = page.canvas

    val margin = 36f
    val contentW = pageWidth - margin * 2

    val bgPaint = Paint().apply { color = Color.WHITE }
    canvas.drawRect(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat(), bgPaint)

    val titlePaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        textSize = 22f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
      }
    val subPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#475569")
        textSize = 11f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
      }
    val sectionPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        textSize = 14f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
      }
    val cardPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        style = Paint.Style.FILL
      }
    val cardBorderPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        style = Paint.Style.STROKE
        strokeWidth = 1f
      }

    var y = margin + 18f

    // Header
    canvas.drawText("PulseLens Biometric Summary Report", margin, y, titlePaint)
    y += 18f
    val dateStr =
      SimpleDateFormat("MMM d, yyyy • HH:mm:ss", Locale.getDefault()).format(Date(session.timestampMs))
    val modeStr = if (session.captureMode == "CONTACT_FINGERTIP_PPG") "Fingertip PPG" else "Facial rPPG"
    canvas.drawText(
      "Session #${session.id}  |  $dateStr  |  $modeStr  |  Duration: ${session.durationSec}s  |  SQI: ${session.avgSignalQuality}%",
      margin,
      y,
      subPaint,
    )
    y += 16f
    canvas.drawText("Context Tag: ${session.tag}", margin, y, subPaint)
    if (session.notes.isNotBlank()) {
      y += 15f
      val cleanNotes = session.notes.replace('\r', ' ').replace('\n', ' ').trim().take(100)
      canvas.drawText("Notes: $cleanNotes", margin, y, subPaint)
    }

    y += 22f

    // 3 Vital Cards Row
    val cardGap = 10f
    val cardW = (contentW - cardGap * 2) / 3f
    val cardH = 74f
    drawMetricCard(
      canvas,
      RectF(margin, y, margin + cardW, y + cardH),
      "HEART RATE",
      "${String.format(Locale.US, "%.0f", session.avgHeartRateBpm)} BPM",
      "Range ${session.minHeartRateBpm.toInt()}–${session.maxHeartRateBpm.toInt()} BPM",
      Color.parseColor("#E11D48"),
      cardPaint,
      cardBorderPaint,
    )
    drawMetricCard(
      canvas,
      RectF(margin + cardW + cardGap, y, margin + cardW * 2 + cardGap, y + cardH),
      "RESPIRATORY RATE",
      "${String.format(Locale.US, "%.0f", session.avgRespRateBrpm)} BrPM",
      "0.12–0.60 Hz Band",
      Color.parseColor("#0D9488"),
      cardPaint,
      cardBorderPaint,
    )
    drawMetricCard(
      canvas,
      RectF(margin + (cardW + cardGap) * 2, y, margin + contentW, y + cardH),
      "SPO2 ESTIMATE",
      "${String.format(Locale.US, "%.1f", session.avgSpo2Percent)}%",
      session.perfusionIndexPct?.let { "PI ${String.format(Locale.US, "%.2f", it)}% • Quadratic R" }
        ?: "Optical Ratio-of-Ratios",
      Color.parseColor("#0284C7"),
      cardPaint,
      cardBorderPaint,
    )

    y += cardH + 18f

    // Expanded HRV Row
    canvas.drawText("Heart Rate Variability & Recovery", margin, y, sectionPaint)
    y += 10f
    val hrvCardW = (contentW - cardGap * 3) / 4f
    val hrvH = 60f
    drawMetricCard(
      canvas,
      RectF(margin, y, margin + hrvCardW, y + hrvH),
      "RMSSD",
      session.hrvRmssdMs?.let { "${it.toInt()} ms" } ?: "--",
      "Parasympathetic",
      Color.parseColor("#0F172A"),
      cardPaint,
      cardBorderPaint,
    )
    drawMetricCard(
      canvas,
      RectF(margin + (hrvCardW + cardGap), y, margin + hrvCardW * 2 + cardGap, y + hrvH),
      "SDNN",
      session.sdnnMs?.let { "${it.toInt()} ms" } ?: "--",
      "Overall Variability",
      Color.parseColor("#0F172A"),
      cardPaint,
      cardBorderPaint,
    )
    drawMetricCard(
      canvas,
      RectF(margin + (hrvCardW + cardGap) * 2, y, margin + hrvCardW * 3 + cardGap * 2, y + hrvH),
      "pNN50 / LF:HF",
      session.pnn50Pct?.let { "${String.format(Locale.US, "%.1f", it)}%" } ?: "--",
      session.lfHfRatio?.let { "LF/HF ${String.format(Locale.US, "%.2f", it)}" } ?: "Beat Delta >50ms",
      Color.parseColor("#0F172A"),
      cardPaint,
      cardBorderPaint,
    )
    drawMetricCard(
      canvas,
      RectF(margin + (hrvCardW + cardGap) * 3, y, margin + contentW, y + hrvH),
      "READINESS",
      session.readinessScore?.let { "$it / 100" } ?: "--",
      "Recovery Balance",
      Color.parseColor("#059669"),
      cardPaint,
      cardBorderPaint,
    )

    y += hrvH + 22f

    // BVP Waveform Plot
    val bvp = TraceSerializer.decodeFloatList(session.bvpTraceJson)
    canvas.drawText("Blood Volume Pulse (BVP) Trace", margin, y, sectionPaint)
    y += 10f
    val chartRect = RectF(margin, y, margin + contentW, y + 135f)
    drawWaveformBox(canvas, chartRect, bvp, Color.parseColor("#E11D48"), cardPaint, cardBorderPaint)
    y += 155f

    // Respiratory Waveform Plot
    val resp = TraceSerializer.decodeFloatList(session.respTraceJson)
    canvas.drawText("Respiratory Modulation Waveform", margin, y, sectionPaint)
    y += 10f
    val respRect = RectF(margin, y, margin + contentW, y + 120f)
    drawWaveformBox(canvas, respRect, resp, Color.parseColor("#0D9488"), cardPaint, cardBorderPaint)
    y += 145f

    // Disclaimer Footer
    val footerPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = 9.5f
      }
    canvas.drawText(
      "Generated by PulseLens on-device optical photoplethysmography. Informational wellness estimate only — not a medical device.",
      margin,
      pageHeight - 30f,
      footerPaint,
    )

    doc.finishPage(page)
    val out = ByteArrayOutputStream()
    doc.writeTo(out)
    doc.close()
    return out.toByteArray()
  }

  private fun drawMetricCard(
    canvas: Canvas,
    rect: RectF,
    label: String,
    value: String,
    sub: String,
    accentColor: Int,
    bgPaint: Paint,
    borderPaint: Paint,
  ) {
    canvas.drawRoundRect(rect, 8f, 8f, bgPaint)
    canvas.drawRoundRect(rect, 8f, 8f, borderPaint)

    val labelPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = 8.5f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
      }
    val valuePaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        textSize = 15f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
      }
    val subPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#475569")
        textSize = 8.5f
      }
    canvas.drawText(label, rect.left + 10f, rect.top + 18f, labelPaint)
    canvas.drawText(value, rect.left + 10f, rect.top + 40f, valuePaint)
    canvas.drawText(sub, rect.left + 10f, rect.top + 55f, subPaint)
  }

  private fun drawWaveformBox(
    canvas: Canvas,
    rect: RectF,
    samples: List<Float>,
    lineColor: Int,
    bgPaint: Paint,
    borderPaint: Paint,
  ) {
    canvas.drawRoundRect(rect, 8f, 8f, bgPaint)
    canvas.drawRoundRect(rect, 8f, 8f, borderPaint)

    val gridPaint =
      Paint().apply {
        color = Color.parseColor("#E2E8F0")
        strokeWidth = 0.8f
      }
    val midY = rect.centerY()
    canvas.drawLine(rect.left, midY, rect.right, midY, gridPaint)

    if (samples.size < 2) return
    val linePaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lineColor
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
      }
    val path = Path()
    val padX = 8f
    val usableW = rect.width() - padX * 2
    val amp = rect.height() * 0.38f
    val stepX = usableW / (samples.size - 1).coerceAtLeast(1)

    samples.forEachIndexed { i, v ->
      val x = rect.left + padX + i * stepX
      val y = midY - v.coerceIn(-1f, 1f) * amp
      if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    canvas.drawPath(path, linePaint)
  }
}
