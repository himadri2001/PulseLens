package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Bloodtype
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.AppSettings
import com.example.rppg.CaptureMode
import com.example.rppg.FrameRgbSample
import com.example.rppg.RppgLiveSnapshot
import com.example.rppg.SessionTag
import com.example.ui.ScanState
import com.example.ui.components.CameraRppgPreview
import com.example.ui.components.FftSpectrumChart
import com.example.ui.components.GuidedBreathingPacerCard
import com.example.ui.components.LiveTrendChart
import com.example.ui.components.PoincarePlotChart
import com.example.ui.components.RealtimeWaveformChart
import com.example.ui.theme.LocalBiometricPalette
import java.util.Locale

private enum class LiveChartTab(val label: String) {
  WAVEFORMS("Waveforms"),
  SPECTRUM("FFT Spectrum"),
  HRV("HRV & Poincare"),
  TRENDS("Trends"),
}

@Composable
fun MonitorScreen(
  scanState: ScanState,
  snapshot: RppgLiveSnapshot,
  settings: AppSettings,
  selectedTag: SessionTag,
  hasExtractableVitals: () -> Boolean,
  onStartScan: () -> Unit,
  onPauseScan: () -> Unit,
  onResumeScan: () -> Unit,
  onStopAndSave: (SessionTag, String) -> Unit,
  onResetScan: () -> Unit,
  onToggleCamera: () -> Unit,
  onToggleRoiMode: () -> Unit,
  onCaptureModeChange: (CaptureMode) -> Unit,
  onAeAwbLockChanged: (Boolean) -> Unit,
  onToggleBreathingPacer: (Boolean) -> Unit,
  onSelectTag: (SessionTag) -> Unit,
  onCalibrateSpo2: (Float) -> Unit,
  onResetSpo2Calibration: () -> Unit,
  onFrameSample: (FrameRgbSample) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  var hasCameraPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  var permissionDeniedOnce by remember { mutableStateOf(false) }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasCameraPermission = granted
      if (!granted) permissionDeniedOnce = true
    }

  if (!hasCameraPermission) {
    CameraPermissionOnboarding(
      deniedOnce = permissionDeniedOnce,
      onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
      onOpenSettings = {
        val intent =
          Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
          }
        context.startActivity(intent)
      },
      modifier = modifier,
    )
    return
  }

  val bio = LocalBiometricPalette.current
  var showDisclaimer by remember { mutableStateOf(false) }
  var activeChartTab by remember { mutableStateOf(LiveChartTab.WAVEFORMS) }
  var showSaveDialog by remember { mutableStateOf(false) }
  var showCalibrateDialog by remember { mutableStateOf(false) }
  val scrollState = rememberScrollState()

  fun handleStopClick() {
    if (hasExtractableVitals()) {
      if (scanState == ScanState.SCANNING) onPauseScan()
      showSaveDialog = true
    } else {
      onStopAndSave(selectedTag, "")
    }
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val isWideLayout = maxWidth >= 720.dp

    if (isWideLayout) {
      Row(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Column(
          modifier = Modifier.weight(0.95f).verticalScroll(scrollState),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          CaptureModeSelector(
            captureMode = settings.captureMode,
            breathingPacerEnabled = settings.breathingPacerEnabled,
            onCaptureModeChange = onCaptureModeChange,
            onToggleBreathingPacer = onToggleBreathingPacer,
          )
          CameraRppgPreview(
            useFrontCamera = settings.useFrontCamera,
            captureMode = settings.captureMode,
            roiTrackingMode = settings.roiTrackingMode,
            aeAwbLockEnabled = settings.aeAwbLockEnabled,
            roiState = snapshot.roiState,
            faceMeshActive = snapshot.faceMeshActive,
            imuCancellationActive = snapshot.imuCancellationActive,
            foreheadRoi = snapshot.foreheadRoi,
            leftCheekRoi = snapshot.leftCheekRoi,
            rightCheekRoi = snapshot.rightCheekRoi,
            signalQuality = snapshot.signalQuality,
            fps = snapshot.fps,
            scanState = scanState,
            onToggleCamera = onToggleCamera,
            onToggleRoiMode = onToggleRoiMode,
            onAeAwbLockChanged = onAeAwbLockChanged,
            onFrameSample = onFrameSample,
            modifier = Modifier.height(280.dp),
          )
          OpticalDiagnosticBanner(snapshot = snapshot)
          ScanControlBar(
            scanState = scanState,
            snapshot = snapshot,
            targetSeconds = settings.targetDuration.seconds,
            onStart = onStartScan,
            onPause = onPauseScan,
            onResume = onResumeScan,
            onStopAndSave = ::handleStopClick,
            onReset = onResetScan,
          )
          SessionTagRow(selectedTag = selectedTag, onSelectTag = onSelectTag)
          VitalMetricsRow(
            snapshot = snapshot,
            scanState = scanState,
            calibrationOffset = settings.spo2CalibrationOffset,
            onOpenSpo2Calibrate = { showCalibrateDialog = true },
          )
          WellnessInfoToggle(
            expanded = showDisclaimer,
            onToggle = { showDisclaimer = !showDisclaimer },
          )
        }

        Column(
          modifier = Modifier.weight(1.05f).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          AnimatedVisibility(
            visible = settings.breathingPacerEnabled,
            enter = fadeIn(tween(220)) + expandVertically(),
            exit = fadeOut(tween(180)) + shrinkVertically(),
          ) {
            GuidedBreathingPacerCard()
          }
          ChartTabSelector(selected = activeChartTab, onSelect = { activeChartTab = it })
          LiveAnalyticsTabContent(
            tab = activeChartTab,
            snapshot = snapshot,
            scanState = scanState,
          )
        }
      }
    } else {
      Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CaptureModeSelector(
          captureMode = settings.captureMode,
          breathingPacerEnabled = settings.breathingPacerEnabled,
          onCaptureModeChange = onCaptureModeChange,
          onToggleBreathingPacer = onToggleBreathingPacer,
        )

        CameraRppgPreview(
          useFrontCamera = settings.useFrontCamera,
          captureMode = settings.captureMode,
          roiTrackingMode = settings.roiTrackingMode,
          aeAwbLockEnabled = settings.aeAwbLockEnabled,
          roiState = snapshot.roiState,
          faceMeshActive = snapshot.faceMeshActive,
          imuCancellationActive = snapshot.imuCancellationActive,
          foreheadRoi = snapshot.foreheadRoi,
          leftCheekRoi = snapshot.leftCheekRoi,
          rightCheekRoi = snapshot.rightCheekRoi,
          signalQuality = snapshot.signalQuality,
          fps = snapshot.fps,
          scanState = scanState,
          onToggleCamera = onToggleCamera,
          onToggleRoiMode = onToggleRoiMode,
          onAeAwbLockChanged = onAeAwbLockChanged,
          onFrameSample = onFrameSample,
          modifier = Modifier.height(236.dp),
        )

        OpticalDiagnosticBanner(snapshot = snapshot)

        AnimatedVisibility(
          visible = settings.breathingPacerEnabled,
          enter = fadeIn(tween(220)) + expandVertically(),
          exit = fadeOut(tween(180)) + shrinkVertically(),
        ) {
          GuidedBreathingPacerCard()
        }

        ScanControlBar(
          scanState = scanState,
          snapshot = snapshot,
          targetSeconds = settings.targetDuration.seconds,
          onStart = onStartScan,
          onPause = onPauseScan,
          onResume = onResumeScan,
          onStopAndSave = ::handleStopClick,
          onReset = onResetScan,
        )

        SessionTagRow(selectedTag = selectedTag, onSelectTag = onSelectTag)

        VitalMetricsRow(
          snapshot = snapshot,
          scanState = scanState,
          calibrationOffset = settings.spo2CalibrationOffset,
          onOpenSpo2Calibrate = { showCalibrateDialog = true },
        )

        ChartTabSelector(selected = activeChartTab, onSelect = { activeChartTab = it })

        LiveAnalyticsTabContent(
          tab = activeChartTab,
          snapshot = snapshot,
          scanState = scanState,
        )

        WellnessInfoToggle(
          expanded = showDisclaimer,
          onToggle = { showDisclaimer = !showDisclaimer },
        )

        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }

  if (showSaveDialog) {
    SaveSessionTagDialog(
      initialTag = selectedTag,
      onDismiss = { showSaveDialog = false },
      onDiscard = {
        showSaveDialog = false
        onResetScan()
      },
      onConfirmSave = { chosenTag, notes ->
        showSaveDialog = false
        onSelectTag(chosenTag)
        onStopAndSave(chosenTag, notes)
      },
    )
  }

  if (showCalibrateDialog) {
    Spo2CalibrationDialog(
      currentEstimate = snapshot.spo2Percent,
      currentOffset = settings.spo2CalibrationOffset,
      onDismiss = { showCalibrateDialog = false },
      onCalibrateReference = { refVal ->
        onCalibrateSpo2(refVal)
        showCalibrateDialog = false
      },
      onReset = {
        onResetSpo2Calibration()
        showCalibrateDialog = false
      },
    )
  }
}

