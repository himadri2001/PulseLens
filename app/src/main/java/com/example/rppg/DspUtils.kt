package com.example.rppg

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class SpectralPeakResult(
  val frequencyHz: Double,
  val snrRatio: Double,
  val peakPower: Double,
)

data class SubFramePeaksResult(
  val sampleIndices: List<Int>,
  val peakTimesSec: List<Double>,
)

data class FrequencyHrvResult(
  val lfPowerMs2: Float,
  val hfPowerMs2: Float,
  val lfHfRatio: Float,
  val rsaRespHz: Double?,
)

/**
 * 1D Kalman tracker for physiological Heart Rate continuity, suppressing sudden outlier jumps.
 */
class KalmanHrTracker {
  private var estBpm: Double? = null
  private var velocityBpmPerSec: Double = 0.0
  private var p00: Double = 25.0
  private var p01: Double = 0.0
  private var p11: Double = 4.0
  private var lastTimeSec: Double? = null

  fun reset() {
    estBpm = null
    velocityBpmPerSec = 0.0
    p00 = 25.0
    p01 = 0.0
    p11 = 4.0
    lastTimeSec = null
  }

  fun currentEstimate(): Double? = estBpm

  fun update(measuredBpm: Double, snrScore: Double, timestampSec: Double): Double {
    val prev = estBpm
    val prevT = lastTimeSec
    if (prev == null || prevT == null) {
      estBpm = measuredBpm
      lastTimeSec = timestampSec
      return measuredBpm
    }

    val dt = (timestampSec - prevT).coerceIn(0.05, 2.0)
    lastTimeSec = timestampSec

    // Predict step
    val predBpm = (prev + velocityBpmPerSec * dt).coerceIn(42.0, 195.0)
    val qPos = 1.8 * dt
    val qVel = 0.6 * dt
    val pp00 = p00 + dt * (2.0 * p01 + dt * p11) + qPos
    val pp01 = p01 + dt * p11
    val pp11 = p11 + qVel

    // Innovation gating + SNR-scaled measurement noise
    val innovation = (measuredBpm - predBpm).coerceIn(-18.0, 18.0)
    val gatedMeas = predBpm + innovation
    val rNoise = if (snrScore > 0.45) 4.5 else if (snrScore > 0.25) 14.0 else 36.0

    val s = pp00 + rNoise
    val k0 = pp00 / s
    val k1 = pp01 / s

    val updatedBpm = (predBpm + k0 * (gatedMeas - predBpm)).coerceIn(42.0, 195.0)
    velocityBpmPerSec = ((velocityBpmPerSec + k1 * (gatedMeas - predBpm)) * 0.85).coerceIn(-8.0, 8.0)
    p00 = (1.0 - k0) * pp00
    p01 = (1.0 - k0) * pp01
    p11 = pp11 - k1 * pp01

    estBpm = updatedBpm
    return updatedBpm
  }
}

object DspUtils {

  fun mean(values: DoubleArray): Double {
    if (values.isEmpty()) return 0.0
    var sum = 0.0
    for (v in values) sum += v
    return sum / values.size
  }

  fun std(values: DoubleArray, meanVal: Double = mean(values)): Double {
    if (values.size < 2) return 0.0
    var sumSq = 0.0
    for (v in values) {
      val d = v - meanVal
      sumSq += d * d
    }
    return sqrt(sumSq / values.size)
  }

  fun detrendLinear(signal: DoubleArray): DoubleArray {
    val n = signal.size
    if (n < 3) return signal.copyOf()
    var sumX = 0.0
    var sumY = 0.0
    var sumXY = 0.0
    var sumXX = 0.0
    for (i in 0 until n) {
      val x = i.toDouble()
      val y = signal[i]
      sumX += x
      sumY += y
      sumXY += x * y
      sumXX += x * x
    }
    val denom = n * sumXX - sumX * sumX
    if (abs(denom) < 1e-12) {
      val m = sumY / n
      return DoubleArray(n) { signal[it] - m }
    }
    val slope = (n * sumXY - sumX * sumY) / denom
    val intercept = (sumY - slope * sumX) / n
    return DoubleArray(n) { i -> signal[i] - (slope * i + intercept) }
  }

