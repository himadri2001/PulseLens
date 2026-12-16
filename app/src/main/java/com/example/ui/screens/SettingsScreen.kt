package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.SettingsBrightness
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import com.example.R
import com.example.data.AppSettings
import com.example.data.BiometricExporter
import com.example.data.HealthConnectAvailability
import com.example.data.HealthConnectManager
import com.example.data.MeasurementSessionEntity
import com.example.data.ScanDurationOption
import com.example.data.ThemeMode
import com.example.rppg.CaptureMode
import com.example.rppg.RoiTrackingMode
import com.example.ui.theme.LocalBiometricPalette
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  settings: AppSettings,
  sessions: List<MeasurementSessionEntity>,
  onThemeModeChange: (ThemeMode) -> Unit,
  onCaptureModeChange: (CaptureMode) -> Unit,
  onCameraChange: (Boolean) -> Unit,
  onRoiModeChange: (RoiTrackingMode) -> Unit,
  onDurationChange: (ScanDurationOption) -> Unit,
  onAeAwbLockChange: (Boolean) -> Unit,
  onBreathingPacerChange: (Boolean) -> Unit,
  onSpo2OffsetChange: (Float) -> Unit,
  onResetSpo2Calibration: () -> Unit,
  onHealthConnectAutoSyncChange: (Boolean) -> Unit,
  onClearAllSessions: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val bio = LocalBiometricPalette.current
  var showClearConfirm by remember { mutableStateOf(false) }
  var pendingSaveContent by remember { mutableStateOf<String?>(null) }

  val hcAvailability = remember { HealthConnectManager.getAvailability(context) }
  var hcPermissionsGranted by remember { mutableStateOf(false) }
  var sliderOffset by remember(settings.spo2CalibrationOffset) {
    mutableFloatStateOf(settings.spo2CalibrationOffset)
  }

  LaunchedEffect(hcAvailability) {
    if (hcAvailability == HealthConnectAvailability.AVAILABLE) {
      hcPermissionsGranted = HealthConnectManager.hasAllPermissions(context)
    }
  }

  val hcPermissionLauncher =
    rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
      hcPermissionsGranted = granted.containsAll(HealthConnectManager.requiredPermissions)
      val msg =
        if (hcPermissionsGranted) "Health Connect permissions granted"
        else "Health Connect permissions not granted"
      Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

  val saveDocumentLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
      val content = pendingSaveContent
      pendingSaveContent = null
      if (uri != null && content != null) {
        BiometricExporter.writeToUri(context, uri, content)
          .onSuccess { Toast.makeText(context, "Export saved", Toast.LENGTH_SHORT).show() }
          .onFailure { Toast.makeText(context, "Save failed: ${it.message}", Toast.LENGTH_SHORT).show() }
      }
    }

  Column(
    modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Text(text = stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium)

    // Appearance / Dark Mode
    SettingsSectionCard(title = stringResource(R.string.theme_section)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        val options =
          listOf(
            Triple(ThemeMode.SYSTEM, stringResource(R.string.theme_system), Icons.Outlined.SettingsBrightness),
            Triple(ThemeMode.DARK, stringResource(R.string.theme_dark), Icons.Outlined.DarkMode),
            Triple(ThemeMode.LIGHT, stringResource(R.string.theme_light), Icons.Outlined.LightMode),
          )
        options.forEach { (mode, label, icon) ->
          FilterChip(
            selected = settings.themeMode == mode,
            onClick = { onThemeModeChange(mode) },
            label = { Text(label) },
            leadingIcon = { Icon(imageVector = icon, contentDescription = null) },
            modifier = Modifier.weight(1f).height(48.dp).testTag("theme_${mode.name.lowercase()}"),
          )
        }
      }
    }

    // Optical Sensor & Capture Configuration
    SettingsSectionCard(title = "Optical Sensor & Scan") {
      Text(
        text = "Capture Mode",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = settings.captureMode == CaptureMode.FACIAL_RPPG,
          onClick = { onCaptureModeChange(CaptureMode.FACIAL_RPPG) },
          label = { Text(stringResource(R.string.mode_facial_rppg)) },
          leadingIcon = { Icon(imageVector = Icons.Rounded.FaceRetouchingNatural, contentDescription = null) },
          modifier = Modifier.weight(1f).height(48.dp).testTag("settings_mode_facial"),
        )
        FilterChip(
          selected = settings.captureMode == CaptureMode.CONTACT_FINGERTIP_PPG,
          onClick = { onCaptureModeChange(CaptureMode.CONTACT_FINGERTIP_PPG) },
          label = { Text(stringResource(R.string.mode_fingertip_ppg)) },
          leadingIcon = { Icon(imageVector = Icons.Rounded.Fingerprint, contentDescription = null) },
          modifier = Modifier.weight(1f).height(48.dp).testTag("settings_mode_fingertip"),
        )
      }

      if (settings.captureMode == CaptureMode.FACIAL_RPPG) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "Default Camera Lens",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = settings.useFrontCamera,
            onClick = { onCameraChange(true) },
            label = { Text("Front (Selfie)") },
            leadingIcon = { Icon(imageVector = Icons.Rounded.Cameraswitch, contentDescription = null) },
            modifier = Modifier.weight(1f).height(48.dp).testTag("camera_front_chip"),
          )
          FilterChip(
            selected = !settings.useFrontCamera,
            onClick = { onCameraChange(false) },
            label = { Text("Back Camera") },
            leadingIcon = { Icon(imageVector = Icons.Rounded.Cameraswitch, contentDescription = null) },
            modifier = Modifier.weight(1f).height(48.dp).testTag("camera_back_chip"),
          )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "Region of Interest (ROI) Extraction",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = settings.roiTrackingMode == RoiTrackingMode.AUTO_FACE,
            onClick = { onRoiModeChange(RoiTrackingMode.AUTO_FACE) },
            label = { Text("Auto Face Lock") },
            leadingIcon = { Icon(imageVector = Icons.Rounded.FaceRetouchingNatural, contentDescription = null) },
            modifier = Modifier.weight(1f).height(48.dp).testTag("roi_auto_chip"),
          )
          FilterChip(
            selected = settings.roiTrackingMode == RoiTrackingMode.CENTER_GUIDE,
            onClick = { onRoiModeChange(RoiTrackingMode.CENTER_GUIDE) },
            label = { Text("Center ROI") },
            leadingIcon = { Icon(imageVector = Icons.Rounded.CenterFocusStrong, contentDescription = null) },
            modifier = Modifier.weight(1f).height(48.dp).testTag("roi_center_chip"),
          )
        }
      }

      SettingsToggleRow(
        title = "Lock AE & AWB During Scan",
        subtitle = "Prevents auto-exposure and white-balance drift from distorting pulse waves",
        checked = settings.aeAwbLockEnabled,
        onCheckedChange = onAeAwbLockChange,
        testTag = "switch_ae_awb_lock",
      )

      SettingsToggleRow(
        title = "Guided Breathing Pacer",
        subtitle = "Show 6 BrPM rhythmic inhale/exhale overlay during measurements",
        checked = settings.breathingPacerEnabled,
        onCheckedChange = onBreathingPacerChange,
        testTag = "switch_breathing_pacer",
      )

      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = "Target Scan Duration",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        ScanDurationOption.entries.forEach { option ->
          FilterChip(
            selected = settings.targetDuration == option,
            onClick = { onDurationChange(option) },
            label = { Text(option.label) },
            modifier = Modifier.height(48.dp).testTag("duration_${option.name.lowercase()}"),
          )
        }
      }
    }

    // SpO2 Reference Calibration
    SettingsSectionCard(title = "SpO2 Reference Calibration") {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Offset: ${String.format(Locale.US, "%+.1f%%", sliderOffset)}",
          style = MaterialTheme.typography.titleSmall,
          color = bio.spo2Cyan,
        )
        if (kotlin.math.abs(settings.spo2CalibrationOffset) > 0.05f) {
          TextButton(onClick = onResetSpo2Calibration) { Text("Reset to 0.0%") }
        }
      }
      Slider(
        value = sliderOffset,
        onValueChange = { raw ->
          sliderOffset = (raw * 2f).roundToInt() / 2f
        },
        onValueChangeFinished = {
          onSpo2OffsetChange(sliderOffset)
        },
        valueRange = -8f..8f,
        steps = 31,
        modifier = Modifier.fillMaxWidth().testTag("spo2_offset_slider"),
      )
      Text(
        text = "Adjusts the optical Ratio-of-Ratios SpO2 baseline against a reference pulse oximeter (-8.0% to +8.0%).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    // Health Connect Ecosystem Sync
    SettingsSectionCard(title = "Android Health Connect") {
      when (hcAvailability) {
        HealthConnectAvailability.AVAILABLE -> {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector =
                  if (hcPermissionsGranted) Icons.Rounded.CheckCircle
                  else Icons.Rounded.HealthAndSafety,
                contentDescription = null,
                tint = if (hcPermissionsGranted) bio.signalGood else MaterialTheme.colorScheme.primary,
              )
              Text(
                text =
                  if (hcPermissionsGranted) "Connected — HR, Resp. Rate & SpO2 enabled"
                  else "Permission required to write vitals",
                style = MaterialTheme.typography.bodyMedium,
              )
            }
          }

          if (!hcPermissionsGranted) {
            FilledTonalButton(
              onClick = { hcPermissionLauncher.launch(HealthConnectManager.requiredPermissions) },
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("grant_hc_permissions_button"),
              shape = RoundedCornerShape(12.dp),
            ) {
              Icon(imageVector = Icons.Rounded.HealthAndSafety, contentDescription = null)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Grant Health Connect Permissions")
            }
          }

          SettingsToggleRow(
            title = "Auto-Sync Completed Scans",
            subtitle = "Write Heart Rate, Resp. Rate, and SpO2 automatically after saving",
            checked = settings.healthConnectAutoSync,
            onCheckedChange = { wantEnable ->
              if (wantEnable && !hcPermissionsGranted) {
                hcPermissionLauncher.launch(HealthConnectManager.requiredPermissions)
              } else {
                onHealthConnectAutoSyncChange(wantEnable)
              }
            },
            testTag = "switch_hc_auto_sync",
          )
        }
        HealthConnectAvailability.NOT_INSTALLED_OR_UPDATE_REQUIRED -> {
          Text(
            text = "Health Connect provider app is not installed or needs an update on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedButton(
            onClick = {
              val marketUri = Uri.parse("market://details?id=com.google.android.apps.healthdata")
              val webUri = Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata")
              runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, marketUri)) }
                .onFailure { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, webUri)) } }
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp),
          ) {
            Text("Install / Update Health Connect")
          }
        }
        HealthConnectAvailability.UNSUPPORTED -> {
          Text(
            text = "Health Connect is not supported on this Android OS configuration.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    // Export & Local Storage Management
    SettingsSectionCard(title = "Biometric Data Export") {
      Text(
        text = "${sessions.size} scan${if (sessions.size == 1) "" else "s"} stored privately on-device.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = {
            if (sessions.isEmpty()) {
              Toast.makeText(context, "No scans available to export", Toast.LENGTH_SHORT).show()
            } else {
              pendingSaveContent = BiometricExporter.sessionsToCsv(sessions)
              saveDocumentLauncher.launch(BiometricExporter.defaultFileName("pulselens_export", "csv"))
            }
          },
          modifier = Modifier.weight(1f).height(48.dp).testTag("settings_save_csv"),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(imageVector = Icons.Rounded.SaveAlt, contentDescription = null)
          Spacer(modifier = Modifier.width(6.dp))
          Text("Save CSV")
        }

        OutlinedButton(
          onClick = {
            if (sessions.isEmpty()) {
              Toast.makeText(context, "No scans available to export", Toast.LENGTH_SHORT).show()
            } else {
              pendingSaveContent = BiometricExporter.sessionsToJson(sessions)
              saveDocumentLauncher.launch(BiometricExporter.defaultFileName("pulselens_export", "json"))
            }
          },
          modifier = Modifier.weight(1f).height(48.dp).testTag("settings_save_json"),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(imageVector = Icons.Rounded.SaveAlt, contentDescription = null)
          Spacer(modifier = Modifier.width(6.dp))
          Text("Save JSON")
        }
      }

      if (sessions.isNotEmpty()) {
        OutlinedButton(
          onClick = { showClearConfirm = true },
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("clear_all_history_button"),
          shape = RoundedCornerShape(12.dp),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
          Icon(imageVector = Icons.Outlined.DeleteSweep, contentDescription = null)
          Spacer(modifier = Modifier.width(8.dp))
          Text("Clear Saved History")
        }
      }
    }

    // Optical Pipeline & Disclaimer
    SettingsSectionCard(title = stringResource(R.string.wellness_disclaimer_title)) {
      Text(
        text =
          "• Heart Rate, FFT & HRV: 468-point Face Mesh with YCbCr skin masking, multi-ROI POS+CHROM fusion, IMU NLMS motion cancellation, harmonic-suppressed Kalman tracking, and sub-frame RMSSD, SDNN, pNN50, LF/HF, and Poincare analysis.\n" +
            "• Respiratory Rate: Dual-source baseline modulation + beat-to-beat RSA (0.12–0.60 Hz).\n" +
            "• SpO2 Estimate: Perfusion-Index-gated quadratic Ratio-of-Ratios model with pulse oximeter calibration.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = stringResource(R.string.wellness_disclaimer_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    Spacer(modifier = Modifier.height(12.dp))
  }

  if (showClearConfirm) {
    AlertDialog(
      onDismissRequest = { showClearConfirm = false },
      title = { Text("Clear all saved scans?") },
      text = { Text("This permanently deletes all local rPPG scan records from this device.") },
      confirmButton = {
        TextButton(
          onClick = {
            onClearAllSessions()
            showClearConfirm = false
          }
        ) {
          Text("Delete All", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
      },
    )
  }
}

@Composable
private fun SettingsToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  testTag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(text = title, style = MaterialTheme.typography.titleSmall)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(testTag),
    )
  }
}

@Composable
private fun SettingsSectionCard(
  title: String,
  content: @Composable () -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    tonalElevation = 1.dp,
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(text = title, style = MaterialTheme.typography.titleMedium)
      content()
    }
  }
}