@Composable
private fun CaptureModeSelector(
  captureMode: CaptureMode,
  breathingPacerEnabled: Boolean,
  onCaptureModeChange: (CaptureMode) -> Unit,
  onToggleBreathingPacer: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    FilterChip(
      selected = captureMode == CaptureMode.FACIAL_RPPG,
      onClick = { onCaptureModeChange(CaptureMode.FACIAL_RPPG) },
      label = { Text(stringResource(R.string.mode_facial_rppg), maxLines = 1, overflow = TextOverflow.Ellipsis) },
      leadingIcon = { Icon(imageVector = Icons.Rounded.FaceRetouchingNatural, contentDescription = null, modifier = Modifier.size(18.dp)) },
      modifier = Modifier.weight(1f).height(48.dp).testTag("mode_facial_rppg_chip"),
    )
    FilterChip(
      selected = captureMode == CaptureMode.CONTACT_FINGERTIP_PPG,
      onClick = { onCaptureModeChange(CaptureMode.CONTACT_FINGERTIP_PPG) },
      label = { Text(stringResource(R.string.mode_fingertip_ppg), maxLines = 1, overflow = TextOverflow.Ellipsis) },
      leadingIcon = { Icon(imageVector = Icons.Rounded.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp)) },
      modifier = Modifier.weight(1f).height(48.dp).testTag("mode_fingertip_ppg_chip"),
    )
    FilterChip(
      selected = breathingPacerEnabled,
      onClick = { onToggleBreathingPacer(!breathingPacerEnabled) },
      label = { Text("Pace", maxLines = 1) },
      leadingIcon = { Icon(imageVector = Icons.Rounded.SelfImprovement, contentDescription = "Guided breathing pacer", modifier = Modifier.size(18.dp)) },
      modifier = Modifier.height(48.dp).testTag("toggle_breathing_pacer_chip"),
    )
  }
}