  /**
   * Resamples unevenly timestamped samples onto a uniform grid ending at timestampsSec.last().
   */
  fun resampleUniform(
    timestampsSec: DoubleArray,
    values: DoubleArray,
    targetFs: Double,
    windowDurationSec: Double,
  ): DoubleArray {
    val count = timestampsSec.size
    if (count < 2) return DoubleArray(0)
    val endTime = timestampsSec[count - 1]
    val startTime = maxOf(timestampsSec[0], endTime - windowDurationSec)
    val span = endTime - startTime
    if (span <= 0.1) return DoubleArray(0)

    val outLen = (span * targetFs).toInt().coerceAtLeast(2)
    val result = DoubleArray(outLen)
    val dt = 1.0 / targetFs
    var srcIdx = 0

    for (i in 0 until outLen) {
      val t = startTime + i * dt
      while (srcIdx < count - 2 && timestampsSec[srcIdx + 1] < t) {
        srcIdx++
      }
      val t0 = timestampsSec[srcIdx]
      val t1 = timestampsSec[srcIdx + 1]
      val alpha = if (t1 > t0) ((t - t0) / (t1 - t0)).coerceIn(0.0, 1.0) else 0.0
      result[i] = values[srcIdx] + alpha * (values[srcIdx + 1] - values[srcIdx])
    }
    return result
  }

  /**
   * Normalized Least Mean Squares (NLMS) adaptive filter to cancel correlated IMU motion noise
   * from a filtered BVP pulse signal.
   */
  fun nlmsAdaptiveFilter(
    primary: DoubleArray,
    reference: DoubleArray,
    filterOrder: Int = 6,
    mu: Double = 0.08,
  ): DoubleArray {
    val n = minOf(primary.size, reference.size)
    if (n <= filterOrder + 4) return primary.copyOf()

    val refStd = std(reference)
    if (refStd < 1e-4) return primary.copyOf()

    // Normalize reference for numerical stability
    val refMean = mean(reference)
    val refNorm = DoubleArray(n) { (reference[it] - refMean) / refStd }

    val weights = DoubleArray(filterOrder)
    val out = DoubleArray(n)
    val eps = 1e-4

    for (i in 0 until n) {
      var predNoise = 0.0
      var energy = eps
      for (k in 0 until filterOrder) {
        val rIdx = i - k
        if (rIdx >= 0) {
          val rv = refNorm[rIdx]
          predNoise += weights[k] * rv
          energy += rv * rv
        }
      }
      val error = primary[i] - predNoise
      out[i] = error
      val step = (mu * error) / energy
      for (k in 0 until filterOrder) {
        val rIdx = i - k
        if (rIdx >= 0) {
          weights[k] = (weights[k] + step * refNorm[rIdx]).coerceIn(-2.5, 2.5)
        }
      }
    }
    return out
  }

  /**
   * Zero-phase Butterworth bandpass filter using cascaded 2nd-order high-pass + 2nd-order low-pass
   * biquad sections applied forward and backward.
   */
  fun butterworthBandpassZeroPhase(
    signal: DoubleArray,
    fs: Double,
    lowCutHz: Double,
    highCutHz: Double,
  ): DoubleArray {
    if (signal.size < 12) return signal.copyOf()
    val hp = biquadHighPass(fs, lowCutHz)
    val lp = biquadLowPass(fs, highCutHz)

    val afterHp = filtFiltBiquad(signal, hp)
    return filtFiltBiquad(afterHp, lp)
  }

  private data class BiquadCoeffs(
    val b0: Double,
    val b1: Double,
    val b2: Double,
    val a1: Double,
    val a2: Double,
  )

  private fun biquadLowPass(fs: Double, fc: Double): BiquadCoeffs {
    val w0 = 2.0 * PI * (fc / fs).coerceIn(0.001, 0.45)
    val cosW0 = cos(w0)
    val alpha = sin(w0) / sqrt(2.0)
    val a0 = 1.0 + alpha
    return BiquadCoeffs(
      b0 = ((1.0 - cosW0) / 2.0) / a0,
      b1 = (1.0 - cosW0) / a0,
      b2 = ((1.0 - cosW0) / 2.0) / a0,
      a1 = (-2.0 * cosW0) / a0,
      a2 = (1.0 - alpha) / a0,
    )
  }

