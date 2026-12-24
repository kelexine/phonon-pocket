// Author: kelexine <https://github.com/kelexine>
// Purpose: Lab installed-model A/B matrix controls, progress state, and best-highlighted comparison table.

package dev.kelexine.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kelexine.benchmark.BenchmarkMatrixResult
import dev.kelexine.benchmark.BenchmarkMatrixState
import dev.kelexine.benchmark.installedTtsModels
import dev.kelexine.models.ModelBundleSpec
import dev.kelexine.models.ModelCatalog
import dev.kelexine.viewmodel.PhononUiState
import java.util.Locale
import kotlin.math.abs

private val MATRIX_MODEL_WIDTH = 164.dp
private val MATRIX_VOICE_WIDTH = 78.dp
private val MATRIX_NUMERIC_WIDTH = 88.dp
private val MATRIX_PEAK_WIDTH = 102.dp
private val MATRIX_TRANSCRIPT_WIDTH = 250.dp

private data class MatrixBestValues(
  val ttfaMs: Long?,
  val ttsRtf: Double?,
  val sttRtf: Double?,
  val peakRssKb: Long?,
)

@Composable
fun BenchmarkMatrixSection(
  state: PhononUiState,
  phrase: String,
  onRunMatrix: (String) -> Unit,
  onCancelMatrix: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val matrix = state.benchmarkMatrix
  val installedModels = remember(state.modelStatuses) { installedTtsModels(state.modelStatuses) }

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    modifier = modifier
      .fillMaxWidth()
      .testTag("matrix_card"),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      MatrixCardHeader()
      Text(
        text = "Benchmarks every installed Phonon TTS checkpoint sequentially with this utterance, the same Moonshine STT setup, and each model's effective voice.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      MatrixInstalledSummary(
        installedModels = installedModels,
        matrix = matrix,
        singleBenchmarkRunning = state.isBenchmarkRunning,
      )
      MatrixControls(
        matrix = matrix,
        canRun = installedModels.size >= 2 && !matrix.isRunning && !state.isBenchmarkRunning,
        phrase = phrase,
        onRunMatrix = onRunMatrix,
        onCancelMatrix = onCancelMatrix,
      )
      if (matrix.isRunning) {
        MatrixProgress(matrix)
      }
      matrix.statusMessage?.let { message ->
        Text(
          text = message,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag("matrix_status_message"),
        )
      }
      if (matrix.results.isNotEmpty()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(
          text = "Lower is better; starred cells mark the best value for each metric.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MatrixResultsTable(results = matrix.results)
      }
    }
  }
}

@Composable
private fun MatrixCardHeader() {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = Icons.AutoMirrored.Filled.CompareArrows,
      contentDescription = "Installed model A/B matrix",
      tint = MaterialTheme.colorScheme.secondary,
    )
    Text(
      text = "Installed-Model A/B Matrix",
      style = MaterialTheme.typography.titleMedium,
    )
  }
}

@Composable
private fun MatrixInstalledSummary(
  installedModels: List<ModelBundleSpec>,
  matrix: BenchmarkMatrixState,
  singleBenchmarkRunning: Boolean,
) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (installedModels.isEmpty()) {
      Text(
        text = "No Phonon TTS checkpoints installed.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      Text(
        text = "Installed TTS checkpoints: ${installedModels.joinToString(" · ") { it.displayName }}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (!matrix.isRunning && installedModels.size < 2) {
      Text(
        text = "Install at least two Phonon TTS checkpoints in Models to enable an A/B comparison.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("matrix_requires_two_models"),
      )
    }
    if (!matrix.isRunning && singleBenchmarkRunning) {
      Text(
        text = "Single benchmark is running. Wait for it to finish before starting the matrix.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun MatrixControls(
  matrix: BenchmarkMatrixState,
  canRun: Boolean,
  phrase: String,
  onRunMatrix: (String) -> Unit,
  onCancelMatrix: () -> Unit,
) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth(),
  ) {
    FilledTonalButton(
      onClick = { onRunMatrix(phrase) },
      enabled = canRun,
      modifier = Modifier
        .weight(1f)
        .testTag("run_matrix_button"),
    ) {
      if (matrix.isRunning) {
        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (matrix.isCancelling) "Stopping after current model…" else "Matrix Running…")
      } else {
        Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Run A/B Matrix")
      }
    }
    if (matrix.isRunning) {
      OutlinedButton(
        onClick = onCancelMatrix,
        enabled = !matrix.isCancelling,
        modifier = Modifier.testTag("cancel_matrix_button"),
      ) {
        Text(if (matrix.isCancelling) "Stopping…" else "Cancel")
      }
    }
  }
}

@Composable
private fun MatrixProgress(matrix: BenchmarkMatrixState) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    LinearProgressIndicator(
      progress = { matrix.progress },
      modifier = Modifier
        .fillMaxWidth()
        .testTag("matrix_progress"),
    )
    val currentModel = matrix.currentModelId
      ?.let { ModelCatalog.findById(it).displayName }
      ?: "starting"
    val action = if (matrix.isCancelling) "Stopping after current model" else "Benchmarking"
    Text(
      text = "$action: $currentModel (${matrix.completedModels}/${matrix.totalModels})",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag("matrix_progress_label"),
    )
  }
}