@Composable
private fun OpticalDiagnosticBanner(snapshot: RppgLiveSnapshot) {
  val bio = LocalBiometricPalette.current
  AnimatedVisibility(
    visible = snapshot.diagnostic.isWarning,
    enter = fadeIn(tween(180)) + expandVertically(),
    exit = fadeOut(tween(180)) + shrinkVertically(),
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth().testTag("optical_diagnostic_banner"),
      shape = MaterialTheme.shapes.small,
      color = bio.signalFair.copy(alpha = 0.14f),
      border = BorderStroke(1.dp, bio.signalFair.copy(alpha = 0.45f)),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.WarningAmber,
          contentDescription = null,
          tint = bio.signalFair,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = snapshot.diagnostic.message,
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
    }
  }
}

@Composable
private fun SessionTagRow(
  selectedTag: SessionTag,
  onSelectTag: (SessionTag) -> Unit,
) {
  LazyRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    items(SessionTag.entries) { tag ->
      FilterChip(
        selected = selectedTag == tag,
        onClick = { onSelectTag(tag) },
        label = { Text(tag.label) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("monitor_tag_${tag.name.lowercase()}"),
      )
    }
  }
}

@Composable
private fun ChartTabSelector(
  selected: LiveChartTab,
  onSelect: (LiveChartTab) -> Unit,
) {
  LazyRow(
    modifier = Modifier.fillMaxWidth().testTag("chart_tab_row"),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    items(LiveChartTab.entries) { tab ->
      FilterChip(
        selected = selected == tab,
        onClick = { onSelect(tab) },
        label = { Text(tab.label) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("chart_tab_${tab.name.lowercase()}"),
      )
    }
  }
}

@Composable
private fun LiveAnalyticsTabContent(
  tab: LiveChartTab,
  snapshot: RppgLiveSnapshot,
  scanState: ScanState,
) {
  val bio = LocalBiometricPalette.current
  when (tab) {
    LiveChartTab.WAVEFORMS -> {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RealtimeWaveformChart(
          title = stringResource(R.string.chart_bvp_title),
          subtitle =
            snapshot.hrvMetrics?.let {
              "${snapshot.activeAlgorithm} • RMSSD ${String.format(Locale.US, "%.0f", it.rmssdMs)} ms"
            } ?: snapshot.activeAlgorithm,
          samples = snapshot.bvpWaveform,
          accentColor = bio.heartPulse,
          peakIndices = snapshot.bvpPeakIndices,
          isActive = scanState == ScanState.SCANNING,
        )
        RealtimeWaveformChart(
          title = stringResource(R.string.chart_resp_title),
          subtitle = "Baseline + RSA • 0.12–0.60 Hz",
          samples = snapshot.respWaveform,
          accentColor = bio.respMint,
          isActive = scanState == ScanState.SCANNING,
        )
      }
    }
    LiveChartTab.SPECTRUM -> {
      FftSpectrumChart(
        title = stringResource(R.string.chart_fft_title),
        bins = snapshot.spectrumBins,
        peakHrHz = snapshot.peakHrHz,
        peakRrHz = snapshot.peakRrHz,
      )
    }
    LiveChartTab.HRV -> {
      val hrv = snapshot.hrvMetrics
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          HrvMiniTile(
            label = "RMSSD",
            value = hrv?.let { "${it.rmssdMs.toInt()} ms" } ?: "--",
            accent = bio.heartPulse,
            modifier = Modifier.weight(1f),
          )
          HrvMiniTile(
            label = "SDNN",
            value = hrv?.let { "${it.sdnnMs.toInt()} ms" } ?: "--",
            accent = bio.spo2Cyan,
            modifier = Modifier.weight(1f),
          )
          HrvMiniTile(
            label = "pNN50",
            value = hrv?.let { "${String.format(Locale.US, "%.1f", it.pnn50Pct)}%" } ?: "--",
            accent = bio.respMint,
            modifier = Modifier.weight(1f),
          )
          HrvMiniTile(
            label = "Readiness",
            value = hrv?.let { "${it.readinessScore}/100" } ?: "--",
            accent = bio.signalGood,
            modifier = Modifier.weight(1f),
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          HrvMiniTile(
            label = "LF Power",
            value = hrv?.lfPowerMs2?.let { "${it.toInt()} ms²" } ?: "--",
            accent = bio.signalFair,
            modifier = Modifier.weight(1f),
          )
          HrvMiniTile(
            label = "HF Power",
            value = hrv?.hfPowerMs2?.let { "${it.toInt()} ms²" } ?: "--",
            accent = bio.respMint,
            modifier = Modifier.weight(1f),
          )
          val lfHfLabel =
            hrv?.lfHfRatio?.let { r ->
              val balance =
                when {
                  r < 0.8f -> "Vagal"
                  r > 2.2f -> "Symp."
                  else -> "Balanced"
                }
              String.format(Locale.US, "%.2f (%s)", r, balance)
            } ?: "--"
          HrvMiniTile(
            label = "LF/HF Balance",
            value = lfHfLabel,
            accent = bio.spo2Cyan,
            modifier = Modifier.weight(1.3f),
          )
        }
        PoincarePlotChart(
          title = stringResource(R.string.chart_poincare_title),
          points = hrv?.poincarePoints ?: emptyList(),
          readinessScore = hrv?.readinessScore,
        )
      }
    }
    LiveChartTab.TRENDS -> {
      LiveTrendChart(
        title = stringResource(R.string.chart_trend_title),
        trendPoints = snapshot.trendPoints,
      )
    }
  }
}

