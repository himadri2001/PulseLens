package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.rppg.CaptureMode
import com.example.rppg.RoiTrackingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "pulselens_settings")

enum class ThemeMode {
  SYSTEM,
  DARK,
  LIGHT,
}

enum class ScanDurationOption(val seconds: Int, val label: String) {
  SEC_15(15, "15s Quick"),
  SEC_30(30, "30s Optimal"),
  SEC_60(60, "60s Extended"),
  CONTINUOUS(0, "Continuous"),
}

data class AppSettings(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val useFrontCamera: Boolean = true,
  val roiTrackingMode: RoiTrackingMode = RoiTrackingMode.AUTO_FACE,
  val captureMode: CaptureMode = CaptureMode.FACIAL_RPPG,
  val targetDuration: ScanDurationOption = ScanDurationOption.SEC_30,
  val aeAwbLockEnabled: Boolean = true,
  val breathingPacerEnabled: Boolean = false,
  val spo2CalibrationOffset: Float = 0f,
  val healthConnectAutoSync: Boolean = false,
)

class SettingsDataStore(private val context: Context) {
  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val USE_FRONT_CAMERA = booleanPreferencesKey("use_front_camera")
    val ROI_MODE = stringPreferencesKey("roi_mode")
    val CAPTURE_MODE = stringPreferencesKey("capture_mode")
    val TARGET_DURATION = stringPreferencesKey("target_duration")
    val AE_AWB_LOCK = booleanPreferencesKey("ae_awb_lock")
    val BREATHING_PACER = booleanPreferencesKey("breathing_pacer")
    val SPO2_CAL_OFFSET = floatPreferencesKey("spo2_cal_offset")
    val HC_AUTO_SYNC = booleanPreferencesKey("hc_auto_sync")
  }

  val settingsFlow: Flow<AppSettings> =
    context.dataStore.data.map { prefs ->
      val theme =
        prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
          ?: ThemeMode.SYSTEM
      val front = prefs[Keys.USE_FRONT_CAMERA] ?: true
      val roi =
        prefs[Keys.ROI_MODE]?.let { runCatching { RoiTrackingMode.valueOf(it) }.getOrNull() }
          ?: RoiTrackingMode.AUTO_FACE
      val capture =
        prefs[Keys.CAPTURE_MODE]?.let { runCatching { CaptureMode.valueOf(it) }.getOrNull() }
          ?: CaptureMode.FACIAL_RPPG
      val duration =
        prefs[Keys.TARGET_DURATION]?.let {
          runCatching { ScanDurationOption.valueOf(it) }.getOrNull()
        } ?: ScanDurationOption.SEC_30
      val aeAwbLock = prefs[Keys.AE_AWB_LOCK] ?: true
      val breathingPacer = prefs[Keys.BREATHING_PACER] ?: false
      val spo2Offset = prefs[Keys.SPO2_CAL_OFFSET] ?: 0f
      val hcAutoSync = prefs[Keys.HC_AUTO_SYNC] ?: false

      AppSettings(
        themeMode = theme,
        useFrontCamera = front,
        roiTrackingMode = roi,
        captureMode = capture,
        targetDuration = duration,
        aeAwbLockEnabled = aeAwbLock,
        breathingPacerEnabled = breathingPacer,
        spo2CalibrationOffset = spo2Offset,
        healthConnectAutoSync = hcAutoSync,
      )
    }

  suspend fun setThemeMode(mode: ThemeMode) {
    context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun setUseFrontCamera(useFront: Boolean) {
    context.dataStore.edit { it[Keys.USE_FRONT_CAMERA] = useFront }
  }

  suspend fun setRoiTrackingMode(mode: RoiTrackingMode) {
    context.dataStore.edit { it[Keys.ROI_MODE] = mode.name }
  }

  suspend fun setCaptureMode(mode: CaptureMode) {
    context.dataStore.edit {
      it[Keys.CAPTURE_MODE] = mode.name
      // Fingertip contact PPG uses rear camera + torch
      if (mode == CaptureMode.CONTACT_FINGERTIP_PPG) {
        it[Keys.USE_FRONT_CAMERA] = false
      }
    }
  }

  suspend fun setTargetDuration(option: ScanDurationOption) {
    context.dataStore.edit { it[Keys.TARGET_DURATION] = option.name }
  }

  suspend fun setAeAwbLockEnabled(enabled: Boolean) {
    context.dataStore.edit { it[Keys.AE_AWB_LOCK] = enabled }
  }

  suspend fun setBreathingPacerEnabled(enabled: Boolean) {
    context.dataStore.edit { it[Keys.BREATHING_PACER] = enabled }
  }

  suspend fun setSpo2CalibrationOffset(offset: Float) {
    context.dataStore.edit { it[Keys.SPO2_CAL_OFFSET] = offset.coerceIn(-8f, 8f) }
  }

  suspend fun setHealthConnectAutoSync(enabled: Boolean) {
    context.dataStore.edit { it[Keys.HC_AUTO_SYNC] = enabled }
  }
}
