package com.example.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Percentage
import java.time.Instant
import java.time.ZoneOffset

enum class HealthConnectAvailability {
  AVAILABLE,
  NOT_INSTALLED_OR_UPDATE_REQUIRED,
  UNSUPPORTED,
}

object HealthConnectManager {

  val requiredPermissions: Set<String> =
    setOf(
      HealthPermission.getWritePermission(HeartRateRecord::class),
      HealthPermission.getWritePermission(RespiratoryRateRecord::class),
      HealthPermission.getWritePermission(OxygenSaturationRecord::class),
      HealthPermission.getReadPermission(HeartRateRecord::class),
    )

  fun getAvailability(context: Context): HealthConnectAvailability {
    return when (HealthConnectClient.getSdkStatus(context)) {
      HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.AVAILABLE
      HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
        HealthConnectAvailability.NOT_INSTALLED_OR_UPDATE_REQUIRED
      else -> HealthConnectAvailability.UNSUPPORTED
    }
  }

  suspend fun hasAllPermissions(context: Context): Boolean {
    if (getAvailability(context) != HealthConnectAvailability.AVAILABLE) return false
    return runCatching {
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        granted.containsAll(requiredPermissions)
      }
      .getOrDefault(false)
  }

  suspend fun syncSession(context: Context, session: MeasurementSessionEntity): Result<Unit> = runCatching {
    val availability = getAvailability(context)
    check(availability == HealthConnectAvailability.AVAILABLE) {
      "Health Connect is unavailable on this device"
    }
    val client = HealthConnectClient.getOrCreate(context)
    val granted = client.permissionController.getGrantedPermissions()
    check(granted.containsAll(requiredPermissions)) {
      "Health Connect permissions are not granted"
    }

    val endInstant = Instant.ofEpochMilli(session.timestampMs)
    val startInstant = endInstant.minusSeconds(session.durationSec.toLong().coerceAtLeast(1L))
    val zoneOffset: ZoneOffset = ZoneOffset.systemDefault().rules.getOffset(endInstant)
    val phoneDevice = Device(type = Device.TYPE_PHONE)

    val hrSamples = buildList {
      val trends = TraceSerializer.decodeTrendPoints(session.trendPointsJson)
      if (trends.isNotEmpty()) {
        trends.forEach { p ->
          val sampleTime = startInstant.plusMillis((p.elapsedSec * 1000f).toLong().coerceAtLeast(0L))
          val clampedTime = if (sampleTime.isAfter(endInstant)) endInstant else sampleTime
          add(
            HeartRateRecord.Sample(
              time = clampedTime,
              beatsPerMinute = p.heartRateBpm.toLong().coerceIn(30L, 240L),
            )
          )
        }
      } else {
        add(
          HeartRateRecord.Sample(
            time = endInstant,
            beatsPerMinute = session.avgHeartRateBpm.toLong().coerceIn(30L, 240L),
          )
        )
      }
    }

    val hrRecord =
      HeartRateRecord(
        startTime = startInstant,
        startZoneOffset = zoneOffset,
        endTime = endInstant,
        endZoneOffset = zoneOffset,
        samples = hrSamples,
        metadata =
          Metadata.activelyRecorded(
            clientRecordId = "pulselens_hr_${session.id}",
            clientRecordVersion = 1L,
            device = phoneDevice,
          ),
      )

    val rrRecord =
      RespiratoryRateRecord(
        time = endInstant,
        zoneOffset = zoneOffset,
        rate = session.avgRespRateBrpm.toDouble().coerceIn(4.0, 60.0),
        metadata =
          Metadata.activelyRecorded(
            clientRecordId = "pulselens_rr_${session.id}",
            clientRecordVersion = 1L,
            device = phoneDevice,
          ),
      )

    val spo2Record =
      OxygenSaturationRecord(
        time = endInstant,
        zoneOffset = zoneOffset,
        percentage = Percentage(session.avgSpo2Percent.toDouble().coerceIn(50.0, 100.0)),
        metadata =
          Metadata.activelyRecorded(
            clientRecordId = "pulselens_spo2_${session.id}",
            clientRecordVersion = 1L,
            device = phoneDevice,
          ),
      )

    client.insertRecords(listOf(hrRecord, rrRecord, spo2Record))
  }
}