@Composable
private fun HrvMiniTile(
  label: String,
  value: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
  ) {
    Column(modifier = Modifier.padding(10.dp)) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(3.dp))
      Text(
        text = value,
        style = MaterialTheme.typography.titleSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
        color = accent,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun ScanControlBar(
  scanState: ScanState,
  snapshot: RppgLiveSnapshot,
  targetSeconds: Int,
  onStart: () -> Unit,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onStopAndSave: () -> Unit,
  onReset: () -> Unit,
) {
  val bio = LocalBiometricPalette.current
  val progress by
    animateFloatAsState(
      targetValue =
        if (targetSeconds > 0) (snapshot.elapsedSec / targetSeconds.toFloat()).coerceIn(0f, 1f)
        else 0f,
      animationSpec = spring(stiffness = 220f),
      label = "scan_progress",
    )

  Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          val statusTitle =
            when {
              scanState == ScanState.IDLE -> stringResource(R.string.status_ready)
              scanState == ScanState.PAUSED -> "Scan paused"
              snapshot.isCalibrating -> stringResource(R.string.status_calibrating)
              snapshot.captureMode == CaptureMode.CONTACT_FINGERTIP_PPG -> "Capturing contact PPG…"
              else -> "Capturing optical vitals…"
            }
          Text(text = statusTitle, style = MaterialTheme.typography.titleMedium)
          val elapsedFormatted = String.format(Locale.US, "%.1fs", snapshot.elapsedSec)
          val targetLabel = if (targetSeconds > 0) " / ${targetSeconds}s" else " • Continuous"
          Text(
            text = "Elapsed $elapsedFormatted$targetLabel",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        if (scanState == ScanState.IDLE) {
          Button(
            onClick = onStart,
            modifier = Modifier.height(48.dp).testTag("start_scan_button"),
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 18.dp),
          ) {
            Icon(imageVector = Icons.Rounded.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.start_scan))
          }
        } else {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
              onClick = if (scanState == ScanState.SCANNING) onPause else onResume,
              modifier = Modifier.height(48.dp).testTag("pause_resume_button"),
              shape = RoundedCornerShape(14.dp),
              contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
              Icon(
                imageVector =
                  if (scanState == ScanState.SCANNING) Icons.Rounded.Pause
                  else Icons.Rounded.PlayArrow,
                contentDescription =
                  if (scanState == ScanState.SCANNING) stringResource(R.string.pause_scan)
                  else stringResource(R.string.resume_scan),
              )
            }

            Button(
              onClick = onStopAndSave,
              modifier = Modifier.height(48.dp).testTag("stop_save_button"),
              shape = RoundedCornerShape(14.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = bio.heartPulse,
                  contentColor = Color.White,
                ),
              contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
              Icon(imageVector = Icons.Rounded.Stop, contentDescription = null)
              Spacer(modifier = Modifier.width(4.dp))
              Text(text = stringResource(R.string.stop_save_scan))
            }

            OutlinedButton(
              onClick = onReset,
              modifier = Modifier.height(48.dp).testTag("reset_scan_button"),
              shape = RoundedCornerShape(14.dp),
              contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = stringResource(R.string.reset_scan),
              )
            }
          }
        }
      }

      AnimatedVisibility(
        visible = scanState != ScanState.IDLE && targetSeconds > 0,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(200)),
      ) {
        LinearProgressIndicator(
          progress = { progress },
          modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(6.dp).clip(RoundedCornerShape(50)),
          color = bio.spo2Cyan,
          trackColor = MaterialTheme.colorScheme.surfaceVariant,
          strokeCap = StrokeCap.Round,
        )
      }
    }
  }
}

