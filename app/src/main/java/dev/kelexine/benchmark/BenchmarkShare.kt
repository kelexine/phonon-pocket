// Author: kelexine <https://github.com/kelexine>
// Purpose: Android share-sheet export of benchmark history as versioned JSON.

package dev.kelexine.benchmark

import android.app.Activity
import android.content.Context
import android.content.Intent

/** Opens the system share sheet with pretty-printed benchmark history JSON. */
fun shareBenchmarkHistory(
  context: Context,
  records: List<BenchmarkRecord>,
  exportedAtMs: Long = System.currentTimeMillis(),
): Result<Unit> {
  if (records.isEmpty()) {
    return Result.failure(IllegalStateException("No benchmark history to share."))
  }
  return runCatching {
    val json = BenchmarkHistoryJson.encodeExport(records, exportedAtMs)
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
      type = "application/json"
      putExtra(Intent.EXTRA_SUBJECT, "Phonon Pocket benchmark history")
      putExtra(Intent.EXTRA_TEXT, json)
    }
    val chooser = Intent.createChooser(sendIntent, "Share benchmark history")
    if (context !is Activity) {
      chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
  }
}