  private fun biquadHighPass(fs: Double, fc: Double): BiquadCoeffs {
    val w0 = 2.0 * PI * (fc / fs).coerceIn(0.001, 0.45)
    val cosW0 = cos(w0)
    val alpha = sin(w0) / sqrt(2.0)
    val a0 = 1.0 + alpha
    return BiquadCoeffs(
      b0 = ((1.0 + cosW0) / 2.0) / a0,
      b1 = (-(1.0 + cosW0)) / a0,
      b2 = ((1.0 + cosW0) / 2.0) / a0,
      a1 = (-2.0 * cosW0) / a0,
      a2 = (1.0 - alpha) / a0,
    )
  }

  private fun filtFiltBiquad(input: DoubleArray, c: BiquadCoeffs): DoubleArray {
    val n = input.size
    val pad = minOf(18, n - 1)
    val padded = DoubleArray(n + 2 * pad)
    for (i in 0 until pad) {
      padded[i] = 2.0 * input[0] - input[pad - i]
    }
    for (i in 0 until n) {
      padded[pad + i] = input[i]
    }
    for (i in 0 until pad) {
      padded[pad + n + i] = 2.0 * input[n - 1] - input[n - 2 - i]
    }

    val forward = runBiquad(padded, c)
    forward.reverse()
    val backward = runBiquad(forward, c)
    backward.reverse()

    return DoubleArray(n) { i -> backward[pad + i] }
  }

  private fun runBiquad(x: DoubleArray, c: BiquadCoeffs): DoubleArray {
    val y = DoubleArray(x.size)
    var z1 = 0.0
    var z2 = 0.0
    for (i in x.indices) {
      val xi = x[i]
      val yi = c.b0 * xi + z1
      z1 = c.b1 * xi - c.a1 * yi + z2
      z2 = c.b2 * xi - c.a2 * yi
      y[i] = yi
    }
    return y
  }

  /**
   * Computes single-sided FFT magnitude spectrum of a Hann-windowed signal zero-padded to fftSize.
   */
  fun fftMagnitude(signal: DoubleArray, fftSize: Int): DoubleArray {
    require(fftSize > 0 && (fftSize and (fftSize - 1)) == 0) { "fftSize must be power of 2" }
    val real = DoubleArray(fftSize)
    val imag = DoubleArray(fftSize)

    val n = minOf(signal.size, fftSize)
    var sum = 0.0
    for (i in 0 until n) sum += signal[i]
    val meanVal = if (n > 0) sum / n else 0.0
    for (i in 0 until n) {
      val hann = if (n > 1) 0.5 * (1.0 - cos(2.0 * PI * i / (n - 1))) else 1.0
      real[i] = (signal[i] - meanVal) * hann
    }

    var j = 0
    for (i in 1 until fftSize) {
      var bit = fftSize shr 1
      while ((j and bit) != 0) {
        j = j xor bit
        bit = bit shr 1
      }
      j = j xor bit
      if (i < j) {
        val tr = real[i]
        real[i] = real[j]
        real[j] = tr
        val ti = imag[i]
        imag[i] = imag[j]
        imag[j] = ti
      }
    }

    var len = 2
    while (len <= fftSize) {
      val halfLen = len shr 1
      val angle = -2.0 * PI / len
      val wLenReal = cos(angle)
      val wLenImag = sin(angle)
      var i = 0
      while (i < fftSize) {
        var wReal = 1.0
        var wImag = 0.0
        for (k in 0 until halfLen) {
          val uReal = real[i + k]
          val uImag = imag[i + k]
          val idx = i + k + halfLen
          val vReal = real[idx] * wReal - imag[idx] * wImag
          val vImag = real[idx] * wImag + imag[idx] * wReal
          real[i + k] = uReal + vReal
          imag[i + k] = uImag + vImag
          real[idx] = uReal - vReal
          imag[idx] = uImag - vImag
          val nextWReal = wReal * wLenReal - wImag * wLenImag
          wImag = wReal * wLenImag + wImag * wLenReal
          wReal = nextWReal
        }
        i += len
      }
      len = len shl 1
    }

    val half = fftSize / 2
    return DoubleArray(half) { k -> sqrt(real[k] * real[k] + imag[k] * imag[k]) }
  }