@Composable
private fun VitalMetricsRow(
  snapshot: RppgLiveSnapshot,
  scanState: ScanState,
  calibrationOffset: Float,
  onOpenSpo2Calibrate: () -> Unit,
) {
  val bio = LocalBiometricPalette.current
  val beatTransition = rememberInfiniteTransition(label = "heart_beat")
  val beatDuration =
    snapshot.heartRateBpm?.let { (60_000f / it.coerceIn(45f, 180f)).toInt() / 2 } ?: 450
  val heartScale by
    beatTransition.animateFloat(
      initialValue = 1f,
      targetValue = if (scanState == ScanState.SCANNING && snapshot.heartRateBpm != null) 1.22f else 1.0f,
      animationSpec = infiniteRepeatable(tween(beatDuration, easing = FastOutSlowInEasing), RepeatMode.Reverse),
      label = "heart_scale",
    )

  val breathScale by
    beatTransition.animateFloat(
      initialValue = 0.94f,
      targetValue = if (scanState == ScanState.SCANNING) 1.12f else 1.0f,
      animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
      label = "breath_scale",
    )

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    VitalMetricCard(
      label = stringResource(R.string.metric_heart_rate),
      value = snapshot.heartRateBpm?.let { String.format(Locale.US, "%.0f", it) } ?: "--",
      unit = stringResource(R.string.unit_bpm),
      subText =
        snapshot.hrvMetrics?.let { "HRV ${String.format(Locale.US, "%.0f", it.rmssdMs)}ms" }
          ?: snapshot.activeAlgorithm,
      accentColor = bio.heartPulse,
      icon = Icons.Rounded.Favorite,
      iconScale = heartScale,
      modifier = Modifier.weight(1f),
    )

    VitalMetricCard(
      label = stringResource(R.string.metric_resp_rate),
      value = snapshot.respRateBrpm?.let { String.format(Locale.US, "%.0f", it) } ?: "--",
      unit = stringResource(R.string.unit_brpm),
      subText = "RSA + Baseline",
      accentColor = bio.respMint,
      icon = Icons.Rounded.Air,
      iconScale = breathScale,
      modifier = Modifier.weight(1f),
    )

    VitalMetricCard(
      label = stringResource(R.string.metric_spo2),
      value = snapshot.spo2Percent?.let { String.format(Locale.US, "%.1f", it) } ?: "--",
      unit = stringResource(R.string.unit_percent),
      subText =
        when {
          snapshot.perfusionIndexPct > 0.01f && kotlin.math.abs(calibrationOffset) > 0.05f ->
            String.format(Locale.US, "PI %.2f%% (%+.1f)", snapshot.perfusionIndexPct, calibrationOffset)
          snapshot.perfusionIndexPct > 0.01f ->
            String.format(Locale.US, "PI %.2f%% • Cal", snapshot.perfusionIndexPct)
          kotlin.math.abs(calibrationOffset) > 0.05f ->
            String.format(Locale.US, "Cal %+.1f%%", calibrationOffset)
          else -> "Tap to calibrate"
        },
      accentColor = bio.spo2Cyan,
      icon = Icons.Rounded.Bloodtype,
      iconScale = 1f,
      trailingIcon = Icons.Rounded.Tune,
      onClick = onOpenSpo2Calibrate,
      modifier = Modifier.weight(1f).testTag("spo2_metric_card"),
    )
  }
}

