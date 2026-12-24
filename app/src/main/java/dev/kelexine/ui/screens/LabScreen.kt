// Author: kelexine <https://github.com/kelexine>
// Purpose: Dedicated on-device benchmark Lab screen (single benchmark, A/B matrix, history and regression diffs).

package dev.kelexine.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.kelexine.nativebridge.BenchmarkMetrics
import dev.kelexine.viewmodel.PhononUiState
import java.util.Locale

internal const val DEFAULT_BENCHMARK_PHRASE =
  "Phonon Pocket measures on-device speech load time, real-time factor, and peak RSS."

@Composable
fun LabScreen(
  state: PhononUiState,
  onRunBenchmark: (String) -> Unit,
  onRunMatrix: (String) -> Unit,
  onCancelMatrix: () -> Unit,
  onShareHistory: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var benchmarkPhrase by rememberSaveable { mutableStateOf(DEFAULT_BENCHMARK_PHRASE) }

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp)
      .testTag("lab_screen_list"),
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = "Lab",
          style = MaterialTheme.typography.headlineMedium,
        )
        Text(
          text = "Real-device speech benchmarks: cold/warm load, TTFA, RTF, memory, and model comparison.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    item {
      BenchmarkCard(
        state = state,
        phrase = benchmarkPhrase,
        onPhraseChange = { benchmarkPhrase = it },
        onRunBenchmark = { onRunBenchmark(benchmarkPhrase) },
      )
    }

    item {
      BenchmarkMatrixSection(
        state = state,
        phrase = benchmarkPhrase,
        onRunMatrix = onRunMatrix,
        onCancelMatrix = onCancelMatrix,
      )
    }

    item {
      BenchmarkHistorySection(
        history = state.benchmarkHistory,
        historyError = state.benchmarkHistoryError,
        onShareHistory = onShareHistory,
      )
    }
  }
}

@Composable
private fun BenchmarkCard(
  state: PhononUiState,
  phrase: String,
  onPhraseChange: (String) -> Unit,
  onRunBenchmark: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val matrixRunning = state.benchmarkMatrix.isRunning
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    modifier = modifier
      .fillMaxWidth()
      .testTag("benchmark_card"),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      BenchmarkCardHeader()
      Text(
        text = "Measures cold/warm load time, TTS & STT real-time factor (RTF < 1.0 = faster than real time), Time-To-First-Audio (TTFA), and Linux VmHWM peak memory directly on this device.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      BenchmarkPhraseField(phrase = phrase, onPhraseChange = onPhraseChange)
      BenchmarkRunButton(
        isRunning = state.isBenchmarkRunning,
        enabled = !state.isBenchmarkRunning && !matrixRunning,
        onRunBenchmark = onRunBenchmark,
      )
      if (matrixRunning && !state.isBenchmarkRunning) {
        Text(
          text = "A/B matrix is running. Wait for it to finish or cancel it before running a single benchmark.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      state.benchmarkMetrics?.let { metrics -> BenchmarkMetricsSummary(metrics) }
    }
  }
}

@Composable
private fun BenchmarkCardHeader() {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = Icons.Default.Speed,
      contentDescription = "On-device benchmark",
      tint = MaterialTheme.colorScheme.secondary,
    )
    Text(
      text = "On-Device Performance Benchmark",
      style = MaterialTheme.typography.titleMedium,
    )
  }
}

@Composable
private fun BenchmarkPhraseField(
  phrase: String,
  onPhraseChange: (String) -> Unit,
) {
  OutlinedTextField(
    value = phrase,
    onValueChange = onPhraseChange,
    label = { Text("Benchmark Utterance") },
    minLines = 2,
    maxLines = 3,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("benchmark_text_input"),
  )
}

@Composable
private fun BenchmarkRunButton(
  isRunning: Boolean,
  enabled: Boolean,
  onRunBenchmark: () -> Unit,
) {
  FilledTonalButton(
    onClick = onRunBenchmark,
    enabled = enabled,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("run_benchmark_button"),
  ) {
    if (isRunning) {
      CircularProgressIndicator(
        strokeWidth = 2.dp,
        modifier = Modifier.size(18.dp),
      )
      Spacer(Modifier.width(10.dp))
      Text("Running Rust Benchmark…")
    } else {
      Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(8.dp))
      Text("Run Device Benchmark")
    }
  }
}

@Composable
private fun BenchmarkMetricsSummary(metrics: BenchmarkMetrics) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    shape = MaterialTheme.shapes.medium,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("benchmark_results_box"),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val error = metrics.error
      if (!error.isNullOrBlank()) {
        Text(
          text = error,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      } else {
        BenchmarkMetricRows(metrics)
      }
    }
  }
}

@Composable
private fun BenchmarkMetricRows(metrics: BenchmarkMetrics) {
  metrics.ttsLoadMs?.let { MetricRow("TTS Load Time", "$it ms") }
  metrics.sttLoadMs?.let { MetricRow("STT Load Time", "$it ms") }
  metrics.timeToFirstAudioMs?.let { MetricRow("Time to First Audio (TTFA)", "$it ms") }
  metrics.ttsRtf?.let { MetricRow("TTS Real-Time Factor (RTF)", String.format(Locale.US, "%.3fx", it)) }
  metrics.sttRtf?.let { MetricRow("STT Real-Time Factor (RTF)", String.format(Locale.US, "%.3fx", it)) }
  metrics.ttsAudioDurationSec?.let { MetricRow("Synthesized Audio", String.format(Locale.US, "%.2f s", it)) }
  metrics.baselineRssKb?.let { MetricRow("Memory Before Run", String.format(Locale.US, "%.1f MB", it / 1024.0)) }
  metrics.currentRssKb?.let { MetricRow("Memory After Run", String.format(Locale.US, "%.1f MB", it / 1024.0)) }
  metrics.peakRssKb?.let { kb ->
    MetricRow(
      if (metrics.peakRssReset) "Peak Memory (this run)" else "Peak Memory (since app start)",
      String.format(Locale.US, "%.1f MB (%d KB)", kb / 1024.0, kb),
    )
  }
  val transcript = metrics.transcript
  if (!transcript.isNullOrBlank()) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
    Text(
      text = "Round-trip STT Transcript:",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = transcript,
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

@Composable
private fun MetricRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.primary,
    )
  }
}
