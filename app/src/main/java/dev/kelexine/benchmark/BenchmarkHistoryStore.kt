// Author: kelexine <https://github.com/kelexine>
// Purpose: Atomic, fail-closed on-disk persistence for successful benchmark history runs.

package dev.kelexine.benchmark

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Stores benchmark history as versioned JSON, serializing loads and appends behind a mutex. */
class BenchmarkHistoryStore(
  private val historyFile: File,
  private val maxRecords: Int = MAX_BENCHMARK_HISTORY_RECORDS,
) {
  private val mutex = Mutex()

  init {
    require(maxRecords > 0) { "maxRecords must be positive" }
  }

  suspend fun load(): Result<List<BenchmarkRecord>> = mutex.withLock {
    withContext(Dispatchers.IO) {
      runCatching {
        if (!historyFile.exists()) return@runCatching emptyList()
        BenchmarkHistoryJson.decodeHistory(historyFile.readText(Charsets.UTF_8))
          .sortedByDescending { it.timestampMs }
      }.recoverCatching { error ->
        throw IOException("Failed to load benchmark history: ${error.message ?: "unknown error"}", error)
      }
    }
  }

  suspend fun append(record: BenchmarkRecord): Result<List<BenchmarkRecord>> = mutex.withLock {
    withContext(Dispatchers.IO) {
      runCatching {
        val existing = if (historyFile.exists()) {
          BenchmarkHistoryJson.decodeHistory(historyFile.readText(Charsets.UTF_8))
        } else {
          emptyList()
        }
        val updated = (listOf(record) + existing)
          .sortedByDescending { it.timestampMs }
          .take(maxRecords)
        writeAtomically(updated)
        updated
      }.recoverCatching { error ->
        throw IOException("Failed to save benchmark history: ${error.message ?: "unknown error"}", error)
      }
    }
  }

  private fun writeAtomically(records: List<BenchmarkRecord>) {
    val parentDir = historyFile.parentFile
      ?: throw IOException("Benchmark history path has no parent directory.")
    if (!parentDir.exists() && !parentDir.mkdirs()) {
      throw IOException("Could not create benchmark history directory ${parentDir.absolutePath}.")
    }
    val tempFile = File(parentDir, "${historyFile.name}.tmp")
    try {
      tempFile.writeText(BenchmarkHistoryJson.encodeHistory(records), Charsets.UTF_8)
      moveReplacing(tempFile, historyFile)
    } finally {
      if (tempFile.exists()) tempFile.delete()
    }
  }

  private fun moveReplacing(source: File, target: File) {
    try {
      Files.move(
        source.toPath(),
        target.toPath(),
        StandardCopyOption.REPLACE_EXISTING,
        StandardCopyOption.ATOMIC_MOVE,
      )
    } catch (_: AtomicMoveNotSupportedException) {
      Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
  }
}
