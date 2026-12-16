package com.example.rppg

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

data class RppgProcessingOutput(
  val heartRateBpm: Float?,
  val respRateBrpm: Float?,
  val spo2Percent: Float?,
  val hrvMetrics: HrvMetrics?,
  val signalQuality: Int,
  val bvpWaveform: List<Float>,
  val respWaveform: List<Float>,
  val bvpPeakIndices: List<Int>,
  val spectrumBins: List<SpectrumBin>,
  val peakHrHz: Float?,
  val peakRrHz: Float?,
  val lastRatioOfRatios: Float?,
  val perfusionIndexPct: Float,
  val imuCancellationActive: Boolean,
  val activeAlgorithm: String,
  val isCalibrating: Boolean,
)

/**
 * Multi-ROI, motion-resilient rPPG & contact PPG signal processor:
 * 1) Per-ROI spatial SNR fusion (Forehead + Left Cheek + Right Cheek) with POS + CHROM ensemble
 * 2) IMU NLMS Adaptive Noise Cancellation when gyroscope/accelerometer motion is present
 * 3) Zero-phase Butterworth bandpass + harmonic-suppressed FFT + 1D Kalman HR tracker
 * 4) Parabolic sub-frame IBI interpolation (~250 Hz precision) for RMSSD, SDNN, pNN50, LF/HF & Poincare
 * 5) Dual-source Respiratory Rate fusing optical baseline modulation with beat-to-beat RSA
 * 6) Perfusion-Index-gated Quadratic Ratio-of-Ratios SpO2 estimation
 */
