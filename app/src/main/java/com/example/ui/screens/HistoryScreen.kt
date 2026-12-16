package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Bloodtype
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import com.example.R
import com.example.data.BiometricExporter
import com.example.data.HealthConnectAvailability
import com.example.data.HealthConnectManager
import com.example.data.MeasurementSessionEntity
import com.example.data.PdfReportGenerator
import com.example.data.TraceSerializer
import com.example.rppg.SessionTag
import com.example.ui.components.LiveTrendChart
import com.example.ui.components.PoincarePlotChart
import com.example.ui.components.RealtimeWaveformChart
import com.example.ui.components.SessionHistoryTrendChart
import com.example.ui.theme.LocalBiometricPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
  sessions: List<MeasurementSessionEntity>,
  onDeleteSession: (Long) -> Unit,
  onUpdateTagAndNotes: (Long, String, String) -> Unit,
  onSyncToHealthConnect: (MeasurementSessionEntity) -> Unit,
  onStartFirstScan: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val bio = LocalBiometricPalette.current
  val scope = rememberCoroutineScope()

  var selectedSessionId by remember { mutableStateOf<Long?>(null) }
  var selectedTagFilter by remember { mutableStateOf<String?>(null) }
  var pendingSaveBytes by remember { mutableStateOf<ByteArray?>(null) }
  var pendingHcSession by remember { mutableStateOf<MeasurementSessionEntity?>(null) }
  var editingSession by remember { mutableStateOf<MeasurementSessionEntity?>(null) }

  val saveDocumentLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
      val bytes = pendingSaveBytes
      pendingSaveBytes = null
      if (uri != null && bytes != null) {
        BiometricExporter.writeBytesToUri(context, uri, bytes)
          .onSuccess { Toast.makeText(context, "Export saved successfully", Toast.LENGTH_SHORT).show() }
          .onFailure { Toast.makeText(context, "Save failed: ${it.message}", Toast.LENGTH_SHORT).show() }
      }
    }

  val hcPermissionLauncher =
    rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
      val target = pendingHcSession
      pendingHcSession = null
      if (target != null && granted.containsAll(HealthConnectManager.requiredPermissions)) {
        onSyncToHealthConnect(target)
      } else if (target != null) {
        Toast.makeText(context, "Health Connect permissions are required to sync vitals.", Toast.LENGTH_SHORT).show()
      }
    }

  fun triggerHealthConnectSync(session: MeasurementSessionEntity) {
    val availability = HealthConnectManager.getAvailability(context)
    if (availability != HealthConnectAvailability.AVAILABLE) {
      Toast.makeText(
        context,
        "Health Connect is not installed or unavailable on this device.",
        Toast.LENGTH_SHORT,
      ).show()
      return
    }
    scope.launch {
      if (HealthConnectManager.hasAllPermissions(context)) {
        onSyncToHealthConnect(session)
      } else {
        pendingHcSession = session
        hcPermissionLauncher.launch(HealthConnectManager.requiredPermissions)
      }
    }
  }

  if (sessions.isEmpty()) {
    Box(
      modifier = modifier.fillMaxSize().padding(20.dp),
      contentAlignment = Alignment.Center,
    ) {
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      ) {
        Column(
          modifier = Modifier.padding(20.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Image(
            painter = painterResource(id = R.drawable.img_rppg_banner),
            contentDescription = "No biometric scans recorded yet",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(150.dp).clip(MaterialTheme.shapes.medium),
          )
          Text(
            text = stringResource(R.string.history_empty_title),
            style = MaterialTheme.typography.titleLarge,
          )
          Text(
            text = stringResource(R.string.history_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Button(
            onClick = onStartFirstScan,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("empty_history_scan_button"),
            shape = RoundedCornerShape(14.dp),
          ) {
            Text(text = stringResource(R.string.start_scan))
          }
        }
      }
    }
    return
  }

  val filteredSessions =
    remember(sessions, selectedTagFilter) {
      if (selectedTagFilter == null) sessions
      else sessions.filter { it.tag.equals(selectedTagFilter, ignoreCase = true) }
    }

  LazyColumn(
    modifier = modifier.fillMaxSize().testTag("history_list"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text(text = stringResource(R.string.history_title), style = MaterialTheme.typography.headlineMedium)
          Text(
            text = "${filteredSessions.size} recorded session${if (filteredSessions.size == 1) "" else "s"}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilledTonalButton(
            onClick = {
              val csv = BiometricExporter.sessionsToCsv(filteredSessions)
              val fileName = BiometricExporter.defaultFileName("pulselens_all", "csv")
              BiometricExporter.shareExportFile(context, fileName, "text/csv", csv)
            },
            modifier = Modifier.height(48.dp).testTag("export_all_csv_button"),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
          ) {
            Icon(imageVector = Icons.Rounded.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("CSV")
          }
          OutlinedButton(
            onClick = {
              val json = BiometricExporter.sessionsToJson(filteredSessions)
              val fileName = BiometricExporter.defaultFileName("pulselens_all", "json")
              BiometricExporter.shareExportFile(context, fileName, "application/json", json)
            },
            modifier = Modifier.height(48.dp).testTag("export_all_json_button"),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
          ) {
            Icon(imageVector = Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("JSON")
          }
        }
      }
    }

    item {
      LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        item {
          FilterChip(
            selected = selectedTagFilter == null,
            onClick = { selectedTagFilter = null },
            label = { Text("All") },
            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_tag_all"),
          )
        }
        items(SessionTag.entries) { tag ->
          FilterChip(
            selected = selectedTagFilter == tag.label,
            onClick = {
              selectedTagFilter = if (selectedTagFilter == tag.label) null else tag.label
            },
            label = { Text(tag.label) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_tag_${tag.name.lowercase()}"),
          )
        }
      }
    }

    if (filteredSessions.isNotEmpty()) {
      item {
        SessionHistoryTrendChart(sessions = filteredSessions)
      }

      items(filteredSessions, key = { it.id }) { session ->
        SessionSummaryCard(
          session = session,
          onClick = { selectedSessionId = session.id },
          onDelete = { onDeleteSession(session.id) },
        )
      }
    } else {
      item {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.medium,
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(text = "No scans matching \"$selectedTagFilter\"", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { selectedTagFilter = null }) { Text("Show All Scans") }
          }
        }
      }
    }
  }

  val selectedSession = remember(sessions, selectedSessionId) { sessions.find { it.id == selectedSessionId } }

  selectedSession?.let { session ->
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { selectedSessionId = null },
      sheetState = sheetState,
      containerColor = MaterialTheme.colorScheme.background,
    ) {
      val bvp = remember(session.id, session.bvpTraceJson) { TraceSerializer.decodeFloatList(session.bvpTraceJson) }
      val resp = remember(session.id, session.respTraceJson) { TraceSerializer.decodeFloatList(session.respTraceJson) }
      val trends = remember(session.id, session.trendPointsJson) { TraceSerializer.decodeTrendPoints(session.trendPointsJson) }
      val poincare = remember(session.id, session.ibiPairsJson) { TraceSerializer.decodePoincarePairs(session.ibiPairsJson) }
      val dateStr =
        remember(session.timestampMs) {
          SimpleDateFormat("MMM d, yyyy • HH:mm", Locale.getDefault()).format(Date(session.timestampMs))
        }
      val modeLabel = if (session.captureMode == "CONTACT_FINGERTIP_PPG") "Fingertip PPG" else "Facial rPPG"

      Column(
        modifier =
          Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(text = "Session #${session.id}", style = MaterialTheme.typography.titleLarge)
              Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer,
              ) {
                Text(
                  text = session.tag,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
              }
            }
            Text(
              text = "$dateStr • ${session.durationSec}s • SQI ${session.avgSignalQuality}% • $modeLabel",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (session.notes.isNotBlank()) {
              Text(
                text = session.notes,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 4.dp),
              )
            }
          }

          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = { editingSession = session },
              modifier = Modifier.size(48.dp).testTag("edit_session_tag_button"),
            ) {
              Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = "Edit tag and notes",
              )
            }
            IconButton(
              onClick = { selectedSessionId = null },
              modifier = Modifier.size(48.dp).testTag("close_session_sheet_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close session details",
              )
            }
          }
        }

        // Primary Vitals
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          DetailVitalTile(
            label = "Avg HR",
            value = "${String.format(Locale.US, "%.0f", session.avgHeartRateBpm)} BPM",
            sub = "${session.minHeartRateBpm.toInt()}–${session.maxHeartRateBpm.toInt()} BPM",
            accent = bio.heartPulse,
            modifier = Modifier.weight(1f),
          )
          DetailVitalTile(
            label = "Resp. Rate",
            value = "${String.format(Locale.US, "%.0f", session.avgRespRateBrpm)} BrPM",
            sub = "0.12–0.60 Hz",
            accent = bio.respMint,
            modifier = Modifier.weight(1f),
          )
          DetailVitalTile(
            label = "SpO2",
            value = "${String.format(Locale.US, "%.1f", session.avgSpo2Percent)}%",
            sub = session.perfusionIndexPct?.let { "PI ${String.format(Locale.US, "%.2f", it)}%" } ?: "Optical R/B",
            accent = bio.spo2Cyan,
            modifier = Modifier.weight(1f),
          )
        }

        // Expanded HRV & Readiness Row
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          DetailVitalTile(
            label = "RMSSD",
            value = session.hrvRmssdMs?.let { "${it.toInt()} ms" } ?: "--",
            sub = "Vagal",
            accent = bio.heartPulse,
            modifier = Modifier.weight(1f),
          )
          DetailVitalTile(
            label = "SDNN",
            value = session.sdnnMs?.let { "${it.toInt()} ms" } ?: "--",
            sub = "Overall",
            accent = bio.spo2Cyan,
            modifier = Modifier.weight(1f),
          )
          DetailVitalTile(
            label = "pNN50",
            value = session.pnn50Pct?.let { "${String.format(Locale.US, "%.1f", it)}%" } ?: "--",
            sub = session.lfHfRatio?.let { "LF/HF ${String.format(Locale.US, "%.2f", it)}" } ?: ">50ms",
            accent = bio.respMint,
            modifier = Modifier.weight(1f),
          )
          DetailVitalTile(
            label = "Readiness",
            value = session.readinessScore?.let { "$it/100" } ?: "--",
            sub = "Score",
            accent = bio.signalGood,
            modifier = Modifier.weight(1f),
          )
        }

        if (bvp.isNotEmpty()) {
          RealtimeWaveformChart(
            title = stringResource(R.string.chart_bvp_title),
            subtitle = "Recorded Trace",
            samples = bvp,
            accentColor = bio.heartPulse,
          )
        }
        if (resp.isNotEmpty()) {
          RealtimeWaveformChart(
            title = stringResource(R.string.chart_resp_title),
            subtitle = "Recorded Trace",
            samples = resp,
            accentColor = bio.respMint,
          )
        }
        if (poincare.isNotEmpty()) {
          PoincarePlotChart(
            title = stringResource(R.string.chart_poincare_title),
            points = poincare,
            readinessScore = session.readinessScore,
          )
        }
        if (trends.size >= 2) {
          LiveTrendChart(title = "Session Vitals Timeline", trendPoints = trends)
        }

        // Health Connect Sync Action
        FilledTonalButton(
          onClick = { triggerHealthConnectSync(session) },
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sync_health_connect_button"),
          shape = RoundedCornerShape(12.dp),
        ) {
          Icon(
            imageVector =
              if (session.syncedToHealthConnect) Icons.Rounded.CheckCircle
              else Icons.Rounded.HealthAndSafety,
            contentDescription = null,
            tint = if (session.syncedToHealthConnect) bio.signalGood else MaterialTheme.colorScheme.primary,
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text =
              if (session.syncedToHealthConnect) "Synced to Health Connect (Tap to Re-sync)"
              else "Sync Vitals to Health Connect",
          )
        }

        // PDF Summary Report Export
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
            onClick = {
              runCatching { PdfReportGenerator.generateSessionReportBytes(session) }
                .onSuccess { pdfBytes ->
                  val name = BiometricExporter.defaultFileName("pulselens_report_${session.id}", "pdf", session.timestampMs)
                  BiometricExporter.shareExportBytes(context, name, "application/pdf", pdfBytes)
                }
                .onFailure {
                  Toast.makeText(context, "Unable to generate PDF: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier.weight(1f).height(48.dp).testTag("share_session_pdf"),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(imageVector = Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.export_session_pdf))
          }

          OutlinedButton(
            onClick = {
              runCatching { PdfReportGenerator.generateSessionReportBytes(session) }
                .onSuccess { pdfBytes ->
                  pendingSaveBytes = pdfBytes
                  val name = BiometricExporter.defaultFileName("pulselens_report_${session.id}", "pdf", session.timestampMs)
                  saveDocumentLauncher.launch(name)
                }
                .onFailure {
                  Toast.makeText(context, "Unable to generate PDF: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier.weight(1f).height(48.dp).testTag("save_session_pdf"),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(imageVector = Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.save_pdf_files))
          }
        }

        // CSV & JSON Share + Save
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilledTonalButton(
            onClick = {
              val csv = BiometricExporter.sessionToCsv(session)
              val name = BiometricExporter.defaultFileName("pulselens_scan_${session.id}", "csv", session.timestampMs)
              BiometricExporter.shareExportFile(context, name, "text/csv", csv)
            },
            modifier = Modifier.weight(1f).height(48.dp).testTag("share_session_csv"),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(imageVector = Icons.Rounded.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.export_session_csv))
          }

          FilledTonalButton(
            onClick = {
              val json = BiometricExporter.sessionToJson(session)
              val name = BiometricExporter.defaultFileName("pulselens_scan_${session.id}", "json", session.timestampMs)
              BiometricExporter.shareExportFile(context, name, "application/json", json)
            },
            modifier = Modifier.weight(1f).height(48.dp).testTag("share_session_json"),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(imageVector = Icons.Rounded.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.export_session_json))
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = {
              pendingSaveBytes = BiometricExporter.sessionToCsv(session).toByteArray(Charsets.UTF_8)
              val name = BiometricExporter.defaultFileName("pulselens_scan_${session.id}", "csv", session.timestampMs)
              saveDocumentLauncher.launch(name)
            },
            modifier = Modifier.weight(1f).height(48.dp).testTag("save_session_csv"),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(imageVector = Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.save_csv_files))
          }

          OutlinedButton(
            onClick = {
              pendingSaveBytes = BiometricExporter.sessionToJson(session).toByteArray(Charsets.UTF_8)
              val name = BiometricExporter.defaultFileName("pulselens_scan_${session.id}", "json", session.timestampMs)
              saveDocumentLauncher.launch(name)
            },
            modifier = Modifier.weight(1f).height(48.dp).testTag("save_session_json"),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(imageVector = Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.save_json_files))
          }
        }

        Spacer(modifier = Modifier.height(16.dp))
      }
    }
  }

  editingSession?.let { target ->
    EditTagNotesDialog(
      initialTag = target.tag,
      initialNotes = target.notes,
      onDismiss = { editingSession = null },
      onSave = { newTag, newNotes ->
        onUpdateTagAndNotes(target.id, newTag, newNotes)
        editingSession = null
      },
    )
  }
}