  fun findSpectralPeak(
    magnitudes: DoubleArray,
    fs: Double,
    fftSize: Int,
    minHz: Double,
    maxHz: Double,
  ): SpectralPeakResult {
    return findSpectralPeakWithHarmonicCheck(magnitudes, fs, fftSize, minHz, maxHz, priorFreqHz = null)
  }

  /**
   * Spectral peak selector with sub-harmonic verification and prior continuity bias to suppress
   * 2nd-harmonic octave jumps (e.g. locking onto 140 BPM instead of 70 BPM).
   */
  fun findSpectralPeakWithHarmonicCheck(
    magnitudes: DoubleArray,
    fs: Double,
    fftSize: Int,
    minHz: Double,
    maxHz: Double,
    priorFreqHz: Double? = null,
  ): SpectralPeakResult {
    if (magnitudes.size < 4 || fs <= 0.0 || fftSize <= 0) {
      return SpectralPeakResult(frequencyHz = minHz, snrRatio = 0.0, peakPower = 0.0)
    }
    val freqRes = fs / fftSize
    val minBin = (minHz / freqRes).toInt().coerceIn(1, magnitudes.size - 2)
    val maxBin = (maxHz / freqRes).toInt().coerceIn(minBin + 1, magnitudes.size - 2)

    var bestBin = minBin
    var bestScore = -1.0
    var totalPower = 0.0

    for (b in minBin..maxBin) {
      val mag = magnitudes[b]
      totalPower += mag * mag
    }

    for (b in minBin..maxBin) {
      val mag = magnitudes[b]
      val freq = b * freqRes
      // Mild Gaussian continuity bias around prior frequency
      val priorWeight =
        if (priorFreqHz != null) {
          val diff = abs(freq - priorFreqHz)
          1.0 + 0.25 * kotlin.math.exp(-(diff * diff) / (2.0 * 0.35 * 0.35))
        } else 1.0
      // Harmonic reinforcement: fundamental f gains bonus if 2f also has pulse energy
      val harmonic2Bin = (b * 2).coerceAtMost(magnitudes.size - 2)
      val h2Bonus = if (b * 2 <= maxBin) 0.18 * magnitudes[harmonic2Bin] else 0.0
      val score = (mag + h2Bonus) * priorWeight
      if (score > bestScore) {
        bestScore = score
        bestBin = b
      }
    }

    // Sub-harmonic check: if bestBin is near 2 * f_fund where f_fund has substantial power, prefer f_fund
    val halfBin = bestBin / 2
    if (halfBin in minBin..maxBin) {
      var localHalfPeak = magnitudes[halfBin]
      var localHalfIdx = halfBin
      for (off in -2..2) {
        val cand = halfBin + off
        if (cand in minBin..maxBin && magnitudes[cand] > localHalfPeak) {
          localHalfPeak = magnitudes[cand]
          localHalfIdx = cand
        }
      }
      if (localHalfPeak >= magnitudes[bestBin] * 0.45) {
        bestBin = localHalfIdx
      }
    }

    val refinedBin =
      if (bestBin in (minBin + 1) until maxBin) {
        val alpha = magnitudes[bestBin - 1]
        val beta = magnitudes[bestBin]
        val gamma = magnitudes[bestBin + 1]
        val denom = alpha - 2.0 * beta + gamma
        if (abs(denom) > 1e-12) {
          bestBin + 0.5 * (alpha - gamma) / denom
        } else {
          bestBin.toDouble()
        }
      } else {
        bestBin.toDouble()
      }

    val halfBandBins = (0.15 / freqRes).toInt().coerceAtLeast(1)
    var signalPower = 0.0
    for (b in maxOf(minBin, bestBin - halfBandBins)..minOf(maxBin, bestBin + halfBandBins)) {
      signalPower += magnitudes[b] * magnitudes[b]
    }
    val noisePower = (totalPower - signalPower).coerceAtLeast(1e-9)
    val snr = signalPower / noisePower

    return SpectralPeakResult(
      frequencyHz = refinedBin * freqRes,
      snrRatio = snr,
      peakPower = magnitudes[bestBin] * magnitudes[bestBin],
    )
  }

  /**
   * Detects local systolic peaks in a filtered BVP waveform with a physiological refractory period.
   */
  fun detectSystolicPeaks(signal: DoubleArray, fs: Double, minIntervalSec: Double = 0.34): List<Int> {
    return detectSystolicPeaksSubFrame(signal, fs, minIntervalSec).sampleIndices
  }

