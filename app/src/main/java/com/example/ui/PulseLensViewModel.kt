package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppSettings
import com.example.data.HealthConnectManager
import com.example.data.MeasurementSessionEntity
import com.example.data.PulseLensDatabase
import com.example.data.ScanDurationOption
import com.example.data.SessionRepository
import com.example.data.SettingsDataStore
import com.example.data.ThemeMode
import com.example.data.TraceSerializer
import com.example.rppg.CaptureMode
import com.example.rppg.FrameRgbSample
import com.example.rppg.PoincarePoint
import com.example.rppg.RoiTrackingMode
import com.example.rppg.RppgLiveSnapshot
import com.example.rppg.RppgSignalProcessor
import com.example.rppg.SessionTag
import com.example.rppg.VitalTrendPoint
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ScanState {
  IDLE,
  SCANNING,
  PAUSED,
}

sealed class UiNotice {
  data class SessionSaved(val sessionId: Long, val avgHr: Float, val avgSpo2: Float) : UiNotice()
  data class Message(val text: String) : UiNotice()
}

class PulseLensViewModel(application: Application) : AndroidViewModel(application) {

  private val repository: SessionRepository
  private val settingsStore = SettingsDataStore(application)
  private val processor = RppgSignalProcessor()

  init {
    val db = PulseLensDatabase.getInstance(application)
    repository = SessionRepository(db.sessionDao())
  }

