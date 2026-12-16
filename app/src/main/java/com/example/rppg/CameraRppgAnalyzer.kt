package com.example.rppg

import android.graphics.Bitmap
import android.graphics.PointF
import android.media.FaceDetector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.facemesh.FaceMesh
import com.google.mlkit.vision.facemesh.FaceMeshDetection
import com.google.mlkit.vision.facemesh.FaceMeshDetector
import com.google.mlkit.vision.facemesh.FaceMeshDetectorOptions
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

data class FrameRgbSample(
  val timestampSec: Double,
  val red: Double,
  val green: Double,
  val blue: Double,
  val roiQuality: Float,
  val roiState: RoiDetectionState,
  val diagnostic: OpticalDiagnostic,
  val meanLuma: Float,
  val motionDelta: Float,
  val foreheadRoi: NormalizedRect?,
  val leftCheekRoi: NormalizedRect?,
  val rightCheekRoi: NormalizedRect?,
  val foreheadRgb: RoiRgbValues? = null,
  val leftCheekRgb: RoiRgbValues? = null,
  val rightCheekRgb: RoiRgbValues? = null,
  val imuMotionEnergy: Float = 0f,
  val faceMeshActive: Boolean = false,
  val fps: Float,
)

/**
 * CameraX ImageAnalysis.Analyzer for OUTPUT_IMAGE_FORMAT_RGBA_8888.
 * Features:
 * - Non-blocking 468-point ML Kit Face Mesh ROI locking (with FaceDetector fallback)
 * - Separate Forehead / Left Cheek / Right Cheek RGB extraction
 * - YCbCr skin-tone chrominance masking for illumination-resilient pixel selection
 * - Contact Fingertip PPG mode and IMU motion telemetry passthrough
 */
