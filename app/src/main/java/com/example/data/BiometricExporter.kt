package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BiometricExporter {

  private val isoFormatter
    get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)

  private val fileStampFormatter
    get() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

  fun defaultFileName(prefix: String, extension: String, timestampMs: Long = System.currentTimeMillis()): String {
    return "${prefix}_${fileStampFormatter.format(Date(timestampMs))}.$extension"
  }

  fun sessionToCsv(session: MeasurementSessionEntity): String {
    val sb = StringBuilder()
    sb.appendLine("# PulseLens rPPG Biometric Session Export")
    sb.appendLine("session_id,${session.id}")
    sb.appendLine("timestamp_iso,${isoFormatter.format(Date(session.timestampMs))}")
    sb.appendLine("tag,${csvEscape(session.tag)}")
    sb.appendLine("notes,${csvEscape(session.notes)}")
    sb.appendLine("capture_mode,${session.captureMode}")
    sb.appendLine("duration_sec,${session.durationSec}")
    sb.appendLine("avg_heart_rate_bpm,${formatFloat(session.avgHeartRateBpm)}")
    sb.appendLine("min_heart_rate_bpm,${formatFloat(session.minHeartRateBpm)}")
    sb.appendLine("max_heart_rate_bpm,${formatFloat(session.maxHeartRateBpm)}")
    sb.appendLine("avg_resp_rate_brpm,${formatFloat(session.avgRespRateBrpm)}")
    sb.appendLine("avg_spo2_percent,${formatFloat(session.avgSpo2Percent)}")
    sb.appendLine("hrv_rmssd_ms,${session.hrvRmssdMs?.let(::formatFloat) ?: ""}")
    sb.appendLine("hrv_sdnn_ms,${session.sdnnMs?.let(::formatFloat) ?: ""}")
    sb.appendLine("hrv_pnn50_pct,${session.pnn50Pct?.let(::formatFloat) ?: ""}")
    sb.appendLine("hrv_lf_hf_ratio,${session.lfHfRatio?.let(::formatFloat) ?: ""}")
    sb.appendLine("perfusion_index_pct,${session.perfusionIndexPct?.let(::formatFloat) ?: ""}")
    sb.appendLine("readiness_score,${session.readinessScore ?: ""}")
    sb.appendLine("avg_signal_quality_pct,${session.avgSignalQuality}")
    sb.appendLine("camera_facing,${session.cameraFacing}")
    sb.appendLine("roi_mode,${session.roiMode}")
    sb.appendLine()
    sb.appendLine("elapsed_sec,heart_rate_bpm,resp_rate_brpm,spo2_percent")
    val trends = TraceSerializer.decodeTrendPoints(session.trendPointsJson)
    trends.forEach { p ->
      sb.appendLine(
        "${formatFloat(p.elapsedSec)},${formatFloat(p.heartRateBpm)},${formatFloat(p.respRateBrpm)},${formatFloat(p.spo2Percent)}"
      )
    }
    return sb.toString()
  }

  fun sessionsToCsv(sessions: List<MeasurementSessionEntity>): String {
    val sb = StringBuilder()
    sb.appendLine(
      "session_id,timestamp_iso,tag,notes,capture_mode,duration_sec,avg_heart_rate_bpm,min_heart_rate_bpm,max_heart_rate_bpm,avg_resp_rate_brpm,avg_spo2_percent,hrv_rmssd_ms,hrv_sdnn_ms,hrv_pnn50_pct,hrv_lf_hf_ratio,perfusion_index_pct,readiness_score,avg_signal_quality_pct,camera_facing,roi_mode"
    )
    sessions.forEach { s ->
      sb.appendLine(
        listOf(
            s.id.toString(),
            isoFormatter.format(Date(s.timestampMs)),
            csvEscape(s.tag),
            csvEscape(s.notes),
            s.captureMode,
            s.durationSec.toString(),
            formatFloat(s.avgHeartRateBpm),
            formatFloat(s.minHeartRateBpm),
            formatFloat(s.maxHeartRateBpm),
            formatFloat(s.avgRespRateBrpm),
            formatFloat(s.avgSpo2Percent),
            s.hrvRmssdMs?.let(::formatFloat) ?: "",
            s.sdnnMs?.let(::formatFloat) ?: "",
            s.pnn50Pct?.let(::formatFloat) ?: "",
            s.lfHfRatio?.let(::formatFloat) ?: "",
            s.perfusionIndexPct?.let(::formatFloat) ?: "",
            s.readinessScore?.toString() ?: "",
            s.avgSignalQuality.toString(),
            s.cameraFacing,
            s.roiMode,
          )
          .joinToString(",")
      )
    }
    return sb.toString()
  }

  fun sessionToJson(session: MeasurementSessionEntity): String {
    return buildSessionJson(session, indent = "  ")
  }

  fun sessionsToJson(sessions: List<MeasurementSessionEntity>): String {
    val sb = StringBuilder()
    sb.appendLine("{")
    sb.appendLine("  \"exportedAt\": \"${jsonEscape(isoFormatter.format(Date()))}\",")
    sb.appendLine("  \"app\": \"PulseLens rPPG\",")
    sb.appendLine("  \"sessionCount\": ${sessions.size},")
    sb.appendLine("  \"sessions\": [")
    sessions.forEachIndexed { idx, s ->
      val obj = buildSessionJson(s, indent = "      ").prependIndent("    ")
      sb.append(obj)
      if (idx < sessions.lastIndex) sb.append(",")
      sb.appendLine()
    }
    sb.appendLine("  ]")
    sb.append("}")
    return sb.toString()
  }

  private fun buildSessionJson(session: MeasurementSessionEntity, indent: String): String {
    fun safeArray(raw: String): String {
      val t = raw.trim()
      return if (t.startsWith("[") && t.endsWith("]")) t else "[]"
    }
    val lines = buildList {
      add("$indent\"sessionId\": ${session.id}")
      add("$indent\"timestampMs\": ${session.timestampMs}")
      add("$indent\"timestampIso\": \"${jsonEscape(isoFormatter.format(Date(session.timestampMs)))}\"")
      add("$indent\"tag\": \"${jsonEscape(session.tag)}\"")
      add("$indent\"notes\": \"${jsonEscape(session.notes)}\"")
      add("$indent\"captureMode\": \"${jsonEscape(session.captureMode)}\"")
      add("$indent\"durationSec\": ${session.durationSec}")
      add("$indent\"avgHeartRateBpm\": ${formatFloat(session.avgHeartRateBpm)}")
      add("$indent\"minHeartRateBpm\": ${formatFloat(session.minHeartRateBpm)}")
      add("$indent\"maxHeartRateBpm\": ${formatFloat(session.maxHeartRateBpm)}")
      add("$indent\"avgRespRateBrpm\": ${formatFloat(session.avgRespRateBrpm)}")
      add("$indent\"avgSpo2Percent\": ${formatFloat(session.avgSpo2Percent)}")
      session.hrvRmssdMs?.let { add("$indent\"hrvRmssdMs\": ${formatFloat(it)}") }
      session.sdnnMs?.let { add("$indent\"hrvSdnnMs\": ${formatFloat(it)}") }
      session.pnn50Pct?.let { add("$indent\"hrvPnn50Pct\": ${formatFloat(it)}") }
      session.lfHfRatio?.let { add("$indent\"hrvLfHfRatio\": ${formatFloat(it)}") }
      session.perfusionIndexPct?.let { add("$indent\"perfusionIndexPct\": ${formatFloat(it)}") }
      session.readinessScore?.let { add("$indent\"readinessScore\": $it") }
      add("$indent\"avgSignalQualityPct\": ${session.avgSignalQuality}")
      add("$indent\"cameraFacing\": \"${jsonEscape(session.cameraFacing)}\"")
      add("$indent\"roiMode\": \"${jsonEscape(session.roiMode)}\"")
      add("$indent\"syncedToHealthConnect\": ${session.syncedToHealthConnect}")
      add("$indent\"trendPoints\": ${safeArray(session.trendPointsJson)}")
      add("$indent\"bvpWaveform\": ${safeArray(session.bvpTraceJson)}")
      add("$indent\"respWaveform\": ${safeArray(session.respTraceJson)}")
      add("$indent\"poincarePairs\": ${safeArray(session.ibiPairsJson)}")
    }
    return "{\n" + lines.joinToString(",\n") + "\n}"
  }

  private fun jsonEscape(raw: String): String {
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
      when (ch) {
        '\\' -> sb.append("\\\\")
        '"' -> sb.append("\\\"")
        '\n' -> sb.append("\\n")
        '\r' -> sb.append("\\r")
        '\t' -> sb.append("\\t")
        else -> sb.append(ch)
      }
    }
    return sb.toString()
  }

  fun shareExportFile(
    context: Context,
    fileName: String,
    mimeType: String,
    content: String,
  ): Result<Unit> = shareExportBytes(context, fileName, mimeType, content.toByteArray(Charsets.UTF_8))

  fun shareExportBytes(
    context: Context,
    fileName: String,
    mimeType: String,
    bytes: ByteArray,
  ): Result<Unit> = runCatching {
    val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
    val outFile = File(exportDir, fileName)
    outFile.writeBytes(bytes)

    val uri =
      FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        outFile,
      )
    val shareIntent =
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "PulseLens Biometric Export: $fileName")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    val chooser = Intent.createChooser(shareIntent, "Export Biometric Report").apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
  }

  fun writeToUri(context: Context, uri: Uri, content: String): Result<Unit> =
    writeBytesToUri(context, uri, content.toByteArray(Charsets.UTF_8))

  fun writeBytesToUri(context: Context, uri: Uri, bytes: ByteArray): Result<Unit> = runCatching {
    context.contentResolver.openOutputStream(uri)?.use { stream ->
      stream.write(bytes)
      stream.flush()
    } ?: error("Unable to open output stream")
  }

  private fun csvEscape(raw: String): String {
    val clean = raw.replace("\"", "\"\"").replace("\r", " ").replace("\n", " ")
    return if (clean.contains(",") || clean.contains("\"")) "\"$clean\"" else clean
  }

  private fun formatFloat(value: Float): String =
    if (value.isFinite()) String.format(Locale.US, "%.2f", value) else "0.00"
}