@Composable
private fun EditTagNotesDialog(
  initialTag: String,
  initialNotes: String,
  onDismiss: () -> Unit,
  onSave: (String, String) -> Unit,
) {
  var tagText by remember { mutableStateOf(initialTag) }
  var notesText by remember { mutableStateOf(initialNotes) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Edit Session Context") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(SessionTag.entries) { tag ->
            FilterChip(
              selected = tagText.equals(tag.label, ignoreCase = true),
              onClick = { tagText = tag.label },
              label = { Text(tag.label) },
            )
          }
        }
        OutlinedTextField(
          value = notesText,
          onValueChange = { notesText = it.take(140) },
          label = { Text("Session notes") },
          maxLines = 3,
          modifier = Modifier.fillMaxWidth().testTag("edit_notes_input"),
        )
      }
    },
    confirmButton = {
      Button(onClick = { onSave(tagText, notesText) }) { Text("Update") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}

@Composable
private fun SessionSummaryCard(
  session: MeasurementSessionEntity,
  onClick: () -> Unit,
  onDelete: () -> Unit,
) {
  val bio = LocalBiometricPalette.current
  val formattedDate =
    remember(session.timestampMs) {
      SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(session.timestampMs))
    }
  val modeShort = if (session.captureMode == "CONTACT_FINGERTIP_PPG") "Fingertip" else "Facial"

  Surface(
    modifier =
      Modifier.fillMaxWidth()
        .clip(MaterialTheme.shapes.medium)
        .clickable(onClick = onClick)
        .testTag("session_card_${session.id}"),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(text = formattedDate, style = MaterialTheme.typography.titleMedium)
            Surface(
              shape = RoundedCornerShape(50),
              color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
              Text(
                text = session.tag,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
              )
            }
            if (session.syncedToHealthConnect) {
              Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Synced to Health Connect",
                tint = bio.signalGood,
                modifier = Modifier.size(15.dp),
              )
            }
          }
          val readinessPart = session.readinessScore?.let { " • Readiness $it" } ?: ""
          Text(
            text = "$modeShort • ${session.durationSec}s • SQI ${session.avgSignalQuality}%$readinessPart",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(
          onClick = onDelete,
          modifier = Modifier.size(48.dp).testTag("delete_session_${session.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Delete,
            contentDescription = stringResource(R.string.delete_session),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (session.notes.isNotBlank()) {
        Text(
          text = session.notes,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(top = 4.dp),
        )
      }

      Spacer(modifier = Modifier.height(8.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Rounded.Favorite,
            contentDescription = null,
            tint = bio.heartPulse,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(5.dp))
          Text(
            text = "${String.format(Locale.US, "%.0f", session.avgHeartRateBpm)} BPM",
            style = MaterialTheme.typography.titleMedium,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Rounded.Air,
            contentDescription = null,
            tint = bio.respMint,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(5.dp))
          Text(
            text = "${String.format(Locale.US, "%.0f", session.avgRespRateBrpm)} BrPM",
            style = MaterialTheme.typography.titleMedium,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Rounded.Bloodtype,
            contentDescription = null,
            tint = bio.spo2Cyan,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(5.dp))
          Text(
            text = "${String.format(Locale.US, "%.1f", session.avgSpo2Percent)}%",
            style = MaterialTheme.typography.titleMedium,
          )
        }
      }
    }
  }
}

@Composable
private fun DetailVitalTile(
  label: String,
  value: String,
  sub: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
  ) {
    Column(modifier = Modifier.padding(10.dp)) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(4.dp))
      Text(text = value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
      Text(
        text = sub,
        style = MaterialTheme.typography.labelSmall,
        color = accent,
        maxLines = 1,
      )
    }
  }
}
