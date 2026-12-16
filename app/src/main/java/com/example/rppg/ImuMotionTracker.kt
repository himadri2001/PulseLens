package com.example.rppg

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Streams Gyroscope and Linear Acceleration from Android SensorManager to measure head-bob and
 * hand-tremor energy for real-time NLMS Adaptive Noise Cancellation in the rPPG engine.
 */
class ImuMotionTracker(context: Context) : SensorEventListener {

  private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
  private val gyroSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
  private val linearAccelSensor: Sensor? =
    sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
      ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
  private val isRawAccelFallback =
    sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) == null && linearAccelSensor != null

  @Volatile private var gyroMag: Float = 0f
  @Volatile private var accelMag: Float = 0f
  @Volatile var latestMotionEnergy: Float = 0f
    private set

  private var prevAccelMag: Float? = null

  fun start() {
    val sm = sensorManager ?: return
    gyroSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    linearAccelSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
  }

  fun stop() {
    sensorManager?.unregisterListener(this)
    gyroMag = 0f
    accelMag = 0f
    latestMotionEnergy = 0f
    prevAccelMag = null
  }

  override fun onSensorChanged(event: SensorEvent?) {
    if (event == null) return
    val x = event.values.getOrElse(0) { 0f }
    val y = event.values.getOrElse(1) { 0f }
    val z = event.values.getOrElse(2) { 0f }
    val mag = sqrt(x * x + y * y + z * z)

    when (event.sensor.type) {
      Sensor.TYPE_GYROSCOPE -> {
        gyroMag = mag
      }
      Sensor.TYPE_LINEAR_ACCELERATION -> {
        accelMag = mag
      }
      Sensor.TYPE_ACCELEROMETER -> {
        val prev = prevAccelMag
        prevAccelMag = mag
        accelMag = if (prev != null) abs(mag - prev) else 0f
      }
    }

    // Combined scalar motion energy (rad/s + scaled m/s^2)
    latestMotionEnergy = gyroMag + accelMag * 0.45f
  }

  override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