  val settings: StateFlow<AppSettings> =
    settingsStore.settingsFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = AppSettings(),
    )

  val sessions: StateFlow<List<MeasurementSessionEntity>> =
    repository.allSessions.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  private val _scanState = MutableStateFlow(ScanState.IDLE)
  val scanState: StateFlow<ScanState> = _scanState.asStateFlow()

  private val _liveSnapshot = MutableStateFlow(RppgLiveSnapshot())
  val liveSnapshot: StateFlow<RppgLiveSnapshot> = _liveSnapshot.asStateFlow()

  private val _selectedTag = MutableStateFlow(SessionTag.RESTING)
  val selectedTag: StateFlow<SessionTag> = _selectedTag.asStateFlow()

  private val _notices = MutableSharedFlow<UiNotice>(extraBufferCapacity = 6)
  val notices: SharedFlow<UiNotice> = _notices.asSharedFlow()

  // Session accumulation buffers
  private var lastActiveSampleSec: Double? = null
  private var accumulatedActiveSec: Double = 0.0
  private var lastTrendSampleSec: Double = -1.0
  private val recordedHr = mutableListOf<Float>()
  private val recordedRr = mutableListOf<Float>()
  private val recordedSpo2 = mutableListOf<Float>()
  private val recordedRmssd = mutableListOf<Float>()
  private val recordedSdnn = mutableListOf<Float>()
  private val recordedPnn50 = mutableListOf<Float>()
  private val recordedLfHf = mutableListOf<Float>()
  private val recordedPerfusion = mutableListOf<Float>()
  private val recordedReadiness = mutableListOf<Int>()
  private val recordedQuality = mutableListOf<Int>()
  private val recordedTrends = mutableListOf<VitalTrendPoint>()
  private var lastSavedBvpWaveform: List<Float> = emptyList()
  private var lastSavedRespWaveform: List<Float> = emptyList()
  private var lastPoincarePoints: List<PoincarePoint> = emptyList()
  private var isAutoCompleting = false
  private var aeAwbLockedState = false

  private val sampleLock = Any()

  fun startScan() {
    synchronized(sampleLock) {
      processor.reset()
      clearSessionBuffers()
      isAutoCompleting = false
      _scanState.value = ScanState.SCANNING
      _liveSnapshot.value =
        RppgLiveSnapshot(
          captureMode = settings.value.captureMode,
          isCalibrating = true,
          isAeAwbLocked = aeAwbLockedState,
        )
    }
  }

  fun pauseScan() {
    synchronized(sampleLock) {
      if (_scanState.value == ScanState.SCANNING) {
        accumulatedActiveSec = _liveSnapshot.value.elapsedSec.toDouble()
        lastActiveSampleSec = null
        _scanState.value = ScanState.PAUSED
      }
    }
  }

  fun resumeScan() {
    synchronized(sampleLock) {
      if (_scanState.value == ScanState.PAUSED) {
        lastActiveSampleSec = null
        _scanState.value = ScanState.SCANNING
      }
    }
  }

  fun resetScan() {
    synchronized(sampleLock) {
      processor.reset()
      clearSessionBuffers()
      isAutoCompleting = false
      _scanState.value = ScanState.IDLE
      _liveSnapshot.value =
        RppgLiveSnapshot(
          captureMode = settings.value.captureMode,
          isCalibrating = true,
        )
    }
  }

  fun hasExtractableVitals(): Boolean {
    synchronized(sampleLock) {
      return recordedHr.isNotEmpty() || _liveSnapshot.value.heartRateBpm != null
    }
  }

  fun stopAndSaveScan(
    tag: SessionTag = _selectedTag.value,
    notes: String = "",
  ) {
    val entity: MeasurementSessionEntity
    val currentSettings = settings.value
    synchronized(sampleLock) {
      if (_scanState.value == ScanState.IDLE) return
      val snap = _liveSnapshot.value
      val duration = snap.elapsedSec.roundToInt().coerceAtLeast(1)

      val hrList = recordedHr.ifEmpty { listOfNotNull(snap.heartRateBpm) }
      if (hrList.isEmpty()) {
        processor.reset()
        clearSessionBuffers()
        isAutoCompleting = false
        _scanState.value = ScanState.IDLE
        _liveSnapshot.value =
          RppgLiveSnapshot(
            captureMode = currentSettings.captureMode,
            isCalibrating = true,
          )
        _notices.tryEmit(UiNotice.Message("Scan too short to extract vitals. Hold steady for at least 5 seconds."))
        return
      }

      val avgHr = hrList.average().toFloat()
      val minHr = hrList.minOrNull() ?: avgHr
      val maxHr = hrList.maxOrNull() ?: avgHr
      val avgRr = recordedRr.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: (snap.respRateBrpm ?: 15f)
      val avgSpo2 = recordedSpo2.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: (snap.spo2Percent ?: 98f)
      val avgRmssd = recordedRmssd.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: snap.hrvMetrics?.rmssdMs
      val avgSdnn = recordedSdnn.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: snap.hrvMetrics?.sdnnMs
      val avgPnn50 = recordedPnn50.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: snap.hrvMetrics?.pnn50Pct
      val avgLfHf = recordedLfHf.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: snap.hrvMetrics?.lfHfRatio
      val avgPerfusion = recordedPerfusion.takeIf { it.isNotEmpty() }?.average()?.toFloat()
        ?: snap.perfusionIndexPct.takeIf { it > 0f }
      val avgReadiness = recordedReadiness.takeIf { it.isNotEmpty() }?.average()?.toInt() ?: snap.hrvMetrics?.readinessScore
      val avgSqi = recordedQuality.takeIf { it.isNotEmpty() }?.average()?.toInt() ?: snap.signalQuality

      entity =
        MeasurementSessionEntity(
          timestampMs = System.currentTimeMillis(),
          durationSec = duration,
          avgHeartRateBpm = avgHr,
          minHeartRateBpm = minHr,
          maxHeartRateBpm = maxHr,
          avgRespRateBrpm = avgRr,
          avgSpo2Percent = avgSpo2,
          hrvRmssdMs = avgRmssd,
          avgSignalQuality = avgSqi,
          cameraFacing =
            if (currentSettings.captureMode == CaptureMode.CONTACT_FINGERTIP_PPG || !currentSettings.useFrontCamera) "BACK"
            else "FRONT",
          roiMode =
            if (currentSettings.captureMode == CaptureMode.CONTACT_FINGERTIP_PPG) "FINGERTIP"
            else currentSettings.roiTrackingMode.name,
          bvpTraceJson = TraceSerializer.encodeFloatList(lastSavedBvpWaveform),
          respTraceJson = TraceSerializer.encodeFloatList(lastSavedRespWaveform),
          trendPointsJson = TraceSerializer.encodeTrendPoints(recordedTrends),
          tag = tag.label,
          notes = notes.trim(),
          captureMode = currentSettings.captureMode.name,
          sdnnMs = avgSdnn,
          pnn50Pct = avgPnn50,
          readinessScore = avgReadiness,
          ibiPairsJson = TraceSerializer.encodePoincarePairs(lastPoincarePoints.takeLast(80)),
          syncedToHealthConnect = false,
          lfHfRatio = avgLfHf,
          perfusionIndexPct = avgPerfusion,
        )

      processor.reset()
      clearSessionBuffers()
      isAutoCompleting = false
      _scanState.value = ScanState.IDLE
      _liveSnapshot.value =
        RppgLiveSnapshot(
          captureMode = currentSettings.captureMode,
          isCalibrating = true,
        )
    }

    viewModelScope.launch {
      val id = repository.saveSession(entity)
      _notices.tryEmit(UiNotice.SessionSaved(id, entity.avgHeartRateBpm, entity.avgSpo2Percent))
      if (currentSettings.healthConnectAutoSync) {
        val saved = entity.copy(id = id)
        HealthConnectManager.syncSession(getApplication(), saved).onSuccess {
          repository.markSyncedToHealthConnect(id)
        }
      }
    }
  }

  fun onFrameSample(sample: FrameRgbSample) {
    val currentSettings = settings.value
    var autoCompleteTag: SessionTag? = null

    synchronized(sampleLock) {
      val currentState = _scanState.value

      if (currentState != ScanState.SCANNING) {
        val prev = _liveSnapshot.value
        _liveSnapshot.value =
          prev.copy(
            fps = sample.fps,
            captureMode = currentSettings.captureMode,
            roiState = sample.roiState,
            diagnostic = sample.diagnostic,
            foreheadRoi = sample.foreheadRoi,
            leftCheekRoi = sample.leftCheekRoi,
            rightCheekRoi = sample.rightCheekRoi,
            isAeAwbLocked = aeAwbLockedState,
            faceMeshActive = sample.faceMeshActive,
            meanLuma = sample.meanLuma,
            motionDelta = sample.motionDelta,
            rawRedMean = sample.red.toFloat(),
            rawGreenMean = sample.green.toFloat(),
            rawBlueMean = sample.blue.toFloat(),
          )
        return
      }

      val prevSample = lastActiveSampleSec
      if (prevSample != null && sample.timestampSec > prevSample) {
        accumulatedActiveSec += (sample.timestampSec - prevSample).coerceIn(0.0, 0.25)
      }
      lastActiveSampleSec = sample.timestampSec
      val elapsed = accumulatedActiveSec.coerceAtLeast(0.0)

      val output =
        processor.addSample(
          timestampSec = sample.timestampSec,
          red = sample.red,
          green = sample.green,
          blue = sample.blue,
          roiQuality = sample.roiQuality,
          captureMode = currentSettings.captureMode,
          spo2CalibrationOffset = currentSettings.spo2CalibrationOffset.toDouble(),
          foreheadRgb = sample.foreheadRgb,
          leftCheekRgb = sample.leftCheekRgb,
          rightCheekRgb = sample.rightCheekRgb,
          imuMotionEnergy = sample.imuMotionEnergy.toDouble(),
        )
      if (output != null) {
        output.heartRateBpm?.let { recordedHr.add(it) }
        output.respRateBrpm?.let { recordedRr.add(it) }
        output.spo2Percent?.let { recordedSpo2.add(it) }
        if (output.perfusionIndexPct > 0f) recordedPerfusion.add(output.perfusionIndexPct)
        output.hrvMetrics?.let { hrv ->
          recordedRmssd.add(hrv.rmssdMs)
          recordedSdnn.add(hrv.sdnnMs)
          recordedPnn50.add(hrv.pnn50Pct)
          hrv.lfHfRatio?.let { recordedLfHf.add(it) }
          recordedReadiness.add(hrv.readinessScore)
          if (hrv.poincarePoints.isNotEmpty()) lastPoincarePoints = hrv.poincarePoints
        }
        recordedQuality.add(output.signalQuality)

        if (output.bvpWaveform.isNotEmpty()) lastSavedBvpWaveform = output.bvpWaveform
        if (output.respWaveform.isNotEmpty()) lastSavedRespWaveform = output.respWaveform

        if (
          !output.isCalibrating &&
            output.heartRateBpm != null &&
            (lastTrendSampleSec < 0 || elapsed - lastTrendSampleSec >= 1.0)
        ) {
          lastTrendSampleSec = elapsed
          recordedTrends.add(
            VitalTrendPoint(
              elapsedSec = elapsed.toFloat(),
              heartRateBpm = output.heartRateBpm,
              respRateBrpm = output.respRateBrpm ?: 15f,
              spo2Percent = output.spo2Percent ?: 98f,
            )
          )
        }

        _liveSnapshot.value =
          RppgLiveSnapshot(
            heartRateBpm = output.heartRateBpm,
            respRateBrpm = output.respRateBrpm,
            spo2Percent = output.spo2Percent,
            hrvMetrics = output.hrvMetrics,
            signalQuality = output.signalQuality,
            fps = sample.fps,
            captureMode = currentSettings.captureMode,
            roiState = sample.roiState,
            diagnostic = sample.diagnostic,
            foreheadRoi = sample.foreheadRoi,
            leftCheekRoi = sample.leftCheekRoi,
            rightCheekRoi = sample.rightCheekRoi,
            bvpWaveform = output.bvpWaveform,
            respWaveform = output.respWaveform,
            bvpPeakIndices = output.bvpPeakIndices,
            spectrumBins = output.spectrumBins,
            peakHrHz = output.peakHrHz,
            peakRrHz = output.peakRrHz,
            trendPoints = recordedTrends.takeLast(60),
            elapsedSec = elapsed.toFloat(),
            isCalibrating = output.isCalibrating,
            isAeAwbLocked = aeAwbLockedState,
            faceMeshActive = sample.faceMeshActive,
            imuCancellationActive = output.imuCancellationActive,
            perfusionIndexPct = output.perfusionIndexPct,
            activeAlgorithm = output.activeAlgorithm,
            lastRatioOfRatios = output.lastRatioOfRatios,
            meanLuma = sample.meanLuma,
            motionDelta = sample.motionDelta,
            rawRedMean = sample.red.toFloat(),
            rawGreenMean = sample.green.toFloat(),
            rawBlueMean = sample.blue.toFloat(),
          )

        val targetSeconds = currentSettings.targetDuration.seconds
        if (targetSeconds > 0 && elapsed >= targetSeconds && !isAutoCompleting) {
          isAutoCompleting = true
          autoCompleteTag = _selectedTag.value
        }
      } else {
        val prev = _liveSnapshot.value
        _liveSnapshot.value =
          prev.copy(
            fps = sample.fps,
            captureMode = currentSettings.captureMode,
            roiState = sample.roiState,
            diagnostic = sample.diagnostic,
            foreheadRoi = sample.foreheadRoi,
            leftCheekRoi = sample.leftCheekRoi,
            rightCheekRoi = sample.rightCheekRoi,
            elapsedSec = elapsed.toFloat(),
            isAeAwbLocked = aeAwbLockedState,
            faceMeshActive = sample.faceMeshActive,
            meanLuma = sample.meanLuma,
            motionDelta = sample.motionDelta,
            rawRedMean = sample.red.toFloat(),
            rawGreenMean = sample.green.toFloat(),
            rawBlueMean = sample.blue.toFloat(),
          )
      }
    }

    autoCompleteTag?.let { stopAndSaveScan(tag = it, notes = "") }
  }

  private fun clearSessionBuffers() {
    lastActiveSampleSec = null
    accumulatedActiveSec = 0.0
    lastTrendSampleSec = -1.0
    recordedHr.clear()
    recordedRr.clear()
    recordedSpo2.clear()
    recordedRmssd.clear()
    recordedSdnn.clear()
    recordedPnn50.clear()
    recordedLfHf.clear()
    recordedPerfusion.clear()
    recordedReadiness.clear()
    recordedQuality.clear()
    recordedTrends.clear()
    lastSavedBvpWaveform = emptyList()
    lastSavedRespWaveform = emptyList()
    lastPoincarePoints = emptyList()
  }

  fun onAeAwbLockChanged(locked: Boolean) {
    aeAwbLockedState = locked
  }

  fun setSelectedTag(tag: SessionTag) {
    _selectedTag.value = tag
  }

  fun toggleCamera() {
    viewModelScope.launch { settingsStore.setUseFrontCamera(!settings.value.useFrontCamera) }
  }

  fun toggleRoiMode() {
    val next =
      if (settings.value.roiTrackingMode == RoiTrackingMode.AUTO_FACE) RoiTrackingMode.CENTER_GUIDE
      else RoiTrackingMode.AUTO_FACE
    viewModelScope.launch { settingsStore.setRoiTrackingMode(next) }
  }

  fun setCaptureMode(mode: CaptureMode) {
    if (settings.value.captureMode != mode && _scanState.value != ScanState.IDLE) {
      resetScan()
    }
    viewModelScope.launch { settingsStore.setCaptureMode(mode) }
  }

  fun setThemeMode(mode: ThemeMode) {
    viewModelScope.launch { settingsStore.setThemeMode(mode) }
  }

  fun setUseFrontCamera(useFront: Boolean) {
    viewModelScope.launch { settingsStore.setUseFrontCamera(useFront) }
  }

  fun setRoiTrackingMode(mode: RoiTrackingMode) {
    viewModelScope.launch { settingsStore.setRoiTrackingMode(mode) }
  }

  fun setTargetDuration(option: ScanDurationOption) {
    viewModelScope.launch { settingsStore.setTargetDuration(option) }
  }

  fun setAeAwbLockEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsStore.setAeAwbLockEnabled(enabled) }
  }

  fun setBreathingPacerEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsStore.setBreathingPacerEnabled(enabled) }
  }

  fun setHealthConnectAutoSync(enabled: Boolean) {
    viewModelScope.launch { settingsStore.setHealthConnectAutoSync(enabled) }
  }

  fun calibrateSpo2WithReference(referenceSpo2Percent: Float) {
    val clampedRef = referenceSpo2Percent.coerceIn(85f, 100f)
    val ratio = _liveSnapshot.value.lastRatioOfRatios
    val mode = settings.value.captureMode
    val newOffset =
      if (ratio != null) {
        val uncalibrated =
          if (mode == CaptureMode.CONTACT_FINGERTIP_PPG) {
            101.4f - 3.3f * ratio - 0.45f * ratio * ratio
          } else {
            101.1f - 3.7f * ratio - 0.50f * ratio * ratio
          }
        (clampedRef - uncalibrated).coerceIn(-8f, 8f)
      } else {
        val currentEst = _liveSnapshot.value.spo2Percent ?: 98f
        (settings.value.spo2CalibrationOffset + (clampedRef - currentEst)).coerceIn(-8f, 8f)
      }
    viewModelScope.launch {
      settingsStore.setSpo2CalibrationOffset(newOffset)
      _notices.tryEmit(
        UiNotice.Message(
          String.format(
            Locale.US,
            "SpO2 calibrated to %.1f%% (offset %+.1f%%)",
            clampedRef,
            newOffset,
          )
        )
      )
    }
  }

  fun setSpo2CalibrationOffset(offset: Float) {
    viewModelScope.launch {
      settingsStore.setSpo2CalibrationOffset(offset)
      _notices.tryEmit(
        UiNotice.Message(String.format(Locale.US, "SpO2 offset set to %+.1f%%", offset.coerceIn(-8f, 8f)))
      )
    }
  }

  fun resetSpo2Calibration() {
    viewModelScope.launch {
      settingsStore.setSpo2CalibrationOffset(0f)
      _notices.tryEmit(UiNotice.Message("SpO2 calibration reset to default (0.0%)"))
    }
  }

  fun syncSessionToHealthConnect(session: MeasurementSessionEntity) {
    viewModelScope.launch {
      HealthConnectManager.syncSession(getApplication(), session)
        .onSuccess {
          repository.markSyncedToHealthConnect(session.id)
          _notices.tryEmit(UiNotice.Message("Session #${session.id} synced to Health Connect"))
        }
        .onFailure { err ->
          _notices.tryEmit(UiNotice.Message("Health Connect sync failed: ${err.message ?: "Unavailable"}"))
        }
    }
  }

  fun updateSessionTagAndNotes(id: Long, tag: String, notes: String) {
    viewModelScope.launch {
      repository.updateTagAndNotes(id, tag, notes.trim())
      _notices.tryEmit(UiNotice.Message("Session tag & notes updated"))
    }
  }

  fun deleteSession(id: Long) {
    viewModelScope.launch { repository.deleteSession(id) }
  }

  fun clearAllSessions() {
    viewModelScope.launch { repository.clearAll() }
  }

  fun sessionFlow(id: Long) = repository.getSessionById(id)
}