@Composable
private fun MatrixResultsTable(results: List<BenchmarkMatrixResult>) {
  val bests = remember(results) { computeMatrixBestValues(results) }
  Column(
    modifier = Modifier
      .horizontalScroll(rememberScrollState())
      .testTag("matrix_table"),
  ) {
    MatrixTableHeader()
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    results.forEach { result ->
      MatrixTableRow(result = result, bests = bests)
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
  }
}

@Composable
private fun MatrixTableHeader() {
  Row(modifier = Modifier.padding(vertical = 4.dp)) {
    MatrixHeaderCell("Model", MATRIX_MODEL_WIDTH)
    MatrixHeaderCell("Voice", MATRIX_VOICE_WIDTH)
    MatrixHeaderCell("TTFA", MATRIX_NUMERIC_WIDTH)
    MatrixHeaderCell("TTS RTF", MATRIX_NUMERIC_WIDTH)
    MatrixHeaderCell("STT RTF", MATRIX_NUMERIC_WIDTH)
    MatrixHeaderCell("Peak RSS", MATRIX_PEAK_WIDTH)
    MatrixHeaderCell("Transcript", MATRIX_TRANSCRIPT_WIDTH)
  }
}

@Composable
private fun MatrixHeaderCell(label: String, width: Dp) {
  Box(modifier = Modifier.width(width).padding(horizontal = 4.dp, vertical = 4.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun MatrixTableRow(
  result: BenchmarkMatrixResult,
  bests: MatrixBestValues,
) {
  val metrics = result.metrics
  val failed = !metrics.error.isNullOrBlank()
  val ttfa = metrics.timeToFirstAudioMs?.takeUnless { failed }
  val ttsRtf = metrics.ttsRtf?.takeUnless { failed }
  val sttRtf = metrics.sttRtf?.takeUnless { failed }
  val peakRss = metrics.peakRssKb?.takeUnless { failed }
  val modelId = result.modelId

  Row(
    verticalAlignment = Alignment.Top,
    modifier = Modifier
      .padding(vertical = 2.dp)
      .testTag("matrix_row_${modelId.name}"),
  ) {
    MatrixTextCell(ModelCatalog.findById(modelId).displayName, MATRIX_MODEL_WIDTH, bold = true)
    MatrixTextCell(result.voice, MATRIX_VOICE_WIDTH)
    MatrixValueCell(
      value = ttfa?.let { "$it ms" } ?: "—",
      width = MATRIX_NUMERIC_WIDTH,
      isBest = ttfa != null && bests.ttfaMs == ttfa,
      bestTag = "matrix_best_ttfa_${modelId.name}",
    )
    MatrixValueCell(
      value = ttsRtf?.let { String.format(Locale.US, "%.3fx", it) } ?: "—",
      width = MATRIX_NUMERIC_WIDTH,
      isBest = ttsRtf != null && matchesBest(ttsRtf, bests.ttsRtf),
      bestTag = "matrix_best_tts_rtf_${modelId.name}",
    )
    MatrixValueCell(
      value = sttRtf?.let { String.format(Locale.US, "%.3fx", it) } ?: "—",
      width = MATRIX_NUMERIC_WIDTH,
      isBest = sttRtf != null && matchesBest(sttRtf, bests.sttRtf),
      bestTag = "matrix_best_stt_rtf_${modelId.name}",
    )
    MatrixValueCell(
      value = peakRss?.let { String.format(Locale.US, "%.1f MB", it / 1024.0) } ?: "—",
      width = MATRIX_PEAK_WIDTH,
      isBest = peakRss != null && bests.peakRssKb == peakRss,
      bestTag = "matrix_best_peak_rss_${modelId.name}",
    )
    MatrixTranscriptCell(
      text = if (failed) "Error: ${metrics.error}" else metrics.transcript?.takeIf { it.isNotBlank() } ?: "—",
      isError = failed,
      width = MATRIX_TRANSCRIPT_WIDTH,
    )
  }
}

@Composable
private fun MatrixTextCell(
  text: String,
  width: Dp,
  bold: Boolean = false,
) {
  Box(modifier = Modifier.width(width).padding(horizontal = 4.dp, vertical = 4.dp)) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
      maxLines = 4,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun MatrixTranscriptCell(
  text: String,
  isError: Boolean,
  width: Dp,
) {
  Box(modifier = Modifier.width(width).padding(horizontal = 4.dp, vertical = 4.dp)) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
      maxLines = 8,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun MatrixValueCell(
  value: String,
  width: Dp,
  isBest: Boolean,
  bestTag: String,
) {
  Box(modifier = Modifier.width(width).padding(horizontal = 2.dp, vertical = 2.dp)) {
    Box(
      modifier = Modifier
        .background(
          color = if (isBest) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
          shape = RoundedCornerShape(4.dp),
        )
        .padding(horizontal = 4.dp, vertical = 2.dp)
        .then(if (isBest) Modifier.testTag(bestTag) else Modifier),
    ) {
      Text(
        text = if (isBest) "★ $value" else value,
        style = MaterialTheme.typography.labelMedium,
        color = if (isBest) {
          MaterialTheme.colorScheme.onTertiaryContainer
        } else {
          MaterialTheme.colorScheme.onSurface
        },
        fontWeight = if (isBest) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1,
      )
    }
  }
}

private fun computeMatrixBestValues(results: List<BenchmarkMatrixResult>): MatrixBestValues {
  val successful = results.map { it.metrics }.filter { it.error.isNullOrBlank() }
  return MatrixBestValues(
    ttfaMs = successful.mapNotNull { it.timeToFirstAudioMs }.minOrNull(),
    ttsRtf = successful.mapNotNull { it.ttsRtf?.takeIf { value -> value.isFinite() } }.minOrNull(),
    sttRtf = successful.mapNotNull { it.sttRtf?.takeIf { value -> value.isFinite() } }.minOrNull(),
    peakRssKb = successful.mapNotNull { it.peakRssKb }.minOrNull(),
  )
}

private fun matchesBest(value: Double, best: Double?): Boolean =
  best != null && abs(value - best) <= 1e-9
