package com.example.ui.components

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.TonemapCurve
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.rppg.CameraRppgAnalyzer
import com.example.rppg.CaptureMode
import com.example.rppg.FrameRgbSample
import com.example.rppg.ImuMotionTracker
import com.example.rppg.NormalizedRect
import com.example.rppg.RoiDetectionState
import com.example.rppg.RoiTrackingMode
import com.example.ui.ScanState
import com.example.ui.theme.LocalBiometricPalette
import java.util.concurrent.Executors

@OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraRppgPreview(
  useFrontCamera: Boolean,
  captureMode: CaptureMode,
  roiTrackingMode: RoiTrackingMode,
  aeAwbLockEnabled: Boolean,
  roiState: RoiDetectionState,
  faceMeshActive: Boolean,
  imuCancellationActive: Boolean,
  foreheadRoi: NormalizedRect?,
  leftCheekRoi: NormalizedRect?,
  rightCheekRoi: NormalizedRect?,
  signalQuality: Int,
  fps: Float,
  scanState: ScanState,
  onToggleCamera: () -> Unit,
  onToggleRoiMode: () -> Unit,
  onAeAwbLockChanged: (Boolean) -> Unit,
  onFrameSample: (FrameRgbSample) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val bio = LocalBiometricPalette.current

  val effectiveFront = captureMode == CaptureMode.FACIAL_RPPG && useFrontCamera
  val currentFront by rememberUpdatedState(effectiveFront)
  val currentMode by rememberUpdatedState(roiTrackingMode)
  val currentCaptureMode by rememberUpdatedState(captureMode)
  val currentCallback by rememberUpdatedState(onFrameSample)

  var boundCamera by remember { mutableStateOf<Camera?>(null) }
  var torchManualOverride by remember { mutableStateOf<Boolean?>(null) }
  var hasFlashUnit by remember { mutableStateOf(false) }

  val imuTracker = remember(context) { ImuMotionTracker(context) }

  val previewView = remember {
    PreviewView(context).apply {
      scaleType = PreviewView.ScaleType.FILL_CENTER
      implementationMode = PreviewView.ImplementationMode.COMPATIBLE
    }
  }
  val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

  DisposableEffect(imuTracker) {
    imuTracker.start()
    onDispose { imuTracker.stop() }
  }

  LaunchedEffect(captureMode, effectiveFront) {
    torchManualOverride = null
  }

  // Control hardware Torch + Camera2 AE/AWB Lock + Fixed FPS + Linear ISP Bypass
  LaunchedEffect(boundCamera, captureMode, scanState, aeAwbLockEnabled, torchManualOverride) {
    val cam = boundCamera ?: return@LaunchedEffect
    val shouldTorchOn =
      if (effectiveFront) false
      else torchManualOverride ?: (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG)

    if (cam.cameraInfo.hasFlashUnit()) {
      runCatching { cam.cameraControl.enableTorch(shouldTorchOn) }
    }

    val isScanning = scanState == ScanState.SCANNING
    val shouldLock = isScanning && aeAwbLockEnabled
    val c2Info = runCatching { Camera2CameraInfo.from(cam.cameraInfo) }.getOrNull()
    val c2Control = runCatching { Camera2CameraControl.from(cam.cameraControl) }.getOrNull()
    if (c2Info == null || c2Control == null) {
      onAeAwbLockChanged(false)
      return@LaunchedEffect
    }

    // Apply core AE/AWB lock first so unsupported ISP overrides never abort locking
    val lockSuccess =
      runCatching {
          val coreOptions =
            CaptureRequestOptions.Builder()
              .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, shouldLock)
              .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, shouldLock)
              .build()
          c2Control.setCaptureRequestOptions(coreOptions)
          true
        }
        .getOrDefault(false)
    onAeAwbLockChanged(lockSuccess && shouldLock)

    // Best-effort fixed 30fps & linear ISP bypass
    runCatching {
      val builder =
        CaptureRequestOptions.Builder()
          .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, shouldLock)
          .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, shouldLock)

      val fpsRanges = c2Info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
      val fixed30 =
        fpsRanges?.firstOrNull { it.lower == 30 && it.upper == 30 }
          ?: fpsRanges?.filter { it.lower == it.upper && it.upper >= 24 }?.maxByOrNull { it.upper }
      if (fixed30 != null) {
        builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(fixed30.lower, fixed30.upper))
      }

      if (shouldLock) {
        val edgeModes = c2Info.getCameraCharacteristic(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
        if (edgeModes?.contains(CaptureRequest.EDGE_MODE_OFF) == true) {
          builder.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
        }
        val nrModes = c2Info.getCameraCharacteristic(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
        if (nrModes?.contains(CaptureRequest.NOISE_REDUCTION_MODE_OFF) == true) {
          builder.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_OFF)
        }
        val tonemapModes = c2Info.getCameraCharacteristic(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)
        if (tonemapModes?.contains(CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE) == true) {
          val linear = floatArrayOf(0f, 0f, 1f, 1f)
          builder.setCaptureRequestOption(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
          builder.setCaptureRequestOption(CaptureRequest.TONEMAP_CURVE, TonemapCurve(linear, linear, linear))
        }
      }

      c2Control.setCaptureRequestOptions(builder.build())
    }
  }

  DisposableEffect(lifecycleOwner, effectiveFront) {
    val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
    val mainExecutor = ContextCompat.getMainExecutor(context)
    var activeAnalyzer: CameraRppgAnalyzer? = null

    val listener = Runnable {
      runCatching {
        val cameraProvider = cameraProviderFuture.get()
        val selector =
          if (effectiveFront) CameraSelector.DEFAULT_FRONT_CAMERA
          else CameraSelector.DEFAULT_BACK_CAMERA

        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }

        @Suppress("DEPRECATION")
        val imageAnalysis =
          ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setTargetResolution(Size(640, 480))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        val analyzer =
          CameraRppgAnalyzer(
            isFrontCameraProvider = { currentFront },
            trackingModeProvider = { currentMode },
            captureModeProvider = { currentCaptureMode },
            imuMotionProvider = { imuTracker.latestMotionEnergy },
            onFrameProcessed = { sample -> currentCallback(sample) },
          )
        activeAnalyzer = analyzer
        imageAnalysis.setAnalyzer(analysisExecutor, analyzer)

        cameraProvider.unbindAll()
        val finalSelector =
          if (cameraProvider.hasCamera(selector)) selector
          else if (cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
            CameraSelector.DEFAULT_BACK_CAMERA
          else CameraSelector.DEFAULT_FRONT_CAMERA

        val camera = cameraProvider.bindToLifecycle(lifecycleOwner, finalSelector, preview, imageAnalysis)
        boundCamera = camera
        hasFlashUnit = camera.cameraInfo.hasFlashUnit()
      }
    }

    cameraProviderFuture.addListener(listener, mainExecutor)

    onDispose {
      runCatching { boundCamera?.cameraControl?.enableTorch(false) }
      boundCamera = null
      activeAnalyzer?.close()
      activeAnalyzer = null
      onAeAwbLockChanged(false)
      runCatching {
        val provider = cameraProviderFuture.get()
        provider.unbindAll()
      }
    }
  }

  DisposableEffect(analysisExecutor) {
    onDispose {
      analysisExecutor.shutdown()
    }
  }

  val statusColor by
    animateColorAsState(
      targetValue =
        when (roiState) {
          RoiDetectionState.FACE_LOCKED, RoiDetectionState.FINGERTIP_LOCKED -> bio.signalGood
          RoiDetectionState.CENTER_ROI -> bio.spo2Cyan
          RoiDetectionState.SEARCHING, RoiDetectionState.FINGERTIP_WAITING -> bio.signalFair
        },
      animationSpec = tween(250),
      label = "roi_status_color",
    )

  val scanTransition = rememberInfiniteTransition(label = "scan_sweep")
  val sweepProgress by
    scanTransition.animateFloat(
      initialValue = 0.15f,
      targetValue = 0.85f,
      animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Reverse),
      label = "sweep_progress",
    )

  val isTorchActive =
    !effectiveFront && hasFlashUnit && (torchManualOverride ?: (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG))

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = Color.Black,
    border = BorderStroke(1.5.dp, statusColor.copy(alpha = 0.6f)),
  ) {
    Box(modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.large)) {
      AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

      Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        fun drawRoiBox(rect: NormalizedRect, boxColor: Color, dashed: Boolean) {
          val l = rect.left * w
          val t = rect.top * h
          val rw = (rect.right - rect.left) * w
          val rh = (rect.bottom - rect.top) * h
          drawRoundRect(
            color = boxColor.copy(alpha = 0.10f),
            topLeft = Offset(l, t),
            size = ComposeSize(rw, rh),
            cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
          )
          drawRoundRect(
            color = boxColor,
            topLeft = Offset(l, t),
            size = ComposeSize(rw, rh),
            cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
            style =
              Stroke(
                width = 2.dp.toPx(),
                pathEffect =
                  if (dashed) PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) else null,
              ),
          )
        }

        if (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG) {
          val radius = minOf(w, h) * 0.28f
          drawCircle(
            color = statusColor.copy(alpha = 0.16f),
            radius = radius,
            center = Offset(w / 2f, h / 2f),
          )
          drawCircle(
            color = statusColor,
            radius = radius,
            center = Offset(w / 2f, h / 2f),
            style = Stroke(width = 2.5.dp.toPx()),
          )
        } else if (roiState == RoiDetectionState.FACE_LOCKED) {
          foreheadRoi?.let { drawRoiBox(it, bio.signalGood, dashed = false) }
          leftCheekRoi?.let { drawRoiBox(it, bio.spo2Cyan, dashed = false) }
          rightCheekRoi?.let { drawRoiBox(it, bio.spo2Cyan, dashed = false) }
        } else {
          val ovalW = w * 0.54f
          val ovalH = h * 0.72f
          val ovalLeft = (w - ovalW) / 2f
          val ovalTop = (h - ovalH) / 2f
          drawOval(
            color = statusColor.copy(alpha = 0.45f),
            topLeft = Offset(ovalLeft, ovalTop),
            size = ComposeSize(ovalW, ovalH),
            style =
              Stroke(
                width = 1.6.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f),
              ),
          )
          foreheadRoi?.let { drawRoiBox(it, statusColor, dashed = true) }
        }

        if (scanState == ScanState.SCANNING && captureMode == CaptureMode.FACIAL_RPPG) {
          val sweepY = h * sweepProgress
          drawLine(
            color = bio.spo2Cyan.copy(alpha = 0.50f),
            start = Offset(w * 0.18f, sweepY),
            end = Offset(w * 0.82f, sweepY),
            strokeWidth = 1.8.dp.toPx(),
          )
        }
      }

      // Top HUD Row
      Row(
        modifier = Modifier.fillMaxWidth().padding(10.dp).align(Alignment.TopCenter),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          modifier = Modifier.weight(1f, fill = false),
          shape = RoundedCornerShape(50),
          color = Color.Black.copy(alpha = 0.65f),
          border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f)),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Surface(modifier = Modifier.size(7.dp), shape = CircleShape, color = statusColor) {}
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text =
                when (roiState) {
                  RoiDetectionState.FACE_LOCKED ->
                    if (faceMeshActive) "Mesh 468 Locked" else stringResource(R.string.status_face_locked)
                  RoiDetectionState.CENTER_ROI -> stringResource(R.string.status_center_roi)
                  RoiDetectionState.SEARCHING -> stringResource(R.string.status_searching_face)
                  RoiDetectionState.FINGERTIP_LOCKED -> stringResource(R.string.status_fingertip_locked)
                  RoiDetectionState.FINGERTIP_WAITING -> stringResource(R.string.status_cover_lens)
                },
              style = MaterialTheme.typography.labelMedium,
              color = Color.White,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        Spacer(modifier = Modifier.weight(0.01f))

        Surface(
          shape = RoundedCornerShape(50),
          color = Color.Black.copy(alpha = 0.65f),
        ) {
          Text(
            text = "${fps.toInt().coerceAtLeast(0)} FPS • SQI $signalQuality%",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          )
        }
      }

      // Bottom-Left Hardware & DSP Status Chips
      Row(
        modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (scanState == ScanState.SCANNING && aeAwbLockEnabled) {
          Surface(
            shape = RoundedCornerShape(50),
            color = Color.Black.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, bio.signalGood.copy(alpha = 0.5f)),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = bio.signalGood,
                modifier = Modifier.size(12.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = "AE/AWB + ISP",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
              )
            }
          }
        }
        if (scanState == ScanState.SCANNING && imuCancellationActive) {
          Surface(
            shape = RoundedCornerShape(50),
            color = Color.Black.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, bio.spo2Cyan.copy(alpha = 0.5f)),
          ) {
            Text(
              text = "IMU ANC",
              style = MaterialTheme.typography.labelSmall,
              color = bio.spo2Cyan,
              modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            )
          }
        }
      }

      // Bottom-Right Quick Controls (min 48dp touch targets)
      Row(
        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!effectiveFront && hasFlashUnit) {
          FilledTonalIconButton(
            onClick = { torchManualOverride = !isTorchActive },
            modifier = Modifier.size(48.dp).testTag("toggle_torch_button"),
            colors =
              IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (isTorchActive) bio.signalFair else Color.Black.copy(alpha = 0.65f),
                contentColor = if (isTorchActive) Color.Black else Color.White,
              ),
          ) {
            Icon(
              imageVector =
                if (isTorchActive) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
              contentDescription = stringResource(R.string.toggle_torch),
            )
          }
        }

        if (captureMode == CaptureMode.FACIAL_RPPG) {
          FilledTonalIconButton(
            onClick = onToggleRoiMode,
            modifier = Modifier.size(48.dp).testTag("toggle_roi_button"),
            colors =
              IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Color.Black.copy(alpha = 0.65f),
                contentColor = Color.White,
              ),
          ) {
            Icon(
              imageVector =
                if (roiTrackingMode == RoiTrackingMode.AUTO_FACE) Icons.Rounded.FaceRetouchingNatural
                else Icons.Rounded.CenterFocusStrong,
              contentDescription = stringResource(R.string.toggle_roi_mode),
            )
          }

          FilledTonalIconButton(
            onClick = onToggleCamera,
            modifier = Modifier.size(48.dp).testTag("switch_camera_button"),
            colors =
              IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Color.Black.copy(alpha = 0.65f),
                contentColor = Color.White,
              ),
          ) {
            Icon(
              imageVector = Icons.Rounded.Cameraswitch,
              contentDescription = stringResource(R.string.switch_camera),
            )
          }
        }
      }
    }
  }
}
