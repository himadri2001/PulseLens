package com.example.rppg

data class NormalizedRect(
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
)

data class RoiRgbValues(
  val red: Double,
  val green: Double,
  val blue: Double,
  val skinRatio: Float,
)

enum class CaptureMode {
  FACIAL_RPPG,
  CONTACT_FINGERTIP_PPG,
}

enum class RoiDetectionState {
  FACE_LOCKED,
  CENTER_ROI,
  SEARCHING,
  FINGERTIP_LOCKED,
  FINGERTIP_WAITING,
}

enum class RoiTrackingMode {
  AUTO_FACE,
  CENTER_GUIDE,
}

enum class OpticalDiagnostic(val message: String, val isWarning: Boolean) {
  OPTIMAL("Optical signal optimal", false),
  TOO_DARK("Lighting too dim — move to brighter even light", true),
  OVEREXPOSED("Overexposed — avoid direct glare on skin", true),
  HIGH_MOTION("Motion detected — hold steady for cleaner trace", true),
  COVER_LENS("Cover rear camera lens & flash gently with fingertip", true),
}

enum class SessionTag(val label: String) {
  RESTING("Resting"),
  MORNING("Morning Baseline"),
  WORKOUT("Post-Workout"),
  BREATHING("Paced Breathing"),
  STRESSED("Stressed"),
  GENERAL("General"),
}

data class VitalTrendPoint(
  val elapsedSec: Float,
  val heartRateBpm: Float,
  val respRateBrpm: Float,
  val spo2Percent: Float,
)

data class SpectrumBin(
  val freqHz: Float,
  val magnitude: Float,
)

data class PoincarePoint(
  val ibiN: Float,
  val ibiNext: Float,
)

data class HrvMetrics(
  val rmssdMs: Float,
  val sdnnMs: Float,
  val pnn50Pct: Float,
  val meanIbiMs: Float,
  val readinessScore: Int,
  val poincarePoints: List<PoincarePoint>,
  val lfPowerMs2: Float? = null,
  val hfPowerMs2: Float? = null,
  val lfHfRatio: Float? = null,
)

data class RppgLiveSnapshot(
  val heartRateBpm: Float? = null,
  val respRateBrpm: Float? = null,
  val spo2Percent: Float? = null,
  val hrvMetrics: HrvMetrics? = null,
  val signalQuality: Int = 0,
  val fps: Float = 0f,
  val captureMode: CaptureMode = CaptureMode.FACIAL_RPPG,
  val roiState: RoiDetectionState = RoiDetectionState.SEARCHING,
  val diagnostic: OpticalDiagnostic = OpticalDiagnostic.OPTIMAL,
  val foreheadRoi: NormalizedRect? = null,
  val leftCheekRoi: NormalizedRect? = null,
  val rightCheekRoi: NormalizedRect? = null,
  val bvpWaveform: List<Float> = emptyList(),
  val respWaveform: List<Float> = emptyList(),
  val bvpPeakIndices: List<Int> = emptyList(),
  val spectrumBins: List<SpectrumBin> = emptyList(),
  val peakHrHz: Float? = null,
  val peakRrHz: Float? = null,
  val trendPoints: List<VitalTrendPoint> = emptyList(),
  val elapsedSec: Float = 0f,
  val isCalibrating: Boolean = true,
  val isAeAwbLocked: Boolean = false,
  val faceMeshActive: Boolean = false,
  val imuCancellationActive: Boolean = false,
  val perfusionIndexPct: Float = 0f,
  val activeAlgorithm: String = "POS+CHROM",
  val lastRatioOfRatios: Float? = null,
  val meanLuma: Float = 0f,
  val motionDelta: Float = 0f,
  val rawRedMean: Float = 0f,
  val rawGreenMean: Float = 0f,
  val rawBlueMean: Float = 0f,
)