  /**
   * Detects systolic peaks and refines each peak timestamp via parabolic interpolation around the
   * sample triad, achieving sub-frame IBI resolution (~250 Hz effective precision) for HRV.
   */
  fun detectSystolicPeaksSubFrame(
    signal: DoubleArray,
    fs: Double,
    minIntervalSec: Double = 0.34,
  ): SubFramePeaksResult {
    if (signal.size < 5 || fs <= 0.0) return SubFramePeaksResult(emptyList(), emptyList())
    val stdDev = std(signal)
    if (stdDev < 1e-6) return SubFramePeaksResult(emptyList(), emptyList())

    val minDist = (minIntervalSec * fs).toInt().coerceAtLeast(3)
    val threshold = 0.2 * stdDev
    val peaks = mutableListOf<Int>()

    for (i in 1 until signal.size - 1) {
      val v = signal[i]
      if (v > threshold && v >= signal[i - 1] && v > signal[i + 1]) {
        if (peaks.isEmpty() || (i - peaks.last()) >= minDist) {
          peaks.add(i)
        } else if (v > signal[peaks.last()]) {
          peaks[peaks.lastIndex] = i
        }
      }
    }

    val refinedTimes =
      peaks.map { idx ->
        val y0 = signal[idx - 1]
        val y1 = signal[idx]
        val y2 = signal[idx + 1]
        val denom = y0 - 2.0 * y1 + y2
        val delta =
          if (abs(denom) > 1e-12) (0.5 * (y0 - y2) / denom).coerceIn(-0.5, 0.5)
          else 0.0
        (idx + delta) / fs
      }

    return SubFramePeaksResult(sampleIndices = peaks, peakTimesSec = refinedTimes)
  }

  /**
   * Computes Frequency-Domain HRV (LF 0.04-0.15 Hz, HF 0.15-0.40 Hz, LF/HF ratio) and RSA
   * respiratory modulation frequency from beat-to-beat IBI values (in ms) via 4 Hz tachogram FFT.
   */
  fun computeFrequencyDomainHrv(ibiMsList: List<Double>): FrequencyHrvResult? {
    if (ibiMsList.size < 6) return null

    val beatTimes = DoubleArray(ibiMsList.size)
    var tAcc = 0.0
    for (i in ibiMsList.indices) {
      tAcc += ibiMsList[i] / 1000.0
      beatTimes[i] = tAcc
    }
    val span = beatTimes.last() - beatTimes.first()
    if (span < 4.5) return null

    val tachFs = 4.0
    val uniformIbi =
      resampleUniform(
        timestampsSec = beatTimes,
        values = ibiMsList.toDoubleArray(),
        targetFs = tachFs,
        windowDurationSec = span,
      )
    if (uniformIbi.size < 16) return null

    val detrendedIbi = detrendLinear(uniformIbi)
    val fftSize = 256
    val mags = fftMagnitude(detrendedIbi, fftSize)
    val freqRes = tachFs / fftSize
    val normScale = 2.0 / (detrendedIbi.size.toDouble() * detrendedIbi.size.toDouble()).coerceAtLeast(1.0)

    var lfPower = 0.0
    var hfPower = 0.0
    var bestRsaBin = -1
    var bestRsaMag = -1.0

    for (b in 1 until mags.size) {
      val f = b * freqRes
      val p = mags[b] * mags[b] * normScale
      if (f in 0.04..0.15) {
        lfPower += p
      } else if (f in 0.15..0.45) {
        hfPower += p
      }
      if (f in 0.13..0.50 && mags[b] > bestRsaMag) {
        bestRsaMag = mags[b]
        bestRsaBin = b
      }
    }

    val safeLf = lfPower.coerceAtLeast(0.5).toFloat()
    val safeHf = hfPower.coerceAtLeast(0.5).toFloat()
    val ratio = (safeLf / safeHf).coerceIn(0.1f, 12.0f)
    val rsaHz = if (bestRsaBin > 0) bestRsaBin * freqRes else null

    return FrequencyHrvResult(
      lfPowerMs2 = safeLf,
      hfPowerMs2 = safeHf,
      lfHfRatio = ratio,
      rsaRespHz = rsaHz,
    )
  }
}