class CameraRppgAnalyzer(
  private val isFrontCameraProvider: () -> Boolean,
  private val trackingModeProvider: () -> RoiTrackingMode,
  private val captureModeProvider: () -> CaptureMode,
  private val imuMotionProvider: () -> Float = { 0f },
  private val onFrameProcessed: (FrameRgbSample) -> Unit,
) : ImageAnalysis.Analyzer {

  private var frameCounter = 0
  private var lastFpsTimestampNs = 0L
  private var fpsFrameCount = 0
  private var currentFps = 0f

  @Volatile private var cachedMeshRois: FaceUprightRois? = null
  @Volatile private var meshSuccessTimestampNs: Long = 0L
  private val meshBusy = AtomicBoolean(false)

  private var cachedLegacyFaceRoi: FaceUprightRois? = null
  private var framesSinceLastFace = 100

  private var prevR: Double? = null
  private var prevG: Double? = null
  private var prevB: Double? = null
  private var highMotionCooldown = 0

  private val faceMeshDetector: FaceMeshDetector? =
    runCatching {
        val opts =
          FaceMeshDetectorOptions.Builder()
            .setUseCase(FaceMeshDetectorOptions.FACE_MESH)
            .build()
        FaceMeshDetection.getClient(opts)
      }
      .getOrNull()

  private data class FaceUprightRois(
    val forehead: NormalizedRect,
    val leftCheek: NormalizedRect,
    val rightCheek: NormalizedRect,
    val confidence: Float,
    val fromMesh: Boolean,
  )

  @Volatile private var isClosed = false

  fun close() {
    isClosed = true
    runCatching { faceMeshDetector?.close() }
  }

  override fun analyze(image: ImageProxy) {
    try {
      val plane = image.planes.firstOrNull() ?: return
      val buffer = plane.buffer
      val width = image.width
      val height = image.height
      val rowStride = plane.rowStride
      val pixelStride = plane.pixelStride
      val rotation = image.imageInfo.rotationDegrees
      val isFront = isFrontCameraProvider()
      val trackingMode = trackingModeProvider()
      val captureMode = captureModeProvider()
      val tsNs = image.imageInfo.timestamp
      val imuEnergy = imuMotionProvider()

      updateFps(tsNs)
      frameCounter++

      if (captureMode == CaptureMode.CONTACT_FINGERTIP_PPG) {
        cachedMeshRois = null
        cachedLegacyFaceRoi = null
        val fingerRoi = NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f)
        val stats =
          extractSkinMaskedRgb(
            buffer = buffer,
            width = width,
            height = height,
            rowStride = rowStride,
            pixelStride = pixelStride,
            rotationDegrees = rotation,
            roi = fingerRoi,
            applyYCbCrMask = false,
          )
        val luma = (0.299 * stats.red + 0.587 * stats.green + 0.114 * stats.blue).toFloat()
        val motion = computeMotionDelta(stats.red, stats.green, stats.blue)
        val isContact = stats.red > 135.0 && stats.red > stats.green * 1.25 && stats.red > stats.blue * 1.35

        val roiState =
          if (isContact) RoiDetectionState.FINGERTIP_LOCKED
          else RoiDetectionState.FINGERTIP_WAITING

        val diagnostic =
          when {
            !isContact -> OpticalDiagnostic.COVER_LENS
            motion > 9.5f -> OpticalDiagnostic.HIGH_MOTION
            else -> OpticalDiagnostic.OPTIMAL
          }

        val roiQuality =
          if (isContact) (0.75f + (1f - (motion / 12f).coerceIn(0f, 1f)) * 0.25f)
          else 0.12f

        onFrameProcessed(
          FrameRgbSample(
            timestampSec = tsNs / 1_000_000_000.0,
            red = stats.red,
            green = stats.green,
            blue = stats.blue,
            roiQuality = roiQuality,
            roiState = roiState,
            diagnostic = diagnostic,
            meanLuma = luma,
            motionDelta = motion,
            foreheadRoi = fingerRoi,
            leftCheekRoi = null,
            rightCheekRoi = null,
            imuMotionEnergy = imuEnergy,
            faceMeshActive = false,
            fps = currentFps,
          )
        )
        return
      }

      // Facial rPPG mode: dispatch ML Kit Face Mesh asynchronously every 4 frames without stalling 30fps loop
      if (trackingMode == RoiTrackingMode.AUTO_FACE) {
        if (faceMeshDetector != null && frameCounter % 4 == 1 && meshBusy.compareAndSet(false, true)) {
          dispatchFaceMeshAsync(buffer, width, height, rowStride, pixelStride, rotation, tsNs)
        }
        val meshFresh = (tsNs - meshSuccessTimestampNs) < 1_200_000_000L
        if (!meshFresh) {
          cachedMeshRois = null
          if (frameCounter % 6 == 2) {
            val detected = detectLegacyFaceRois(buffer, width, height, rowStride, pixelStride, rotation)
            if (detected != null) {
              cachedLegacyFaceRoi = detected
              framesSinceLastFace = 0
            } else {
              framesSinceLastFace++
              if (framesSinceLastFace > 4) cachedLegacyFaceRoi = null
            }
          }
        }
      } else {
        cachedMeshRois = null
        cachedLegacyFaceRoi = null
      }

      val activeFace = cachedMeshRois ?: cachedLegacyFaceRoi
      val roiState =
        when {
          trackingMode == RoiTrackingMode.CENTER_GUIDE -> RoiDetectionState.CENTER_ROI
          activeFace != null -> RoiDetectionState.FACE_LOCKED
          else -> RoiDetectionState.SEARCHING
        }

      val foreheadStats: RoiRgbValues
      val leftCheekStats: RoiRgbValues?
      val rightCheekStats: RoiRgbValues?

      if (activeFace != null) {
        foreheadStats =
          extractSkinMaskedRgb(buffer, width, height, rowStride, pixelStride, rotation, activeFace.forehead, true)
        leftCheekStats =
          extractSkinMaskedRgb(buffer, width, height, rowStride, pixelStride, rotation, activeFace.leftCheek, true)
        rightCheekStats =
          extractSkinMaskedRgb(buffer, width, height, rowStride, pixelStride, rotation, activeFace.rightCheek, true)
      } else {
        val fallbackRect = NormalizedRect(0.36f, 0.24f, 0.64f, 0.42f)
        foreheadStats =
          extractSkinMaskedRgb(buffer, width, height, rowStride, pixelStride, rotation, fallbackRect, true)
        leftCheekStats = null
        rightCheekStats = null
      }

      val pooledList = listOfNotNull(foreheadStats, leftCheekStats, rightCheekStats)
      val rMean = pooledList.map { it.red }.average()
      val gMean = pooledList.map { it.green }.average()
      val bMean = pooledList.map { it.blue }.average()
      val avgSkinRatio = pooledList.map { it.skinRatio }.average().toFloat()

      val luma = (0.299 * rMean + 0.587 * gMean + 0.114 * bMean).toFloat()
      val motion = computeMotionDelta(rMean, gMean, bMean)
      if (motion > 7.5f || imuEnergy > 1.8f) {
        highMotionCooldown = 12
      } else if (highMotionCooldown > 0) {
        highMotionCooldown--
      }

      val diagnostic =
        when {
          luma < 42f -> OpticalDiagnostic.TOO_DARK
          luma > 240f -> OpticalDiagnostic.OVEREXPOSED
          highMotionCooldown > 0 -> OpticalDiagnostic.HIGH_MOTION
          else -> OpticalDiagnostic.OPTIMAL
        }

      val motionPenalty = ((motion / 14f) + (imuEnergy / 4f)).coerceIn(0f, 0.38f)
      val roiQuality =
        when (roiState) {
          RoiDetectionState.FACE_LOCKED -> (0.58f + 0.42f * avgSkinRatio - motionPenalty).coerceIn(0.05f, 1f)
          RoiDetectionState.CENTER_ROI -> (0.42f + 0.38f * avgSkinRatio - motionPenalty).coerceIn(0.05f, 1f)
          else -> (0.15f + 0.35f * avgSkinRatio - motionPenalty).coerceIn(0.05f, 0.55f)
        }

      fun mirrorIfFront(rect: NormalizedRect): NormalizedRect =
        if (isFront) {
          NormalizedRect(
            left = 1f - rect.right,
            top = rect.top,
            right = 1f - rect.left,
            bottom = rect.bottom,
          )
        } else {
          rect
        }

      val previewForehead =
        activeFace?.forehead?.let(::mirrorIfFront)
          ?: NormalizedRect(0.36f, 0.24f, 0.64f, 0.42f)
      val previewLeftCheek = activeFace?.leftCheek?.let(::mirrorIfFront)
      val previewRightCheek = activeFace?.rightCheek?.let(::mirrorIfFront)

      onFrameProcessed(
        FrameRgbSample(
          timestampSec = tsNs / 1_000_000_000.0,
          red = rMean,
          green = gMean,
          blue = bMean,
          roiQuality = roiQuality,
          roiState = roiState,
          diagnostic = diagnostic,
          meanLuma = luma,
          motionDelta = motion,
          foreheadRoi = previewForehead,
          leftCheekRoi = previewLeftCheek,
          rightCheekRoi = previewRightCheek,
          foreheadRgb = foreheadStats,
          leftCheekRgb = leftCheekStats,
          rightCheekRgb = rightCheekStats,
          imuMotionEnergy = imuEnergy,
          faceMeshActive = activeFace?.fromMesh == true,
          fps = currentFps,
        )
      )
    } finally {
      image.close()
    }
  }

  private fun dispatchFaceMeshAsync(
    buffer: ByteBuffer,
    srcW: Int,
    srcH: Int,
    rowStride: Int,
    pixelStride: Int,
    rotationDegrees: Int,
    tsNs: Long,
  ) {
    val detector = faceMeshDetector
    if (detector == null || isClosed || srcW <= 0 || srcH <= 0) {
      meshBusy.set(false)
      return
    }
    var bitmap: Bitmap? = null
    try {
      val uprightW = if (rotationDegrees == 90 || rotationDegrees == 270) srcH else srcW
      val uprightH = if (rotationDegrees == 90 || rotationDegrees == 270) srcW else srcH
      val targetW = 192
      val targetH = ((uprightH.toFloat() / uprightW.toFloat()) * targetW).roundToInt().coerceAtLeast(120)

      val createdBitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
      bitmap = createdBitmap
      val pixels = IntArray(targetW * targetH)
      val limit = buffer.limit()
      for (dy in 0 until targetH) {
        val v = (dy + 0.5f) / targetH
        for (dx in 0 until targetW) {
          val u = (dx + 0.5f) / targetW
          val (sx, sy) = mapUprightToSource(u, v, srcW, srcH, rotationDegrees)
          val idx = sy * rowStride + sx * pixelStride
          if (idx >= 0 && idx + 2 < limit) {
            val r = buffer.get(idx).toInt() and 0xFF
            val g = buffer.get(idx + 1).toInt() and 0xFF
            val b = buffer.get(idx + 2).toInt() and 0xFF
            pixels[dy * targetW + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
          }
        }
      }
      createdBitmap.setPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
      val inputImage = InputImage.fromBitmap(createdBitmap, 0)

      detector
        .process(inputImage)
        .addOnSuccessListener { meshes ->
          if (!isClosed) {
            val parsed = meshes.firstOrNull()?.let { extractRoisFromMesh(it, targetW, targetH) }
            if (parsed != null) {
              cachedMeshRois = parsed
              meshSuccessTimestampNs = tsNs
            }
          }
        }
        .addOnCompleteListener {
          if (!createdBitmap.isRecycled) createdBitmap.recycle()
          meshBusy.set(false)
        }
    } catch (_: Throwable) {
      bitmap?.let { if (!it.isRecycled) it.recycle() }
      meshBusy.set(false)
    }
  }

  private fun extractRoisFromMesh(mesh: FaceMesh, imgW: Int, imgH: Int): FaceUprightRois? {
    val points = mesh.allPoints
    if (points.size < 450) return null

    fun boundingRectForIndices(indices: IntArray, padX: Float = 0f, padY: Float = 0f): NormalizedRect? {
      var minX = Float.MAX_VALUE
      var maxX = -Float.MAX_VALUE
      var minY = Float.MAX_VALUE
      var maxY = -Float.MAX_VALUE
      var found = 0
      for (idx in indices) {
        val pt = points.getOrNull(idx) ?: continue
        val nx = pt.position.x / imgW.toFloat()
        val ny = pt.position.y / imgH.toFloat()
        if (nx < minX) minX = nx
        if (nx > maxX) maxX = nx
        if (ny < minY) minY = ny
        if (ny > maxY) maxY = ny
        found++
      }
      if (found < 3) return null
      val l = (minX - padX).coerceIn(0.02f, 0.94f)
      val t = (minY - padY).coerceIn(0.02f, 0.94f)
      val r = (maxX + padX).coerceIn(l + 0.04f, 0.98f)
      val b = (maxY + padY).coerceIn(t + 0.04f, 0.98f)
      return NormalizedRect(l, t, r, b)
    }

    // Standard MediaPipe/ML Kit 468 landmark regions avoiding brows, eyes, hair, and mouth
    val foreheadIdx = intArrayOf(10, 67, 109, 108, 151, 337, 338, 297, 9)
    val leftCheekIdx = intArrayOf(116, 117, 118, 101, 36, 205, 187, 123, 50)
    val rightCheekIdx = intArrayOf(345, 346, 347, 330, 266, 425, 411, 352, 280)

    val forehead = boundingRectForIndices(foreheadIdx, padX = 0.01f, padY = 0.005f) ?: return null
    val leftCheek = boundingRectForIndices(leftCheekIdx) ?: return null
    val rightCheek = boundingRectForIndices(rightCheekIdx) ?: return null

    return FaceUprightRois(
      forehead = forehead,
      leftCheek = leftCheek,
      rightCheek = rightCheek,
      confidence = 0.98f,
      fromMesh = true,
    )
  }

  private fun computeMotionDelta(r: Double, g: Double, b: Double): Float {
    val pr = prevR
    val pg = prevG
    val pb = prevB
    prevR = r
    prevG = g
    prevB = b
    if (pr == null || pg == null || pb == null) return 0f
    return (abs(r - pr) + abs(g - pg) + abs(b - pb)).toFloat() / 3f
  }

  private fun updateFps(tsNs: Long) {
    if (lastFpsTimestampNs == 0L) {
      lastFpsTimestampNs = tsNs
      fpsFrameCount = 0
      return
    }
    fpsFrameCount++
    val dtNs = tsNs - lastFpsTimestampNs
    if (dtNs >= 1_000_000_000L) {
      currentFps = (fpsFrameCount * 1_000_000_000f) / dtNs.toFloat()
      lastFpsTimestampNs = tsNs
      fpsFrameCount = 0
    }
  }

  private fun detectLegacyFaceRois(
    buffer: ByteBuffer,
    srcW: Int,
    srcH: Int,
    rowStride: Int,
    pixelStride: Int,
    rotationDegrees: Int,
  ): FaceUprightRois? {
    if (srcW <= 0 || srcH <= 0) return null
    val uprightW = if (rotationDegrees == 90 || rotationDegrees == 270) srcH else srcW
    val uprightH = if (rotationDegrees == 90 || rotationDegrees == 270) srcW else srcH

    val targetW = 160
    val targetH = ((uprightH.toFloat() / uprightW.toFloat()) * targetW).roundToInt().coerceAtLeast(80)

    val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
    val pixels = IntArray(targetW * targetH)
    val limit = buffer.limit()

    for (dy in 0 until targetH) {
      val v = (dy + 0.5f) / targetH
      for (dx in 0 until targetW) {
        val u = (dx + 0.5f) / targetW
        val (sx, sy) = mapUprightToSource(u, v, srcW, srcH, rotationDegrees)
        val idx = sy * rowStride + sx * pixelStride
        if (idx >= 0 && idx + 2 < limit) {
          val r = buffer.get(idx).toInt() and 0xFF
          val g = buffer.get(idx + 1).toInt() and 0xFF
          val b = buffer.get(idx + 2).toInt() and 0xFF
          pixels[dy * targetW + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
      }
    }
    bitmap.setPixels(pixels, 0, targetW, 0, 0, targetW, targetH)

    val faces = arrayOfNulls<FaceDetector.Face>(1)
    val detector = FaceDetector(targetW, targetH, 1)
    val count = detector.findFaces(bitmap, faces)
    bitmap.recycle()

    if (count < 1) return null
    val face = faces[0] ?: return null
    if (face.confidence() < 0.35f) return null

    val midEye = PointF()
    face.getMidPoint(midEye)
    val eyeDist = face.eyesDistance()
    if (eyeDist < targetW * 0.08f) return null

    val cx = midEye.x / targetW
    val cy = midEye.y / targetH
    val edX = eyeDist / targetW
    val edY = eyeDist / targetH

    fun clampRect(l: Float, t: Float, r: Float, b: Float) =
      NormalizedRect(
        left = l.coerceIn(0.02f, 0.96f),
        top = t.coerceIn(0.02f, 0.96f),
        right = r.coerceIn(0.04f, 0.98f),
        bottom = b.coerceIn(0.04f, 0.98f),
      )

    return FaceUprightRois(
      forehead = clampRect(cx - 0.55f * edX, cy - 0.85f * edY, cx + 0.55f * edX, cy - 0.25f * edY),
      leftCheek = clampRect(cx - 0.72f * edX, cy + 0.22f * edY, cx - 0.20f * edX, cy + 0.68f * edY),
      rightCheek = clampRect(cx + 0.20f * edX, cy + 0.22f * edY, cx + 0.72f * edX, cy + 0.68f * edY),
      confidence = face.confidence(),
      fromMesh = false,
    )
  }

  /**
   * Extracts mean RGB using YCbCr chrominance skin-masking (Cb in 77..127, Cr in 133..173) so
   * hair, eyebrows, shadows, and background pixels are rejected across skin tones. Falls back to
   * full-ROI mean if fewer than 15% of pixels match the skin mask.
   */
  private fun extractSkinMaskedRgb(
    buffer: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
    rotationDegrees: Int,
    roi: NormalizedRect,
    applyYCbCrMask: Boolean,
  ): RoiRgbValues {
    var skinRSum = 0L
    var skinGSum = 0L
    var skinBSum = 0L
    var skinCount = 0

    var allRSum = 0L
    var allGSum = 0L
    var allBSum = 0L
    var totalCount = 0

    val gridX = 16
    val gridY = 12
    val spanU = (roi.right - roi.left).coerceAtLeast(0.02f)
    val spanV = (roi.bottom - roi.top).coerceAtLeast(0.02f)

    val limit = buffer.limit()
    for (iy in 0 until gridY) {
      val v = roi.top + ((iy + 0.5f) / gridY) * spanV
      for (ix in 0 until gridX) {
        val u = roi.left + ((ix + 0.5f) / gridX) * spanU
        val (sx, sy) = mapUprightToSource(u, v, width, height, rotationDegrees)
        val idx = sy * rowStride + sx * pixelStride
        if (idx + 2 >= limit) continue
        val r = buffer.get(idx).toInt() and 0xFF
        val g = buffer.get(idx + 1).toInt() and 0xFF
        val b = buffer.get(idx + 2).toInt() and 0xFF

        allRSum += r
        allGSum += g
        allBSum += b
        totalCount++

        if (applyYCbCrMask) {
          val y = 0.299 * r + 0.587 * g + 0.114 * b
          val cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b
          val cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b
          if (y in 32.0..248.0 && cb in 76.0..129.0 && cr in 131.0..176.0) {
            skinRSum += r
            skinGSum += g
            skinBSum += b
            skinCount++
          }
        }
      }
    }

    if (totalCount == 0) return RoiRgbValues(0.0, 0.0, 0.0, 0f)
    val skinRatio = skinCount.toFloat() / totalCount
    return if (applyYCbCrMask && skinCount >= (totalCount * 0.15f)) {
      RoiRgbValues(
        red = skinRSum.toDouble() / skinCount,
        green = skinGSum.toDouble() / skinCount,
        blue = skinBSum.toDouble() / skinCount,
        skinRatio = skinRatio,
      )
    } else {
      RoiRgbValues(
        red = allRSum.toDouble() / totalCount,
        green = allGSum.toDouble() / totalCount,
        blue = allBSum.toDouble() / totalCount,
        skinRatio = if (applyYCbCrMask) skinRatio else 1f,
      )
    }
  }

  private fun mapUprightToSource(
    u: Float,
    v: Float,
    srcW: Int,
    srcH: Int,
    rotationDegrees: Int,
  ): Pair<Int, Int> {
    val (su, sv) =
      when (rotationDegrees) {
        90 -> Pair(v, 1f - u)
        180 -> Pair(1f - u, 1f - v)
        270 -> Pair(1f - v, u)
        else -> Pair(u, v)
      }
    val sx = (su * (srcW - 1)).roundToInt().coerceIn(0, srcW - 1)
    val sy = (sv * (srcH - 1)).roundToInt().coerceIn(0, srcH - 1)
    return Pair(sx, sy)
  }
}
