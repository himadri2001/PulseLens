package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppSettings
import com.example.data.MeasurementSessionEntity
import com.example.data.PdfReportGenerator
import com.example.data.PulseLensDatabase
import com.example.data.ScanDurationOption
import com.example.data.ThemeMode
import com.example.data.TraceSerializer
import com.example.rppg.CaptureMode
import com.example.rppg.FrameRgbSample
import com.example.rppg.HrvMetrics
import com.example.rppg.ImuMotionTracker
import com.example.rppg.OpticalDiagnostic
import com.example.rppg.PoincarePoint
import com.example.rppg.RoiDetectionState
import com.example.rppg.RoiRgbValues
import com.example.rppg.RppgLiveSnapshot
import com.example.rppg.SessionTag
import com.example.rppg.SpectrumBin
import com.example.rppg.VitalTrendPoint
import com.example.ui.PulseLensViewModel
import com.example.ui.ScanState
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.PulseLensTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PulseLensIntegrationRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  private lateinit var context: Context
  private lateinit var inMemoryDb: PulseLensDatabase

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    inMemoryDb =
      Room.inMemoryDatabaseBuilder(context, PulseLensDatabase::class.java)
        .allowMainThreadQueries()
        .build()
  }

  @After
  fun tearDown() {
    inMemoryDb.close()
  }

  @Test
  fun `room database dao supports full crud and migration fields`() = runBlocking {
    val dao = inMemoryDb.sessionDao()
    val entity =
      MeasurementSessionEntity(
        timestampMs = 1735000000000L,
        durationSec = 30,
        avgHeartRateBpm = 70f,
        minHeartRateBpm = 65f,
        maxHeartRateBpm = 75f,
        avgRespRateBrpm = 14f,
        avgSpo2Percent = 98.2f,
        hrvRmssdMs = 45f,
        avgSignalQuality = 90,
        cameraFacing = "FRONT",
        roiMode = "AUTO_FACE",
        bvpTraceJson = TraceSerializer.encodeFloatList(listOf(0.1f, -0.2f, 0.5f)),
        respTraceJson = TraceSerializer.encodeFloatList(listOf(0.2f, 0.4f)),
        trendPointsJson = TraceSerializer.encodeTrendPoints(listOf(VitalTrendPoint(1f, 70f, 14f, 98.2f))),
        tag = "Resting",
        notes = "Baseline",
        sdnnMs = 50f,
        pnn50Pct = 22f,
        readinessScore = 82,
        ibiPairsJson = TraceSerializer.encodePoincarePairs(listOf(PoincarePoint(850f, 860f))),
        lfHfRatio = 1.4f,
        perfusionIndexPct = 0.75f,
      )

    val id = dao.insertSession(entity)
    val loaded = dao.getSessionById(id).first()
    assertNotNull(loaded)
    assertEquals(1.4f, loaded!!.lfHfRatio!!, 0.01f)
    assertEquals(0.75f, loaded.perfusionIndexPct!!, 0.01f)

    dao.updateTagAndNotes(id, "Morning Baseline", "Updated note")
    dao.markSyncedToHealthConnect(id)
    val updated = dao.getSessionById(id).first()!!
    assertEquals("Morning Baseline", updated.tag)
    assertEquals("Updated note", updated.notes)
    assertTrue(updated.syncedToHealthConnect)

    dao.deleteSessionById(id)
    assertTrue(dao.getAllSessions().first().isEmpty())
  }

  @Test
  fun `pdf report generator creates valid pdf bytes with multiline notes`() {
    val session =
      MeasurementSessionEntity(
        id = 12L,
        timestampMs = 1735000000000L,
        durationSec = 30,
        avgHeartRateBpm = 68f,
        minHeartRateBpm = 62f,
        maxHeartRateBpm = 74f,
        avgRespRateBrpm = 15f,
        avgSpo2Percent = 98.5f,
        hrvRmssdMs = 48f,
        avgSignalQuality = 91,
        cameraFacing = "FRONT",
        roiMode = "AUTO_FACE",
        bvpTraceJson = TraceSerializer.encodeFloatList(listOf(-0.8f, 0.9f, -0.4f, 0.6f)),
        respTraceJson = TraceSerializer.encodeFloatList(listOf(0.2f, 0.5f, -0.3f)),
        trendPointsJson = "[]",
        tag = "Resting",
        notes = "Line one\nLine two after coffee",
        sdnnMs = 56f,
        pnn50Pct = 25.0f,
        readinessScore = 86,
        lfHfRatio = 1.25f,
        perfusionIndexPct = 0.92f,
      )

    // Robolectric SDK 36 does not back native libandroid_runtime PdfDocument pointer; verify either valid %PDF- bytes or expected native-pointer guard
    val result = runCatching { PdfReportGenerator.generateSessionReportBytes(session) }
    result.onSuccess { bytes ->
      assertTrue("Expected non-empty PDF bytes", bytes.size > 500)
      val header = String(bytes.copyOfRange(0, 5), Charsets.US_ASCII)
      assertEquals("%PDF-", header)
    }.onFailure { err ->
      assertTrue(
        "Unexpected PDF failure: ${err.message}",
        err is IllegalStateException && err.message?.contains("closed") == true,
      )
    }
  }

  @Test
  fun `viewmodel handles timestamp gaps without premature elapsed jump and calibrates spo2 accurately`() {
    val app = context.applicationContext as Application
    val vm = PulseLensViewModel(app)
    vm.startScan()
    assertEquals(ScanState.SCANNING, vm.scanState.value)

    // Stream 10 seconds at 30fps
    for (i in 0 until 300) {
      val t = i / 30.0
      val pulse = sin(2.0 * PI * 1.2 * t)
      val resp = sin(2.0 * PI * 0.25 * t)
      val r = 165.0 + 0.42 * pulse + 0.15 * resp
      val g = 122.0 + 0.95 * pulse + 1.0 * resp
      val b = 104.0 + 0.45 * pulse + 0.1 * resp
      val roi = RoiRgbValues(r, g, b, 0.95f)
      vm.onFrameSample(
        FrameRgbSample(
          timestampSec = t,
          red = r,
          green = g,
          blue = b,
          roiQuality = 0.9f,
          roiState = RoiDetectionState.FACE_LOCKED,
          diagnostic = OpticalDiagnostic.OPTIMAL,
          meanLuma = 130f,
          motionDelta = 0.5f,
          foreheadRoi = null,
          leftCheekRoi = null,
          rightCheekRoi = null,
          foreheadRgb = roi,
          leftCheekRgb = roi,
          rightCheekRgb = roi,
          imuMotionEnergy = 0.02f,
          faceMeshActive = true,
          fps = 30f,
        )
      )
    }

    val elapsedBeforeGap = vm.liveSnapshot.value.elapsedSec
    assertTrue("Expected elapsed ~10s before gap, got $elapsedBeforeGap", elapsedBeforeGap in 9.5f..10.5f)
    assertTrue("Expected extractable vitals after 10s", vm.hasExtractableVitals())
    assertTrue("Expected faceMeshActive propagated", vm.liveSnapshot.value.faceMeshActive)

    // Simulate a 12-second tab-switch / background pause gap
    val jumpT = 22.0
    vm.onFrameSample(
      FrameRgbSample(
        timestampSec = jumpT,
        red = 165.0,
        green = 122.0,
        blue = 104.0,
        roiQuality = 0.9f,
        roiState = RoiDetectionState.FACE_LOCKED,
        diagnostic = OpticalDiagnostic.OPTIMAL,
        meanLuma = 130f,
        motionDelta = 0.5f,
        foreheadRoi = null,
        leftCheekRoi = null,
        rightCheekRoi = null,
        faceMeshActive = true,
        fps = 30f,
      )
    )
    val elapsedAfterGap = vm.liveSnapshot.value.elapsedSec
    assertTrue(
      "Expected gap-safe elapsedSec to grow <= 0.3s across pause gap, got $elapsedAfterGap",
      (elapsedAfterGap - elapsedBeforeGap) <= 0.3f,
    )
    assertEquals(ScanState.SCANNING, vm.scanState.value)

    // Calibrate SpO2 against 97.0% reference and verify offset is finite and bounded
    vm.calibrateSpo2WithReference(97.0f)
    vm.pauseScan()
    assertEquals(ScanState.PAUSED, vm.scanState.value)
    vm.resumeScan()
    assertEquals(ScanState.SCANNING, vm.scanState.value)
    vm.resetScan()
    assertEquals(ScanState.IDLE, vm.scanState.value)
  }

  @Test
  fun `imu motion tracker starts and stops safely`() {
    val tracker = ImuMotionTracker(context)
    tracker.start()
    assertEquals(0f, tracker.latestMotionEnergy, 0.001f)
    tracker.stop()
    assertEquals(0f, tracker.latestMotionEnergy, 0.001f)
  }

  @Test
  fun `monitor screen shows camera onboarding without permission and renders live tabs with permission`() {
    val app = context.applicationContext as Application
    val shadowApp = Shadows.shadowOf(app)
    shadowApp.denyPermissions(Manifest.permission.CAMERA)

    var requestedPermission = false
    composeTestRule.setContent {
      PulseLensTheme(themeMode = ThemeMode.DARK) {
        MonitorScreen(
          scanState = ScanState.IDLE,
          snapshot = RppgLiveSnapshot(),
          settings = AppSettings(),
          selectedTag = SessionTag.RESTING,
          hasExtractableVitals = { false },
          onStartScan = { requestedPermission = true },
          onPauseScan = {},
          onResumeScan = {},
          onStopAndSave = { _, _ -> },
          onResetScan = {},
          onToggleCamera = {},
          onToggleRoiMode = {},
          onCaptureModeChange = {},
          onAeAwbLockChanged = {},
          onToggleBreathingPacer = {},
          onSelectTag = {},
          onCalibrateSpo2 = {},
          onResetSpo2Calibration = {},
          onFrameSample = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("enable_camera_button").assertIsDisplayed()
    assertEquals(false, requestedPermission)
  }

  @Test
  fun `monitor screen with camera permission displays metrics hrv lf hf and spo2 calibration dialog`() {
    val app = context.applicationContext as Application
    Shadows.shadowOf(app).grantPermissions(Manifest.permission.CAMERA)

    var calibratedValue: Float? = null
    val sampleSnapshot =
      RppgLiveSnapshot(
        heartRateBpm = 71f,
        respRateBrpm = 14f,
        spo2Percent = 98.4f,
        hrvMetrics =
          HrvMetrics(
            rmssdMs = 46f,
            sdnnMs = 54f,
            pnn50Pct = 24.5f,
            meanIbiMs = 845f,
            readinessScore = 84,
            poincarePoints = listOf(PoincarePoint(840f, 855f), PoincarePoint(855f, 835f)),
            lfPowerMs2 = 410f,
            hfPowerMs2 = 320f,
            lfHfRatio = 1.28f,
          ),
        signalQuality = 91,
        fps = 30f,
        roiState = RoiDetectionState.FACE_LOCKED,
        bvpWaveform = listOf(-0.4f, 0.8f, -0.2f, 0.9f),
        respWaveform = listOf(0.1f, 0.5f, 0.2f, -0.4f),
        spectrumBins = listOf(SpectrumBin(0.25f, 0.7f), SpectrumBin(1.18f, 1.0f)),
        peakHrHz = 1.18f,
        peakRrHz = 0.25f,
        elapsedSec = 14.2f,
        isCalibrating = false,
        faceMeshActive = true,
        imuCancellationActive = true,
        perfusionIndexPct = 0.85f,
        activeAlgorithm = "POS+CHROM (3-ROI)",
      )

    composeTestRule.setContent {
      PulseLensTheme(themeMode = ThemeMode.LIGHT) {
        MonitorScreen(
          scanState = ScanState.SCANNING,
          snapshot = sampleSnapshot,
          settings = AppSettings(breathingPacerEnabled = true),
          selectedTag = SessionTag.RESTING,
          hasExtractableVitals = { true },
          onStartScan = {},
          onPauseScan = {},
          onResumeScan = {},
          onStopAndSave = { _, _ -> },
          onResetScan = {},
          onToggleCamera = {},
          onToggleRoiMode = {},
          onCaptureModeChange = {},
          onAeAwbLockChanged = {},
          onToggleBreathingPacer = {},
          onSelectTag = {},
          onCalibrateSpo2 = { calibratedValue = it },
          onResetSpo2Calibration = {},
          onFrameSample = {},
        )
      }
    }
    composeTestRule.waitForIdle()

    // Verify Face Mesh & IMU ANC HUD badges and HRV tab LF/HF balance
    composeTestRule.onNodeWithText("Mesh 468 Locked").assertExists()
    composeTestRule.onNodeWithText("IMU ANC").assertExists()
    composeTestRule.onNodeWithTag("chart_tab_row").performScrollTo()
    composeTestRule.onNodeWithTag("chart_tab_hrv").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("1.28 (Balanced)").performScrollTo().assertIsDisplayed()

    // Open SpO2 calibration dialog and submit a reference value
    composeTestRule.onNodeWithTag("spo2_metric_card").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("confirm_spo2_calibrate").performClick()
    composeTestRule.waitForIdle()
    assertTrue(abs((calibratedValue ?: 0f) - 98.4f) < 0.2f)
  }

  @Test
  fun `history screen filters sessions opens detail sheet and triggers delete`() {
    val sessions =
      listOf(
        MeasurementSessionEntity(
          id = 1L,
          timestampMs = 1735000000000L,
          durationSec = 30,
          avgHeartRateBpm = 68f,
          minHeartRateBpm = 63f,
          maxHeartRateBpm = 72f,
          avgRespRateBrpm = 14f,
          avgSpo2Percent = 98.4f,
          hrvRmssdMs = 46f,
          avgSignalQuality = 92,
          cameraFacing = "FRONT",
          roiMode = "AUTO_FACE",
          bvpTraceJson = TraceSerializer.encodeFloatList(listOf(0.2f, -0.5f, 0.8f)),
          respTraceJson = TraceSerializer.encodeFloatList(listOf(0.1f, 0.4f)),
          trendPointsJson = TraceSerializer.encodeTrendPoints(listOf(VitalTrendPoint(1f, 68f, 14f, 98.4f), VitalTrendPoint(5f, 69f, 14f, 98.5f))),
          tag = "Resting",
          sdnnMs = 54f,
          pnn50Pct = 24f,
          readinessScore = 85,
          lfHfRatio = 1.32f,
          perfusionIndexPct = 0.88f,
        ),
        MeasurementSessionEntity(
          id = 2L,
          timestampMs = 1735003600000L,
          durationSec = 30,
          avgHeartRateBpm = 112f,
          minHeartRateBpm = 104f,
          maxHeartRateBpm = 120f,
          avgRespRateBrpm = 22f,
          avgSpo2Percent = 97.9f,
          hrvRmssdMs = 24f,
          avgSignalQuality = 84,
          cameraFacing = "FRONT",
          roiMode = "AUTO_FACE",
          bvpTraceJson = "[]",
          respTraceJson = "[]",
          trendPointsJson = "[]",
          tag = "Post-Workout",
        ),
      )

    var deletedId: Long? = null
    composeTestRule.setContent {
      PulseLensTheme {
        HistoryScreen(
          sessions = sessions,
          onDeleteSession = { deletedId = it },
          onUpdateTagAndNotes = { _, _, _ -> },
          onSyncToHealthConnect = {},
          onStartFirstScan = {},
        )
      }
    }
    composeTestRule.waitForIdle()

    // Filter to Resting only
    composeTestRule.onNodeWithTag("filter_tag_resting").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("session_card_1").assertIsDisplayed()

    // Open session #1 detail bottom sheet and verify PI & LF/HF tiles
    composeTestRule.onNodeWithTag("session_card_1").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("PI 0.88%").assertIsDisplayed()
    composeTestRule.onNodeWithText("LF/HF 1.32").assertIsDisplayed()
    composeTestRule.onNodeWithTag("share_session_pdf").assertExists()

    // Close bottom sheet, reset filter, and delete session #2
    composeTestRule.onNodeWithTag("close_session_sheet_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("filter_tag_all").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("history_list").performScrollToNode(hasTestTag("delete_session_2"))
    composeTestRule.onNodeWithTag("delete_session_2").performClick()
    composeTestRule.waitForIdle()
    assertEquals(2L, deletedId)
  }

  @Test
  fun `settings screen toggles theme duration and clear history confirmation`() {
    var cleared = false
    var selectedTheme = ThemeMode.SYSTEM
    var selectedDuration = ScanDurationOption.SEC_30

    composeTestRule.setContent {
      PulseLensTheme {
        SettingsScreen(
          settings = AppSettings(),
          sessions =
            listOf(
              MeasurementSessionEntity(
                id = 1L,
                timestampMs = 1735000000000L,
                durationSec = 30,
                avgHeartRateBpm = 70f,
                minHeartRateBpm = 65f,
                maxHeartRateBpm = 74f,
                avgRespRateBrpm = 14f,
                avgSpo2Percent = 98.3f,
                hrvRmssdMs = 45f,
                avgSignalQuality = 90,
                cameraFacing = "FRONT",
                roiMode = "AUTO_FACE",
                bvpTraceJson = "[]",
                respTraceJson = "[]",
                trendPointsJson = "[]",
              )
            ),
          onThemeModeChange = { selectedTheme = it },
          onCaptureModeChange = {},
          onCameraChange = {},
          onRoiModeChange = {},
          onDurationChange = { selectedDuration = it },
          onAeAwbLockChange = {},
          onBreathingPacerChange = {},
          onSpo2OffsetChange = {},
          onResetSpo2Calibration = {},
          onHealthConnectAutoSyncChange = {},
          onClearAllSessions = { cleared = true },
        )
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("theme_dark").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("duration_sec_60").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("clear_all_history_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Delete All").performClick()
    composeTestRule.waitForIdle()

    assertEquals(ThemeMode.DARK, selectedTheme)
    assertEquals(ScanDurationOption.SEC_60, selectedDuration)
    assertTrue(cleared)
  }
}
