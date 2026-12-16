package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.rppg.PoincarePoint
import com.example.rppg.VitalTrendPoint
import java.util.Locale

@Entity(tableName = "measurement_sessions")
data class MeasurementSessionEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val timestampMs: Long,
  val durationSec: Int,
  val avgHeartRateBpm: Float,
  val minHeartRateBpm: Float,
  val maxHeartRateBpm: Float,
  val avgRespRateBrpm: Float,
  val avgSpo2Percent: Float,
  val hrvRmssdMs: Float?,
  val avgSignalQuality: Int,
  val cameraFacing: String,
  val roiMode: String,
  val bvpTraceJson: String,
  val respTraceJson: String,
  val trendPointsJson: String,
  val tag: String = "Resting",
  val notes: String = "",
  val captureMode: String = "FACIAL_RPPG",
  val sdnnMs: Float? = null,
  val pnn50Pct: Float? = null,
  val readinessScore: Int? = null,
  val ibiPairsJson: String = "[]",
  val syncedToHealthConnect: Boolean = false,
  val lfHfRatio: Float? = null,
  val perfusionIndexPct: Float? = null,
)

object TraceSerializer {
  private fun safeNum(v: Float): String {
    return if (v.isFinite()) String.format(Locale.US, "%.4f", v) else "0.0"
  }

  fun encodeFloatList(values: List<Float>): String {
    if (values.isEmpty()) return "[]"
    return values.joinToString(prefix = "[", postfix = "]", separator = ",") { safeNum(it) }
  }

  fun decodeFloatList(json: String): List<Float> {
    val trimmed = json.trim()
    if (trimmed.length < 2 || !trimmed.startsWith("[") || !trimmed.endsWith("]")) return emptyList()
    val inner = trimmed.substring(1, trimmed.length - 1).trim()
    if (inner.isEmpty()) return emptyList()
    return inner.split(",").mapNotNull { it.trim().toFloatOrNull() }
  }

  fun encodeTrendPoints(points: List<VitalTrendPoint>): String {
    if (points.isEmpty()) return "[]"
    return points.joinToString(prefix = "[", postfix = "]", separator = ",") { p ->
      """{"t":${safeNum(p.elapsedSec)},"hr":${safeNum(p.heartRateBpm)},"rr":${safeNum(p.respRateBrpm)},"spo2":${safeNum(p.spo2Percent)}}"""
    }
  }

  fun decodeTrendPoints(json: String): List<VitalTrendPoint> {
    val objects = extractJsonObjects(json)
    return objects.mapNotNull { fields ->
      val t = fields["t"] ?: return@mapNotNull null
      VitalTrendPoint(
        elapsedSec = t,
        heartRateBpm = fields["hr"] ?: 0f,
        respRateBrpm = fields["rr"] ?: 0f,
        spo2Percent = fields["spo2"] ?: 0f,
      )
    }
  }

  fun encodePoincarePairs(points: List<PoincarePoint>): String {
    if (points.isEmpty()) return "[]"
    return points.joinToString(prefix = "[", postfix = "]", separator = ",") { p ->
      """{"n":${safeNum(p.ibiN)},"n1":${safeNum(p.ibiNext)}}"""
    }
  }

  fun decodePoincarePairs(json: String): List<PoincarePoint> {
    val objects = extractJsonObjects(json)
    return objects.mapNotNull { fields ->
      val n = fields["n"] ?: return@mapNotNull null
      val n1 = fields["n1"] ?: return@mapNotNull null
      PoincarePoint(ibiN = n, ibiNext = n1)
    }
  }

  private fun extractJsonObjects(json: String): List<Map<String, Float>> {
    val objRegex = Regex("""\{([^}]*)\}""")
    val pairRegex = Regex(""""([^"]+)"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""")
    return objRegex
      .findAll(json)
      .map { match ->
        val map = mutableMapOf<String, Float>()
        pairRegex.findAll(match.groupValues[1]).forEach { kv ->
          val k = kv.groupValues[1]
          val v = kv.groupValues[2].toFloatOrNull()
          if (v != null) map[k] = v
        }
        map
      }
      .toList()
  }
}
