// Author: kelexine <https://github.com/kelexine>
// Purpose: Lab benchmark history cards with previous/baseline regression badges and JSON export action.

package dev.kelexine.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kelexine.benchmark.BenchmarkComparison
import dev.kelexine.benchmark.BenchmarkRecord
import dev.kelexine.benchmark.computeBenchmarkComparisons
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private const val RECENT_HISTORY_LIMIT = 10
private const val NEUTRAL_DELTA_THRESHOLD_PERCENT = 0.05

private val HISTORY_TIMESTAMP_FORMATTER: DateTimeFormatter =
  DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US).withZone(ZoneId.systemDefault())

@Composable
fun BenchmarkHistorySection(
  history: List<BenchmarkRecord>,
  historyError: String?,
  onShareHistory: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val comparisons = remember(history) { computeBenchmarkComparisons(history) }
  var showAll by rememberSaveable { mutableStateOf(false) }

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    modifier = modifier
      .fillMaxWidth()
      .testTag("benchmark_history_card"),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      HistoryCardHeader(historySize = history.size, onShareHistory = onShareHistory)
      Text(
        text = "Successful runs are saved locally. Deltas compare identical model, voice, and utterance; lower is better and negative percentages are improvements.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (!historyError.isNullOrBlank()) {
        HistoryErrorBanner(historyError)
      }
      if (history.isEmpty()) {
        Text(
          text = "No saved benchmark runs yet. Run a device benchmark above to start tracking regressions.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag("benchmark_history_empty"),
        )
      } else {
        val visible = if (showAll) history else history.take(RECENT_HISTORY_LIMIT)
        visible.forEachIndexed { index, record ->
          BenchmarkHistoryItem(
            record = record,
            comparison = comparisons[record.id],
            index = index,
          )
        }
        if (history.size > RECENT_HISTORY_LIMIT) {
          TextButton(
            onClick = { showAll = !showAll },
            modifier = Modifier.testTag("history_show_all_button"),
          ) {
            Text(if (showAll) "Show recent $RECENT_HISTORY_LIMIT" else "Show all ${history.size} runs")
          }
        }
      }
    }
  }
}

@Composable
private fun HistoryCardHeader(
  historySize: Int,
  onShareHistory: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.Default.History,
        contentDescription = "Benchmark history",
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(22.dp),
      )
      Text(
        text = "Benchmark History & Regression Diff",
        style = MaterialTheme.typography.titleMedium,
      )
    }
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
        text = "$historySize saved ${if (historySize == 1) "run" else "runs"}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      OutlinedButton(
        onClick = onShareHistory,
        enabled = historySize > 0,
        modifier = Modifier.testTag("share_benchmark_history_button"),
      ) {
        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Share JSON")
      }
    }
  }
}

@Composable
private fun HistoryErrorBanner(message: String) {
  Surface(
    color = MaterialTheme.colorScheme.errorContainer,
    shape = MaterialTheme.shapes.small,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("benchmark_history_error"),
  ) {
    Text(
      text = message,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onErrorContainer,
      modifier = Modifier.padding(10.dp),
    )
  }
}

@Composable
private fun BenchmarkHistoryItem(
  record: BenchmarkRecord,
  comparison: BenchmarkComparison?,
  index: Int,
) {
  Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("benchmark_history_item_$index"),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      HistoryItemHeader(record)
      if (record.phrase.isNotBlank()) {
        Text(
          text = "“${record.phrase}”",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      HistoryMetricRow(
        label = "TTFA",
        value = record.metrics.timeToFirstAudioMs?.let { "$it ms" } ?: "—",
        previousPercent = comparison?.previous?.ttfaPercent,
        baselinePercent = comparison?.baseline?.ttfaPercent,
      )
      HistoryMetricRow(
        label = "TTS RTF",
        value = record.metrics.ttsRtf?.let { formatRtf(it) } ?: "—",
        previousPercent = comparison?.previous?.ttsRtfPercent,
        baselinePercent = comparison?.baseline?.ttsRtfPercent,
      )
      HistoryMetricRow(
        label = "STT RTF",
        value = record.metrics.sttRtf?.let { formatRtf(it) } ?: "—",
        previousPercent = comparison?.previous?.sttRtfPercent,
        baselinePercent = comparison?.baseline?.sttRtfPercent,
      )
      HistoryMetricRow(
        label = "Peak RSS",
        value = record.metrics.peakRssKb?.let { formatMegabytes(it / 1024.0) } ?: "—",
        previousPercent = comparison?.previous?.peakRssPercent,
        baselinePercent = comparison?.baseline?.peakRssPercent,
      )
      val transcript = record.metrics.transcript
      if (!transcript.isNullOrBlank()) {
        Text(
          text = "STT: $transcript",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun HistoryItemHeader(record: BenchmarkRecord) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = record.modelDisplayName,
        style = MaterialTheme.typography.titleSmall,
      )
      Text(
        text = "${formatTimestamp(record.timestampMs)} · Voice: ${record.voice}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun HistoryMetricRow(
  label: String,
  value: String,
  previousPercent: Double?,
  baselinePercent: Double?,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      modifier = Modifier.width(58.dp),
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.primary,
      maxLines = 1,
      modifier = Modifier.weight(1f),
    )
    previousPercent?.let { DeltaBadge(label = "prev", percent = it) }
    baselinePercent?.let { DeltaBadge(label = "base", percent = it) }
  }
}

@Composable
private fun DeltaBadge(label: String, percent: Double) {
  val improved = percent < -NEUTRAL_DELTA_THRESHOLD_PERCENT
  val regressed = percent > NEUTRAL_DELTA_THRESHOLD_PERCENT
  val containerColor = when {
    improved -> MaterialTheme.colorScheme.tertiaryContainer
    regressed -> MaterialTheme.colorScheme.errorContainer
    else -> MaterialTheme.colorScheme.surfaceVariant
  }
  val contentColor = when {
    improved -> MaterialTheme.colorScheme.onTertiaryContainer
    regressed -> MaterialTheme.colorScheme.onErrorContainer
    else -> MaterialTheme.colorScheme.onSurfaceVariant
  }
  Surface(
    color = containerColor,
    shape = MaterialTheme.shapes.small,
  ) {
    Text(
      text = "$label ${formatSignedPercent(percent)}",
      style = MaterialTheme.typography.labelSmall,
      color = contentColor,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )
  }
}

private fun formatTimestamp(timestampMs: Long): String =
  HISTORY_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(timestampMs))

private fun formatRtf(value: Double): String = String.format(Locale.US, "%.3fx", value)

private fun formatMegabytes(mb: Double): String = String.format(Locale.US, "%.1f MB", mb)

private fun formatSignedPercent(percent: Double): String {
  val normalized = if (abs(percent) < NEUTRAL_DELTA_THRESHOLD_PERCENT) 0.0 else percent
  return String.format(Locale.US, "%+.1f%%", normalized)
}
