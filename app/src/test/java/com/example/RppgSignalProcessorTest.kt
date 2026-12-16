package com.example

import com.example.data.BiometricExporter
import com.example.data.MeasurementSessionEntity
import com.example.data.TraceSerializer
import com.example.rppg.CaptureMode
import com.example.rppg.DspUtils
import com.example.rppg.PoincarePoint
import com.example.rppg.RoiRgbValues
import com.example.rppg.RppgSignalProcessor
import com.example.rppg.VitalTrendPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RppgSignalProcessorTest {

  @Test
  fun `extracts accurate heart rate respiratory rate spo2 spectrum and hrv from facial rppg`() {
    val processor = RppgSignalProcessor(targetFs = 30.0)
    val expectedHrBpm = 72.0 // 1.2 Hz
    val expectedRrBrpm = 15.0 // 0.25 Hz
    val hrFreqHz = expectedHrBpm / 60.0
    val rrFreqHz = expectedRrBrpm / 60.0

    var lastOutput = processor.computeMetrics()
    val fps = 30.0
    val totalFrames = 420 // 14 seconds for rich HRV & FFT resolution

    for (i in 0 until totalFrames) {
      val t = i / fps
      val rsaPhase = 0.08 * sin(2.0 * PI * rrFreqHz * t)
      val cardiacPulse = sin(2.0 * PI * hrFreqHz * t + rsaPhase)
      val respModulation = sin(2.0 * PI * rrFreqHz * t)

      val red = 165.0 + 0.38 * cardiacPulse + 0.15 * respModulation
      val green = 122.0 + 0.95 * cardiacPulse + 1.15 * respModulation
      val blue = 104.0 + 0.45 * cardiacPulse + 0.10 * respModulation

      val out = processor.addSample(t, red, green, blue, roiQuality = 0.9f)
      if (out != null) lastOutput = out
    }

    assertNotNull("Expected heart rate estimate", lastOutput.heartRateBpm)
    assertNotNull("Expected respiratory rate estimate", lastOutput.respRateBrpm)
    assertNotNull("Expected SpO2 estimate", lastOutput.spo2Percent)
    assertFalse("Expected calibrated state", lastOutput.isCalibrating)
    assertTrue("Expected non-empty FFT spectrum bins", lastOutput.spectrumBins.isNotEmpty())
    assertNotNull("Expected HRV metrics", lastOutput.hrvMetrics)

    val hrError = abs(lastOutput.heartRateBpm!! - expectedHrBpm)
    val rrError = abs(lastOutput.respRateBrpm!! - expectedRrBrpm)
    val spo2 = lastOutput.spo2Percent!!
    val hrv = lastOutput.hrvMetrics!!

    assertTrue("Expected HR near $expectedHrBpm BPM, got ${lastOutput.heartRateBpm}", hrError < 4.5)
    assertTrue("Expected RR near $expectedRrBrpm BrPM, got ${lastOutput.respRateBrpm}", rrError < 3.5)
    assertTrue("Expected physiological SpO2 in [92..100], got $spo2", spo2 in 92f..100f)
    assertTrue("Expected positive SDNN, got ${hrv.sdnnMs}", hrv.sdnnMs > 0f)
    assertTrue("Expected positive RMSSD, got ${hrv.rmssdMs}", hrv.rmssdMs > 0f)
    assertTrue("Expected readiness score in 15..99, got ${hrv.readinessScore}", hrv.readinessScore in 15..99)
    assertTrue("Expected Poincare beat pairs", hrv.poincarePoints.isNotEmpty())
    assertNotNull("Expected LF/HF ratio from frequency-domain HRV", hrv.lfHfRatio)
    assertNotNull("Expected LF power", hrv.lfPowerMs2)
    assertNotNull("Expected HF power", hrv.hfPowerMs2)
    assertTrue("Expected positive perfusion index, got ${lastOutput.perfusionIndexPct}", lastOutput.perfusionIndexPct > 0f)
  }

  @Test
  fun `multi-roi snr fusion isolates clean forehead pulse despite noisy cheeks`() {
    val processor = RppgSignalProcessor(targetFs = 30.0)
    val expectedHrBpm = 66.0 // 1.1 Hz
    val hrFreqHz = expectedHrBpm / 60.0
    var lastOutput = processor.computeMetrics()

    for (i in 0 until 360) {
      val t = i / 30.0
      val pulse = sin(2.0 * PI * hrFreqHz * t)
      // Forehead has clean 1.1 Hz pulse; cheeks have strong 2.3 Hz random/motion noise
      val forehead = RoiRgbValues(
        red = 162.0 + 0.40 * pulse,
        green = 124.0 + 1.10 * pulse,
        blue = 104.0 + 0.35 * pulse,
        skinRatio = 0.94f,
      )
      val noisyMotion = 3.5 * sin(2.0 * PI * 2.3 * t)
      val leftCheek = RoiRgbValues(
        red = 158.0 + noisyMotion,
        green = 118.0 + noisyMotion * 0.95,
        blue = 101.0 + noisyMotion * 0.9,
        skinRatio = 0.55f,
      )
      val rightCheek = RoiRgbValues(
        red = 156.0 - noisyMotion,
        green = 119.0 - noisyMotion * 0.95,
        blue = 100.0 - noisyMotion * 0.9,
        skinRatio = 0.55f,
      )
      val avgR = (forehead.red + leftCheek.red + rightCheek.red) / 3.0
      val avgG = (forehead.green + leftCheek.green + rightCheek.green) / 3.0
      val avgB = (forehead.blue + leftCheek.blue + rightCheek.blue) / 3.0

      processor.addSample(
        timestampSec = t,
        red = avgR,
        green = avgG,
        blue = avgB,
        roiQuality = 0.9f,
        foreheadRgb = forehead,
        leftCheekRgb = leftCheek,
        rightCheekRgb = rightCheek,
      )?.let { lastOutput = it }
    }

    assertNotNull(lastOutput.heartRateBpm)
    assertTrue("Expected 3-ROI label, got ${lastOutput.activeAlgorithm}", lastOutput.activeAlgorithm.contains("3-ROI"))
    val hrError = abs(lastOutput.heartRateBpm!! - expectedHrBpm)
    assertTrue("Expected multi-ROI HR near $expectedHrBpm BPM, got ${lastOutput.heartRateBpm}", hrError < 5.5)
  }

  @Test
  fun `imu nlms adaptive cancellation suppresses correlated motion artifact`() {
    val processor = RppgSignalProcessor(targetFs = 30.0)
    val expectedHrBpm = 72.0 // 1.2 Hz
    val hrFreqHz = expectedHrBpm / 60.0
    val motionFreqHz = 2.1 // 126 BPM motion interference
    var lastOutput = processor.computeMetrics()

    for (i in 0 until 420) {
      val t = i / 30.0
      val pulse = sin(2.0 * PI * hrFreqHz * t)
      val motionRef = sin(2.0 * PI * motionFreqHz * t)
      val red = 165.0 + 0.38 * pulse + 0.90 * motionRef
      val green = 122.0 + 0.95 * pulse + 1.15 * motionRef
      val blue = 104.0 + 0.42 * pulse + 0.85 * motionRef

      processor.addSample(
        timestampSec = t,
        red = red,
        green = green,
        blue = blue,
        roiQuality = 0.85f,
        imuMotionEnergy = 1.5 + motionRef,
      )?.let { lastOutput = it }
    }

    assertTrue("Expected IMU cancellation active", lastOutput.imuCancellationActive)
    assertNotNull(lastOutput.heartRateBpm)
    val hrError = abs(lastOutput.heartRateBpm!! - expectedHrBpm)
    assertTrue("Expected HR near $expectedHrBpm after NLMS ANC, got ${lastOutput.heartRateBpm}", hrError < 6.0)
  }

  @Test
  fun `harmonic suppression avoids second harmonic octave jump`() {
    val fs = 30.0
    val fftSize = 1024
    val n = 450
    val f0 = 1.1 // 66 BPM
    val signal = DoubleArray(n) { i ->
      val t = i / fs
      // Strong 2nd harmonic (2.2 Hz = 132 BPM) alongside genuine 1.1 Hz fundamental
      0.85 * sin(2.0 * PI * f0 * t) + 0.95 * sin(2.0 * PI * (2.0 * f0) * t)
    }
    val mag = DspUtils.fftMagnitude(signal, fftSize)
    val peak = DspUtils.findSpectralPeakWithHarmonicCheck(mag, fs, fftSize, minHz = 0.72, maxHz = 3.2, priorFreqHz = 1.08)
    assertTrue("Expected fundamental near 1.1 Hz instead of 2.2 Hz harmonic, got ${peak.frequencyHz}", abs(peak.frequencyHz - f0) < 0.12)
  }

  @Test
  fun `extracts accurate pulse from fingertip contact ppg mode`() {
    val processor = RppgSignalProcessor(targetFs = 30.0)
    val expectedHrBpm = 84.0 // 1.4 Hz
    val hrFreqHz = expectedHrBpm / 60.0
    val rrFreqHz = 18.0 / 60.0

    var lastOutput = processor.computeMetrics(CaptureMode.CONTACT_FINGERTIP_PPG)
    val fps = 30.0
    val totalFrames = 360

    for (i in 0 until totalFrames) {
      val t = i / fps
      val systolicDip = -sin(2.0 * PI * hrFreqHz * t)
      val respMod = sin(2.0 * PI * rrFreqHz * t)

      val red = 215.0 + 1.4 * systolicDip + 0.8 * respMod
      val green = 34.0 + 0.9 * systolicDip
      val blue = 16.0 + 0.25 * systolicDip

      val out =
        processor.addSample(
          timestampSec = t,
          red = red,
          green = green,
          blue = blue,
          roiQuality = 0.95f,
          captureMode = CaptureMode.CONTACT_FINGERTIP_PPG,
        )
      if (out != null) lastOutput = out
    }

    assertNotNull("Expected contact PPG HR estimate", lastOutput.heartRateBpm)
    val hrError = abs(lastOutput.heartRateBpm!! - expectedHrBpm)
    assertTrue("Expected Contact PPG HR near $expectedHrBpm, got ${lastOutput.heartRateBpm}", hrError < 4.5)
  }

  @Test
  fun `spo2 calibration offset shifts estimated spo2 accurately`() {
    val baselineProc = RppgSignalProcessor(targetFs = 30.0)
    val offsetProc = RppgSignalProcessor(targetFs = 30.0)

    var baseOut = baselineProc.computeMetrics()
    var calOut = offsetProc.computeMetrics()

    for (i in 0 until 240) {
      val t = i / 30.0
      val pulse = sin(2.0 * PI * 1.15 * t)
      val red = 170.0 + 0.65 * pulse
      val green = 120.0 + 1.0 * pulse
      val blue = 100.0 + 0.45 * pulse

      baselineProc.addSample(t, red, green, blue, 0.9f, spo2CalibrationOffset = 0.0)?.let { baseOut = it }
      offsetProc.addSample(t, red, green, blue, 0.9f, spo2CalibrationOffset = -2.5)?.let { calOut = it }
    }

    assertNotNull(baseOut.spo2Percent)
    assertNotNull(calOut.spo2Percent)
    val diff = baseOut.spo2Percent!! - calOut.spo2Percent!!
    assertTrue("Expected ~2.5% SpO2 reduction with -2.5 offset, got diff=$diff", abs(diff - 2.5f) < 0.8f)
  }

  @Test
  fun `handles edge cases non-monotonic timestamps and flat signals safely`() {
    val processor = RppgSignalProcessor(targetFs = 30.0)
    val first = processor.addSample(1.0, 120.0, 110.0, 100.0, 0.8f)
    assertNotNull(first)
    assertTrue(first!!.isCalibrating)
    // Non-monotonic / duplicate timestamps should be ignored without crashing
    assertNull(processor.addSample(1.0, 120.0, 110.0, 100.0, 0.8f))
    assertNull(processor.addSample(0.5, 120.0, 110.0, 100.0, 0.8f))

    // Flat signal peak detection & tiny spectral input
    assertTrue(DspUtils.detectSystolicPeaks(DoubleArray(20) { 100.0 }, 30.0).isEmpty())
    val tinyPeak = DspUtils.findSpectralPeak(DoubleArray(2), 30.0, 1024, 0.7, 3.2)
    assertEquals(0.7, tinyPeak.frequencyHz, 0.001)
  }

  @Test
  fun `trace serializer and exporters handle roundtrips escaping and blank strings`() {
    val floats = listOf(0.125f, Float.NaN, -0.75f)
    val encodedFloats = TraceSerializer.encodeFloatList(floats)
    val decodedFloats = TraceSerializer.decodeFloatList(encodedFloats)
    assertEquals(3, decodedFloats.size)
    assertEquals(0.125f, decodedFloats[0], 0.001f)
    assertEquals(0.0f, decodedFloats[1], 0.001f)
    assertEquals(-0.75f, decodedFloats[2], 0.001f)

    val trends = listOf(VitalTrendPoint(1.5f, 70f, 14f, 98.2f))
    val encodedTrends = TraceSerializer.encodeTrendPoints(trends)
    val decodedTrends = TraceSerializer.decodeTrendPoints(encodedTrends)
    assertEquals(1, decodedTrends.size)
    assertEquals(70f, decodedTrends[0].heartRateBpm, 0.01f)

    val pairs = listOf(PoincarePoint(810f, 825f), PoincarePoint(825f, 795f))
    val encodedPairs = TraceSerializer.encodePoincarePairs(pairs)
    val decodedPairs = TraceSerializer.decodePoincarePairs(encodedPairs)
    assertEquals(2, decodedPairs.size)
    assertEquals(810f, decodedPairs[0].ibiN, 0.01f)
    assertEquals(795f, decodedPairs[1].ibiNext, 0.01f)

    assertTrue(TraceSerializer.decodeFloatList("").isEmpty())
    assertTrue(TraceSerializer.decodeTrendPoints("corrupt").isEmpty())
    assertTrue(TraceSerializer.decodePoincarePairs("").isEmpty())

    val session =
      MeasurementSessionEntity(
        id = 7L,
        timestampMs = 1735000000000L,
        durationSec = 30,
        avgHeartRateBpm = 68f,
        minHeartRateBpm = 64f,
        maxHeartRateBpm = 72f,
        avgRespRateBrpm = 14f,
        avgSpo2Percent = 98.4f,
        hrvRmssdMs = 46f,
        avgSignalQuality = 92,
        cameraFacing = "FRONT",
        roiMode = "AUTO_FACE",
        bvpTraceJson = encodedFloats,
        respTraceJson = "",
        trendPointsJson = encodedTrends,
        tag = "Morning Baseline",
        notes = "Calm, \"seated\"\ncheck",
        captureMode = "FACIAL_RPPG",
        sdnnMs = 54f,
        pnn50Pct = 24.5f,
        readinessScore = 84,
        ibiPairsJson = encodedPairs,
        syncedToHealthConnect = true,
        lfHfRatio = 1.35f,
        perfusionIndexPct = 0.82f,
      )

    val csv = BiometricExporter.sessionToCsv(session)
    assertTrue(csv.contains("tag,Morning Baseline"))
    assertTrue(csv.contains("hrv_sdnn_ms,54.00"))
    assertTrue(csv.contains("hrv_lf_hf_ratio,1.35"))
    assertTrue(csv.contains("perfusion_index_pct,0.82"))
    assertTrue(csv.contains("readiness_score,84"))
    assertTrue(csv.contains("1.50,70.00,14.00,98.20"))

    val json = BiometricExporter.sessionToJson(session)
    assertTrue(json.contains("\"sessionId\": 7"))
    assertTrue(json.contains("\"hrvLfHfRatio\": 1.35"))
    assertTrue(json.contains("\"perfusionIndexPct\": 0.82"))
    assertTrue(json.contains("\"respWaveform\": []"))
    assertTrue(json.contains("\"syncedToHealthConnect\": true"))

    val multiJson = BiometricExporter.sessionsToJson(listOf(session))
    assertTrue(multiJson.contains("\"sessionCount\": 1"))
  }
}