class RppgSignalProcessor(
  private val targetFs: Double = 30.0,
  private val maxBufferSeconds: Double = 22.0,
) {
  private data class Sample(
    val tSec: Double,
    val r: Double,
    val g: Double,
    val b: Double,
    val roiQuality: Float,
    val forehead: RoiRgbValues?,
    val leftCheek: RoiRgbValues?,
    val rightCheek: RoiRgbValues?,
    val imuMotion: Double,
  )

  private val samples = ArrayDeque<Sample>(800)
  private val kalmanHr = KalmanHrTracker()

  private var smoothedRr: Double? = null
  private var smoothedSpo2: Double? = null
  private var smoothedRmssd: Double? = null
  private var smoothedSdnn: Double? = null
  private var smoothedPnn50: Double? = null
  private var lastComputeTimestamp: Double = -1.0

  fun reset() {
    samples.clear()
    kalmanHr.reset()
    smoothedRr = null
    smoothedSpo2 = null
    smoothedRmssd = null
    smoothedSdnn = null
    smoothedPnn50 = null
    lastComputeTimestamp = -1.0
  }

  fun addSample(
    timestampSec: Double,
    red: Double,
    green: Double,
    blue: Double,
    roiQuality: Float,
    captureMode: CaptureMode = CaptureMode.FACIAL_RPPG,
    spo2CalibrationOffset: Double = 0.0,
    foreheadRgb: RoiRgbValues? = null,
    leftCheekRgb: RoiRgbValues? = null,
    rightCheekRgb: RoiRgbValues? = null,
    imuMotionEnergy: Double = 0.0,
  ): RppgProcessingOutput? {
    if (!red.isFinite() || !green.isFinite() || !blue.isFinite()) {
      return null
    }
    if (samples.isNotEmpty() && timestampSec <= samples.last().tSec) {
      return null
    }
    if (samples.isNotEmpty() && (timestampSec - samples.last().tSec) > 2.5) {
      samples.clear()
      kalmanHr.reset()
      lastComputeTimestamp = -1.0
    }
    samples.addLast(
      Sample(
        tSec = timestampSec,
        r = red,
        g = green,
        b = blue,
        roiQuality = roiQuality,
        forehead = foreheadRgb,
        leftCheek = leftCheekRgb,
        rightCheek = rightCheekRgb,
        imuMotion = imuMotionEnergy,
      )
    )

    val cutoffTime = timestampSec - maxBufferSeconds
    while (samples.size > 2 && samples.first().tSec < cutoffTime) {
      samples.removeFirst()
    }

    if (lastComputeTimestamp >= 0.0 && (timestampSec - lastComputeTimestamp) < 0.095) {
      return null
    }
    lastComputeTimestamp = timestampSec

    return computeMetrics(captureMode = captureMode, spo2CalibrationOffset = spo2CalibrationOffset)
  }

  fun computeMetrics(
    captureMode: CaptureMode = CaptureMode.FACIAL_RPPG,
    spo2CalibrationOffset: Double = 0.0,
  ): RppgProcessingOutput {
    if (samples.size < 16) {
      return emptyOutput(signalQuality = 0, isCalibrating = true)
    }

    val n = samples.size
    val ts = DoubleArray(n)
    val rArr = DoubleArray(n)
    val gArr = DoubleArray(n)
    val bArr = DoubleArray(n)
    val imuArr = DoubleArray(n)
    var qualitySum = 0.0
    var hasMultiRoi = true

    for (i in 0 until n) {
      val s = samples.elementAt(i)
      ts[i] = s.tSec
      rArr[i] = s.r
      gArr[i] = s.g
      bArr[i] = s.b
      imuArr[i] = s.imuMotion
      qualitySum += s.roiQuality
      if (s.forehead == null && s.leftCheek == null && s.rightCheek == null) {
        hasMultiRoi = false
      }
    }
    val avgRoiQuality = (qualitySum / n).coerceIn(0.0, 1.0)
    val totalSpan = ts[n - 1] - ts[0]

    val uniformR = DspUtils.resampleUniform(ts, rArr, targetFs, windowDurationSec = 20.0)
    val uniformG = DspUtils.resampleUniform(ts, gArr, targetFs, windowDurationSec = 20.0)
    val uniformB = DspUtils.resampleUniform(ts, bArr, targetFs, windowDurationSec = 20.0)
    val uniformImu = DspUtils.resampleUniform(ts, imuArr, targetFs, windowDurationSec = 20.0)

    if (uniformG.size < 45) {
      return emptyOutput(signalQuality = (avgRoiQuality * 20).toInt(), isCalibrating = true)
    }

    val hrLen = minOf(uniformG.size, (15.0 * targetFs).toInt())
    val offsetHr = uniformG.size - hrLen
    val rHr = uniformR.copyOfRange(offsetHr, uniformR.size)
    val gHr = uniformG.copyOfRange(offsetHr, uniformG.size)
    val bHr = uniformB.copyOfRange(offsetHr, uniformB.size)
    val imuHr = uniformImu.copyOfRange(offsetHr, uniformImu.size)

    val winLen = (1.6 * targetFs).toInt().coerceAtLeast(24)

    // 1. BVP Extraction: Multi-ROI SNR Fusion (POS + CHROM) for Facial, or Contact PPG for Fingertip
    var activeAlgLabel: String
    val bvpFiltered: DoubleArray
    if (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG) {
      activeAlgLabel = "Contact PPG"
      val rawPulse = computeContactPpgSignal(rHr, gHr)
      bvpFiltered = DspUtils.butterworthBandpassZeroPhase(DspUtils.detrendLinear(rawPulse), targetFs, 0.70, 3.50)
    } else if (hasMultiRoi && n >= 30) {
      val fused = extractMultiRoiEnsemble(ts, offsetHr, hrLen, winLen)
      if (fused != null) {
        activeAlgLabel = fused.algorithmLabel
        bvpFiltered = fused.filteredBvp
      } else {
        activeAlgLabel = "POS+CHROM"
        val pos = filterBvp(computePosPulseSignal(rHr, gHr, bHr, winLen))
        val chrom = filterBvp(computeChromPulseSignal(rHr, gHr, bHr, winLen))
        bvpFiltered = blendBySpectralSnr(pos, chrom)
      }
    } else {
      activeAlgLabel = "POS+CHROM"
      val pos = filterBvp(computePosPulseSignal(rHr, gHr, bHr, winLen))
      val chrom = filterBvp(computeChromPulseSignal(rHr, gHr, bHr, winLen))
      bvpFiltered = blendBySpectralSnr(pos, chrom)
    }

    // 2. IMU NLMS Adaptive Noise Cancellation if gyro/accel motion is active
    val imuStd = DspUtils.std(imuHr)
    val imuMean = DspUtils.mean(imuHr)
    val imuCancellationActive = (imuStd > 0.06 || imuMean > 0.12) && captureMode == CaptureMode.FACIAL_RPPG
    val bvpClean =
      if (imuCancellationActive) {
        val imuBand = DspUtils.butterworthBandpassZeroPhase(DspUtils.detrendLinear(imuHr), targetFs, 0.70, 3.50)
        val filtered = DspUtils.nlmsAdaptiveFilter(bvpFiltered, imuBand, filterOrder = 6, mu = 0.08)
        filterBvp(filtered)
      } else {
        bvpFiltered
      }

    val displayBvpCount = minOf(bvpClean.size, (6.0 * targetFs).toInt())
    val recentBvp = bvpClean.copyOfRange(bvpClean.size - displayBvpCount, bvpClean.size)
    val normalizedBvp = normalizeForChart(recentBvp)
    val peakIndices = DspUtils.detectSystolicPeaks(recentBvp, targetFs)

    // 3. Respiratory waveform (baseline reflectance modulation)
    val respSource = if (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG) uniformR else uniformG
    val respDetrended = DspUtils.detrendLinear(respSource)
    val respFiltered = DspUtils.butterworthBandpassZeroPhase(respDetrended, targetFs, lowCutHz = 0.12, highCutHz = 0.60)
    val displayRespCount = minOf(respFiltered.size, (10.0 * targetFs).toInt())
    val recentResp = respFiltered.copyOfRange(respFiltered.size - displayRespCount, respFiltered.size)
    val normalizedResp = normalizeForChart(recentResp)

    if (totalSpan < 4.0) {
      return RppgProcessingOutput(
        heartRateBpm = null,
        respRateBrpm = null,
        spo2Percent = null,
        hrvMetrics = null,
        signalQuality = (avgRoiQuality * 40).toInt().coerceIn(5, 95),
        bvpWaveform = normalizedBvp,
        respWaveform = normalizedResp,
        bvpPeakIndices = peakIndices,
        spectrumBins = emptyList(),
        peakHrHz = null,
        peakRrHz = null,
        lastRatioOfRatios = null,
        perfusionIndexPct = 0f,
        imuCancellationActive = imuCancellationActive,
        activeAlgorithm = activeAlgLabel,
        isCalibrating = true,
      )
    }

    // 4. Harmonic-Suppressed FFT + Kalman Heart Rate Tracking
    val bvpSpectrum = DspUtils.fftMagnitude(bvpClean, 1024)
    val priorHz = kalmanHr.currentEstimate()?.let { it / 60.0 }
    val hrPeak =
      DspUtils.findSpectralPeakWithHarmonicCheck(
        magnitudes = bvpSpectrum,
        fs = targetFs,
        fftSize = 1024,
        minHz = 0.72,
        maxHz = 3.20,
        priorFreqHz = priorHz,
      )
    val rawHrBpm = (hrPeak.frequencyHz * 60.0).coerceIn(42.0, 195.0)
    val snrScore = (hrPeak.snrRatio / (hrPeak.snrRatio + 1.35)).coerceIn(0.0, 1.0)
    val signalQuality = ((0.65 * snrScore + 0.35 * avgRoiQuality) * 100.0).toInt().coerceIn(5, 99)

    val trackedHr = kalmanHr.update(rawHrBpm, snrScore, ts.last())

    // 5. Sub-Frame Parabolic Peak Interpolation HRV + Frequency-Domain LF/HF + RSA
    val subFramePeaks = DspUtils.detectSystolicPeaksSubFrame(bvpClean, targetFs)
    val hrvComputed = computeHrvWithFreqDomain(subFramePeaks.peakTimesSec, trackedHr)
    val hrvMetrics = hrvComputed.metrics
    val rsaRespHz = hrvComputed.rsaRespHz

    // 6. Dual-Source Respiratory Rate (Baseline Modulation + RSA Cross-Check)
    var respSpectrum: DoubleArray? = null
    var peakRrHz: Float? = null
    if (totalSpan >= 6.0) {
      val spec = DspUtils.fftMagnitude(respFiltered, 2048)
      respSpectrum = spec
      val respPeak = DspUtils.findSpectralPeak(spec, targetFs, 2048, minHz = 0.13, maxHz = 0.55)
      val baselineHz = respPeak.frequencyHz
      val fusedRrHz =
        if (rsaRespHz != null && abs(rsaRespHz - baselineHz) < 0.12) {
          0.65 * baselineHz + 0.35 * rsaRespHz
        } else {
          baselineHz
        }
      val rawRrBrpm = (fusedRrHz * 60.0).coerceIn(8.0, 34.0)
      smoothedRr = smoothEstimate(smoothedRr, rawRrBrpm, alpha = 0.22)
      peakRrHz = fusedRrHz.toFloat()
    }

    val spectrumBins = buildCombinedSpectrumBins(bvpSpectrum, respSpectrum)

    // 7. Perfusion-Index-Gated Quadratic SpO2 Estimation
    val dcRed = DspUtils.mean(rHr).coerceAtLeast(1.0)
    val refChannel = if (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG) gHr else bHr
    val dcRef = DspUtils.mean(refChannel).coerceAtLeast(1.0)

    val acRedSignal = DspUtils.butterworthBandpassZeroPhase(DspUtils.detrendLinear(rHr), targetFs, 0.70, 3.50)
    val acRefSignal = DspUtils.butterworthBandpassZeroPhase(DspUtils.detrendLinear(refChannel), targetFs, 0.70, 3.50)
    val acRed = DspUtils.std(acRedSignal, 0.0)
    val acRef = DspUtils.std(acRefSignal, 0.0)
    val perfusionIndexPct = ((acRed / dcRed) * 100.0).toFloat().coerceIn(0f, 15f)

    var lastR: Float? = null
    val perfusionThreshold = if (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG) 0.04f else 0.02f
    if (acRef > 1e-4 && acRed > 1e-4 && perfusionIndexPct >= perfusionThreshold && snrScore > 0.16) {
      val ratioOfRatios = ((acRed / dcRed) / (acRef / dcRef)).coerceIn(0.25, 2.2)
      lastR = ratioOfRatios.toFloat()
      val baseSpo2 =
        if (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG) {
          101.4 - 3.3 * ratioOfRatios - 0.45 * ratioOfRatios * ratioOfRatios + spo2CalibrationOffset
        } else {
          101.1 - 3.7 * ratioOfRatios - 0.50 * ratioOfRatios * ratioOfRatios + spo2CalibrationOffset
        }
      val rawSpo2 = baseSpo2.coerceIn(85.0, 99.9)
      smoothedSpo2 = smoothEstimate(smoothedSpo2, rawSpo2, alpha = 0.18)
    }

    return RppgProcessingOutput(
      heartRateBpm = trackedHr.toFloat(),
      respRateBrpm = smoothedRr?.toFloat(),
      spo2Percent = smoothedSpo2?.toFloat(),
      hrvMetrics = hrvMetrics,
      signalQuality = signalQuality,
      bvpWaveform = normalizedBvp,
      respWaveform = normalizedResp,
      bvpPeakIndices = peakIndices,
      spectrumBins = spectrumBins,
      peakHrHz = hrPeak.frequencyHz.toFloat(),
      peakRrHz = peakRrHz,
      lastRatioOfRatios = lastR,
      perfusionIndexPct = perfusionIndexPct,
      imuCancellationActive = imuCancellationActive,
      activeAlgorithm = activeAlgLabel,
      isCalibrating = false,
    )
  }

  private data class MultiRoiResult(
    val filteredBvp: DoubleArray,
    val algorithmLabel: String,
  )

  private fun extractMultiRoiEnsemble(
    ts: DoubleArray,
    offsetHr: Int,
    hrLen: Int,
    winLen: Int,
  ): MultiRoiResult? {
    fun buildRoiPulse(selector: (Sample) -> RoiRgbValues?): Pair<DoubleArray, Double>? {
      val rList = DoubleArray(ts.size)
      val gList = DoubleArray(ts.size)
      val bList = DoubleArray(ts.size)
      var validCount = 0
      var skinSum = 0.0
      for (i in ts.indices) {
        val s = samples.elementAt(i)
        val roi = selector(s)
        if (roi != null) {
          rList[i] = roi.red
          gList[i] = roi.green
          bList[i] = roi.blue
          skinSum += roi.skinRatio
          validCount++
        } else {
          rList[i] = s.r
          gList[i] = s.g
          bList[i] = s.b
        }
      }
      if (validCount < ts.size / 3) return null
      val uR = DspUtils.resampleUniform(ts, rList, targetFs, 20.0)
      val uG = DspUtils.resampleUniform(ts, gList, targetFs, 20.0)
      val uB = DspUtils.resampleUniform(ts, bList, targetFs, 20.0)
      if (uG.size < offsetHr + hrLen) return null
      val rSlice = uR.copyOfRange(offsetHr, offsetHr + hrLen)
      val gSlice = uG.copyOfRange(offsetHr, offsetHr + hrLen)
      val bSlice = uB.copyOfRange(offsetHr, offsetHr + hrLen)

      val pos = filterBvp(computePosPulseSignal(rSlice, gSlice, bSlice, winLen))
      val chrom = filterBvp(computeChromPulseSignal(rSlice, gSlice, bSlice, winLen))
      val blended = blendBySpectralSnr(pos, chrom)
      val snr = estimateCardiacSnr(blended)
      val avgSkin = (skinSum / validCount).coerceIn(0.20, 1.0)
      val weight = snr * avgSkin * avgSkin
      return Pair(blended, weight)
    }

    val foreheadRes = buildRoiPulse { it.forehead }?.let { it.first to (it.second * 1.45) }
    val leftRes = buildRoiPulse { it.leftCheek }
    val rightRes = buildRoiPulse { it.rightCheek }
    val regions = listOfNotNull(foreheadRes, leftRes, rightRes)
    if (regions.isEmpty()) return null

    // Reference ROI is the highest-weighted region so all other ROIs align in phase
    val refNorm = normalizeUnitVar(regions.maxByOrNull { it.second }!!.first)
    var weightSum = 0.0
    val fused = DoubleArray(hrLen)
    for ((sig, w) in regions) {
      val normSig = normalizeUnitVar(sig)
      val len = minOf(hrLen, normSig.size, refNorm.size)
      var dot = 0.0
      for (i in 0 until len) dot += normSig[i] * refNorm[i]
      val polarity = if (dot >= 0.0) 1.0 else -1.0
      val safeW = w.coerceAtLeast(0.05)
      weightSum += safeW
      for (i in 0 until len) {
        fused[i] += polarity * normSig[i] * safeW
      }
    }
    if (weightSum > 1e-6) {
      for (i in fused.indices) fused[i] /= weightSum
    }
    return MultiRoiResult(
      filteredBvp = fused,
      algorithmLabel = "POS+CHROM (${regions.size}-ROI)",
    )
  }

  private fun filterBvp(raw: DoubleArray): DoubleArray {
    val detrended = DspUtils.detrendLinear(raw)
    return DspUtils.butterworthBandpassZeroPhase(detrended, targetFs, 0.70, 3.50)
  }

  private fun estimateCardiacSnr(bvp: DoubleArray): Double {
    val spec = DspUtils.fftMagnitude(bvp, 512)
    return DspUtils.findSpectralPeak(spec, targetFs, 512, 0.72, 3.20).snrRatio
  }

  private fun blendBySpectralSnr(pos: DoubleArray, chrom: DoubleArray): DoubleArray {
    val snrPos = estimateCardiacSnr(pos).coerceIn(0.05, 12.0)
    val snrChrom = estimateCardiacSnr(chrom).coerceIn(0.05, 12.0)
    val nPos = normalizeUnitVar(pos)
    val nChrom = normalizeUnitVar(chrom)
    val len = minOf(nPos.size, nChrom.size)
    // Align CHROM polarity to POS via cross-correlation sign so pulse components add constructively
    var dot = 0.0
    for (i in 0 until len) dot += nPos[i] * nChrom[i]
    val chromSign = if (dot >= 0.0) 1.0 else -1.0
    val sum = snrPos + snrChrom
    return DoubleArray(len) { i ->
      (nPos[i] * snrPos + chromSign * nChrom[i] * snrChrom) / sum
    }
  }

  private fun normalizeUnitVar(sig: DoubleArray): DoubleArray {
    val s = DspUtils.std(sig)
    if (s < 1e-6) return sig.copyOf()
    val m = DspUtils.mean(sig)
    return DoubleArray(sig.size) { (sig[it] - m) / s }
  }

  private data class HrvComputedBundle(
    val metrics: HrvMetrics?,
    val rsaRespHz: Double?,
  )

  private fun computeHrvWithFreqDomain(
    peakTimesSec: List<Double>,
    currentHrBpm: Double,
  ): HrvComputedBundle {
    if (peakTimesSec.size < 4) return HrvComputedBundle(null, null)
    val rawIbi = DoubleArray(peakTimesSec.size - 1) { i ->
      (peakTimesSec[i + 1] - peakTimesSec[i]) * 1000.0
    }
    val ibiList = rawIbi.filter { it in 340.0..1500.0 }
    if (ibiList.size < 3) return HrvComputedBundle(null, null)

    val meanIbi = ibiList.average()
    var sdnnSqSum = 0.0
    for (ibi in ibiList) {
      val d = ibi - meanIbi
      sdnnSqSum += d * d
    }
    val rawSdnn = sqrt(sdnnSqSum / ibiList.size).coerceIn(5.0, 180.0)

    var diffSqSum = 0.0
    var nn50Count = 0
    var validDiffs = 0
    val poincarePoints = mutableListOf<PoincarePoint>()

    for (i in 0 until ibiList.size - 1) {
      val a = ibiList[i]
      val b = ibiList[i + 1]
      val diff = abs(b - a)
      if (diff < 350.0) {
        diffSqSum += diff * diff
        if (diff > 50.0) nn50Count++
        validDiffs++
        poincarePoints.add(PoincarePoint(a.toFloat(), b.toFloat()))
      }
    }
    if (validDiffs < 2) return HrvComputedBundle(null, null)

    val rawRmssd = sqrt(diffSqSum / validDiffs).coerceIn(8.0, 160.0)
    val rawPnn50 = ((nn50Count.toDouble() / validDiffs) * 100.0).coerceIn(0.0, 100.0)

    smoothedRmssd = smoothEstimate(smoothedRmssd, rawRmssd, alpha = 0.22)
    smoothedSdnn = smoothEstimate(smoothedSdnn, rawSdnn, alpha = 0.22)
    smoothedPnn50 = smoothEstimate(smoothedPnn50, rawPnn50, alpha = 0.22)

    val rmssd = smoothedRmssd ?: rawRmssd
    val sdnn = smoothedSdnn ?: rawSdnn
    val pnn50 = smoothedPnn50 ?: rawPnn50

    val freqHrv = DspUtils.computeFrequencyDomainHrv(ibiList)

    val hrvComponent = ((rmssd - 15.0) / 55.0).coerceIn(0.0, 1.0) * 65.0
    val hrComponent = ((95.0 - currentHrBpm) / 40.0).coerceIn(0.0, 1.0) * 35.0
    val readiness = (hrvComponent + hrComponent).toInt().coerceIn(15, 99)

    val metrics =
      HrvMetrics(
        rmssdMs = rmssd.toFloat(),
        sdnnMs = sdnn.toFloat(),
        pnn50Pct = pnn50.toFloat(),
        meanIbiMs = meanIbi.toFloat(),
        readinessScore = readiness,
        poincarePoints = poincarePoints,
        lfPowerMs2 = freqHrv?.lfPowerMs2,
        hfPowerMs2 = freqHrv?.hfPowerMs2,
        lfHfRatio = freqHrv?.lfHfRatio,
      )
    return HrvComputedBundle(metrics = metrics, rsaRespHz = freqHrv?.rsaRespHz)
  }

  private fun buildCombinedSpectrumBins(
    bvpSpectrum: DoubleArray,
    respSpectrum: DoubleArray?,
  ): List<SpectrumBin> {
    val numBins = 56
    val minHz = 0.10
    val maxHz = 3.40
    val stepHz = (maxHz - minHz) / (numBins - 1)

    val bvpFreqRes = targetFs / 1024.0
    val respFreqRes = targetFs / 2048.0

    var maxBvp = 1e-6
    for (b in (0.65 / bvpFreqRes).toInt().coerceAtLeast(1) until minOf(bvpSpectrum.size, (3.5 / bvpFreqRes).toInt())) {
      if (bvpSpectrum[b] > maxBvp) maxBvp = bvpSpectrum[b]
    }
    var maxResp = 1e-6
    if (respSpectrum != null) {
      for (b in (0.10 / respFreqRes).toInt().coerceAtLeast(1) until minOf(respSpectrum.size, (0.62 / respFreqRes).toInt())) {
        if (respSpectrum[b] > maxResp) maxResp = respSpectrum[b]
      }
    }

    return List(numBins) { i ->
      val f = minHz + i * stepHz
      val mag =
        if (f < 0.65) {
          if (respSpectrum != null) {
            val idx = (f / respFreqRes).toInt().coerceIn(0, respSpectrum.size - 1)
            (respSpectrum[idx] / maxResp).toFloat().coerceIn(0f, 1f) * 0.85f
          } else 0f
        } else {
          val idx = (f / bvpFreqRes).toInt().coerceIn(0, bvpSpectrum.size - 1)
          (bvpSpectrum[idx] / maxBvp).toFloat().coerceIn(0f, 1f)
        }
      SpectrumBin(freqHz = f.toFloat(), magnitude = mag)
    }
  }

  /**
   * CHROM (De Haan & Jeanne, 2013): Chrominance-based rPPG projection robust to specular glare.
   */
  private fun computeChromPulseSignal(
    r: DoubleArray,
    g: DoubleArray,
    b: DoubleArray,
    windowLen: Int,
  ): DoubleArray {
    val n = g.size
    val s = DoubleArray(n)
    if (n < windowLen) {
      val rMean = DspUtils.mean(r).coerceAtLeast(1.0)
      val gMean = DspUtils.mean(g).coerceAtLeast(1.0)
      val bMean = DspUtils.mean(b).coerceAtLeast(1.0)
      val xs = DoubleArray(n)
      val ys = DoubleArray(n)
      for (i in 0 until n) {
        val rn = r[i] / rMean - 1.0
        val gn = g[i] / gMean - 1.0
        val bn = b[i] / bMean - 1.0
        xs[i] = 3.0 * rn - 2.0 * gn
        ys[i] = 1.5 * rn + gn - 1.5 * bn
      }
      val alpha = DspUtils.std(xs) / (DspUtils.std(ys) + 1e-6)
      for (i in 0 until n) s[i] = xs[i] - alpha * ys[i]
      return s
    }

    val weights = DoubleArray(n)
    val xs = DoubleArray(windowLen)
    val ys = DoubleArray(windowLen)
    for (start in 0..(n - windowLen)) {
      var rSum = 0.0
      var gSum = 0.0
      var bSum = 0.0
      for (k in 0 until windowLen) {
        rSum += r[start + k]
        gSum += g[start + k]
        bSum += b[start + k]
      }
      val rMean = (rSum / windowLen).coerceAtLeast(1.0)
      val gMean = (gSum / windowLen).coerceAtLeast(1.0)
      val bMean = (bSum / windowLen).coerceAtLeast(1.0)
      for (k in 0 until windowLen) {
        val rn = r[start + k] / rMean - 1.0
        val gn = g[start + k] / gMean - 1.0
        val bn = b[start + k] / bMean - 1.0
        xs[k] = 3.0 * rn - 2.0 * gn
        ys[k] = 1.5 * rn + gn - 1.5 * bn
      }
      val alpha = DspUtils.std(xs) / (DspUtils.std(ys) + 1e-6)
      for (k in 0 until windowLen) {
        val w = 0.5 * (1.0 - cos(2.0 * PI * k / (windowLen - 1)))
        s[start + k] += (xs[k] - alpha * ys[k]) * w
        weights[start + k] += w
      }
    }
    for (i in 0 until n) if (weights[i] > 1e-6) s[i] /= weights[i]
    return s
  }

  private fun computeContactPpgSignal(r: DoubleArray, g: DoubleArray): DoubleArray {
    val rMean = DspUtils.mean(r).coerceAtLeast(1.0)
    val gMean = DspUtils.mean(g).coerceAtLeast(1.0)
    val useGreen = gMean > 18.0
    return DoubleArray(r.size) { i ->
      if (useGreen) -(g[i] / gMean - 1.0) else -(r[i] / rMean - 1.0)
    }
  }

  private fun computePosPulseSignal(
    r: DoubleArray,
    g: DoubleArray,
    b: DoubleArray,
    windowLen: Int,
  ): DoubleArray {
    val n = g.size
    val h = DoubleArray(n)
    if (n < windowLen) {
      val rMean = DspUtils.mean(r).coerceAtLeast(1.0)
      val gMean = DspUtils.mean(g).coerceAtLeast(1.0)
      val bMean = DspUtils.mean(b).coerceAtLeast(1.0)
      val s1 = DoubleArray(n)
      val s2 = DoubleArray(n)
      for (i in 0 until n) {
        val rn = r[i] / rMean - 1.0
        val gn = g[i] / gMean - 1.0
        val bn = b[i] / bMean - 1.0
        s1[i] = gn - bn
        s2[i] = gn + bn - 2.0 * rn
      }
      val alpha = DspUtils.std(s1) / (DspUtils.std(s2) + 1e-6)
      for (i in 0 until n) h[i] = s1[i] + alpha * s2[i]
      return h
    }

    val weights = DoubleArray(n)
    val s1 = DoubleArray(windowLen)
    val s2 = DoubleArray(windowLen)

    for (start in 0..(n - windowLen)) {
      var rSum = 0.0
      var gSum = 0.0
      var bSum = 0.0
      for (k in 0 until windowLen) {
        rSum += r[start + k]
        gSum += g[start + k]
        bSum += b[start + k]
      }
      val rMean = (rSum / windowLen).coerceAtLeast(1.0)
      val gMean = (gSum / windowLen).coerceAtLeast(1.0)
      val bMean = (bSum / windowLen).coerceAtLeast(1.0)

      for (k in 0 until windowLen) {
        val rn = r[start + k] / rMean - 1.0
        val gn = g[start + k] / gMean - 1.0
        val bn = b[start + k] / bMean - 1.0
        s1[k] = gn - bn
        s2[k] = gn + bn - 2.0 * rn
      }
      val alpha = DspUtils.std(s1) / (DspUtils.std(s2) + 1e-6)
      for (k in 0 until windowLen) {
        val w = 0.5 * (1.0 - cos(2.0 * PI * k / (windowLen - 1)))
        val valPos = s1[k] + alpha * s2[k]
        h[start + k] += (valPos - DspUtils.mean(s1)) * w
        weights[start + k] += w
      }
    }

    for (i in 0 until n) {
      if (weights[i] > 1e-6) h[i] /= weights[i]
    }
    return h
  }

  private fun smoothEstimate(previous: Double?, current: Double, alpha: Double): Double {
    if (previous == null) return current
    val maxDelta = previous * 0.25
    val clamped = current.coerceIn(previous - maxDelta, previous + maxDelta)
    return previous * (1.0 - alpha) + clamped * alpha
  }

  private fun normalizeForChart(values: DoubleArray): List<Float> {
    if (values.isEmpty()) return emptyList()
    var maxAbs = 0.0
    for (v in values) {
      val a = abs(v)
      if (a > maxAbs) maxAbs = a
    }
    val scale = if (maxAbs > 1e-6) maxAbs else 1.0
    return List(values.size) { i -> (values[i] / scale).toFloat().coerceIn(-1f, 1f) }
  }

  private fun emptyOutput(signalQuality: Int, isCalibrating: Boolean) =
    RppgProcessingOutput(
      heartRateBpm = null,
      respRateBrpm = null,
      spo2Percent = null,
      hrvMetrics = null,
      signalQuality = signalQuality,
      bvpWaveform = emptyList(),
      respWaveform = emptyList(),
      bvpPeakIndices = emptyList(),
      spectrumBins = emptyList(),
      peakHrHz = null,
      peakRrHz = null,
      lastRatioOfRatios = null,
      perfusionIndexPct = 0f,
      imuCancellationActive = false,
      activeAlgorithm = "POS+CHROM",
      isCalibrating = isCalibrating,
    )
}