@Composable
private fun VitalMetricCard(
  label: String,
  value: String,
  unit: String,
  subText: String,
  accentColor: Color,
  icon: ImageVector,
  iconScale: Float,
  trailingIcon: ImageVector? = null,
  onClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val borderColor by
    animateColorAsState(
      targetValue =
        if (value != "--") accentColor.copy(alpha = 0.45f)
        else MaterialTheme.colorScheme.outlineVariant,
      animationSpec = tween(250),
      label = "vital_card_border",
    )

  Surface(
    modifier =
      if (onClick != null) modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick)
      else modifier,
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, borderColor),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = accentColor,
          modifier = Modifier.size(16.dp).scale(iconScale),
        )
      }

      Spacer(modifier = Modifier.height(6.dp))

      Row(verticalAlignment = Alignment.Bottom) {
        Text(
          text = value,
          style = MaterialTheme.typography.headlineMedium.merge(TextStyle(fontFeatureSettings = "tnum")),
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
          text = unit,
          style = MaterialTheme.typography.labelSmall,
          color = accentColor,
          modifier = Modifier.padding(bottom = 3.dp),
        )
      }

      Spacer(modifier = Modifier.height(4.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (trailingIcon != null) {
          Icon(
            imageVector = trailingIcon,
            contentDescription = "Calibrate",
            tint = accentColor,
            modifier = Modifier.size(11.dp),
          )
        }
        Text(
          text = subText,
          style = MaterialTheme.typography.labelSmall,
          color = if (trailingIcon != null) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun SaveSessionTagDialog(
  initialTag: SessionTag,
  onDismiss: () -> Unit,
  onDiscard: () -> Unit,
  onConfirmSave: (SessionTag, String) -> Unit,
) {
  var chosenTag by remember { mutableStateOf(initialTag) }
  var notes by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Save Biometric Scan") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "Tag context for accurate trend comparison:",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(SessionTag.entries) { tag ->
            FilterChip(
              selected = chosenTag == tag,
              onClick = { chosenTag = tag },
              label = { Text(tag.label) },
            )
          }
        }
        OutlinedTextField(
          value = notes,
          onValueChange = { notes = it.take(140) },
          label = { Text("Optional notes (e.g. after coffee, post-run)") },
          singleLine = false,
          maxLines = 2,
          modifier = Modifier.fillMaxWidth().testTag("session_notes_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirmSave(chosenTag, notes) },
        modifier = Modifier.testTag("confirm_save_scan_button"),
      ) {
        Text("Save Session")
      }
    },
    dismissButton = {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = onDiscard) {
          Text("Discard", color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = onDismiss) {
          Text("Cancel")
        }
      }
    },
  )
}

@Composable
private fun Spo2CalibrationDialog(
  currentEstimate: Float?,
  currentOffset: Float,
  onDismiss: () -> Unit,
  onCalibrateReference: (Float) -> Unit,
  onReset: () -> Unit,
) {
  var refText by remember {
    mutableStateOf(
      currentEstimate?.let { String.format(Locale.US, "%.1f", it) } ?: "98.0"
    )
  }
  val parsed = refText.toFloatOrNull()
  val isValid = parsed != null && parsed in 85f..100f

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Calibrate SpO2 Reference") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "Enter a concurrent reading from a dedicated fingertip pulse oximeter (85–100%) to align the optical Ratio-of-Ratios baseline. Current offset: ${String.format(Locale.US, "%+.1f%%", currentOffset)}.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = refText,
          onValueChange = { refText = it },
          label = { Text("Reference Pulse Oximeter SpO2 (%)") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          isError = refText.isNotBlank() && !isValid,
          modifier = Modifier.fillMaxWidth().testTag("spo2_reference_input"),
        )
      }
    },
    confirmButton = {
      Button(
        enabled = isValid,
        onClick = { parsed?.let(onCalibrateReference) },
        modifier = Modifier.testTag("confirm_spo2_calibrate"),
      ) {
        Text("Apply Calibration")
      }
    },
    dismissButton = {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (kotlin.math.abs(currentOffset) > 0.05f) {
          TextButton(onClick = onReset) { Text("Reset") }
        }
        TextButton(onClick = onDismiss) { Text("Cancel") }
      }
    },
  )
}

@Composable
private fun WellnessInfoToggle(expanded: Boolean, onToggle: () -> Unit) {
  Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onToggle),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Outlined.Info,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = stringResource(R.string.wellness_disclaimer_title),
          style = MaterialTheme.typography.labelLarge,
        )
      }
      AnimatedVisibility(visible = expanded) {
        Text(
          text = stringResource(R.string.wellness_disclaimer_body),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 6.dp),
        )
      }
    }
  }
}

@Composable
private fun CameraPermissionOnboarding(
  deniedOnce: Boolean,
  onRequestPermission: () -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier.fillMaxSize().padding(20.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large),
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.surface,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      tonalElevation = 2.dp,
    ) {
      Column(
        modifier = Modifier.padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Image(
          painter = painterResource(id = R.drawable.img_rppg_banner),
          contentDescription = "PulseLens optical rPPG illustration",
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxWidth().height(170.dp).clip(MaterialTheme.shapes.medium),
        )

        Text(
          text = stringResource(R.string.camera_permission_title),
          style = MaterialTheme.typography.titleLarge,
        )

        Text(
          text =
            if (deniedOnce) stringResource(R.string.camera_permission_denied)
            else stringResource(R.string.camera_permission_body),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Button(
            onClick = onRequestPermission,
            modifier = Modifier.weight(1f).height(48.dp).testTag("enable_camera_button"),
            shape = RoundedCornerShape(14.dp),
          ) {
            Icon(imageVector = Icons.Rounded.CameraAlt, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.camera_permission_cta))
          }

          if (deniedOnce) {
            OutlinedButton(
              onClick = onOpenSettings,
              modifier = Modifier.height(48.dp).testTag("open_settings_button"),
              shape = RoundedCornerShape(14.dp),
            ) {
              Text(text = stringResource(R.string.open_app_settings))
            }
          }
        }
      }
    }
  }
}
