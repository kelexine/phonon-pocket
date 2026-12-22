// Author: kelexine <https://github.com/kelexine>
// Purpose: Model integrity validator (GGUF magic/header, JSON syntax, SHA-256 checksums, storage checks).

package com.phonon.pocket.models

import android.os.StatFs
import com.phonon.pocket.nativebridge.PhononEngineManager
import com.phonon.pocket.nativebridge.SpeechRuntime
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** Storage space availability report for the models directory. */
data class StorageQuotaReport(
  val availableBytes: Long,
  val requiredBytes: Long,
  val hasEnoughSpace: Boolean,
)

/** Validation result for an installed model bundle on disk. */
sealed interface ModelIntegrityResult {
  data class Valid(val totalBytes: Long, val fileChecksums: Map<String, String>) : ModelIntegrityResult
  data class MissingFiles(val missing: List<String>) : ModelIntegrityResult
  data class CorruptFile(val filename: String, val reason: String) : ModelIntegrityResult
}

object ModelIntegrityValidator {
  /** Reserve 64 MiB safety headroom above model size so Android never hits low-storage failure. */
  const val SAFETY_HEADROOM_BYTES: Long = 64L * 1024L * 1024L
  private val GGUF_MAGIC = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())

  /** Check available internal storage for `targetDir` before starting a download. */
  fun checkStorage(targetDir: File, requiredBytes: Long): StorageQuotaReport {
    targetDir.mkdirs()
    val probe = if (targetDir.exists()) targetDir else targetDir.parentFile ?: targetDir
    val available = runCatching { StatFs(probe.absolutePath).availableBytes }.getOrDefault(0L)
    val neededWithHeadroom = requiredBytes + SAFETY_HEADROOM_BYTES
    return StorageQuotaReport(
      availableBytes = available,
      requiredBytes = neededWithHeadroom,
      hasEnoughSpace = available >= neededWithHeadroom,
    )
  }

  /** Compute lowercase hex SHA-256 checksum of a file without loading it all into RAM. */
  fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(64 * 1024)
    FileInputStream(file).use { input ->
      while (true) {
        val read = input.read(buf)
        if (read <= 0) break
        digest.update(buf, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  /** Validate every required file in `bundleDir` for presence, size, GGUF header, JSON syntax, and SHA-256. */
  fun validateBundle(
    spec: ModelBundleSpec,
    bundleDir: File,
    runtime: SpeechRuntime = PhononEngineManager,
    storedChecksums: Map<String, String> = emptyMap(),
  ): ModelIntegrityResult {
    val missing = mutableListOf<String>()
    var totalBytes = 0L
    val computedChecksums = linkedMapOf<String, String>()

    for (fileSpec in spec.files) {
      val file = File(bundleDir, fileSpec.filename)
      if (!file.exists() || !file.isFile) {
        missing.add(fileSpec.filename)
        continue
      }
      val size = file.length()
      if (size < fileSpec.expectedMinBytes) {
        return ModelIntegrityResult.CorruptFile(
          filename = fileSpec.filename,
          reason = "Truncated file ($size bytes < expected minimum ${fileSpec.expectedMinBytes} bytes)",
        )
      }
      if (fileSpec.isJsonConfig) {
        val jsonOk = runCatching {
          JSONObject(file.readText(Charsets.UTF_8))
          true
        }.getOrDefault(false)
        if (!jsonOk) {
          return ModelIntegrityResult.CorruptFile(fileSpec.filename, "Invalid JSON syntax")
        }
      }
      if (fileSpec.isGgufWeights) {
        if (!hasValidGgufMagic(file)) {
          return ModelIntegrityResult.CorruptFile(fileSpec.filename, "Invalid GGUF magic header")
        }
        if (runtime.isNativeAvailable) {
          val tensorCount = runtime.validateGgufHeader(file.absolutePath)
          if (tensorCount <= 0) {
            return ModelIntegrityResult.CorruptFile(
              fileSpec.filename,
              "GGUF tensor header verification failed (corrupt weights)",
            )
          }
        }
      }
      val expectedSha = fileSpec.expectedSha256 ?: storedChecksums[fileSpec.filename]
      val actualSha = sha256Hex(file)
      if (!expectedSha.isNullOrBlank() && !expectedSha.equals(actualSha, ignoreCase = true)) {
        return ModelIntegrityResult.CorruptFile(
          filename = fileSpec.filename,
          reason = "SHA-256 mismatch (expected ${expectedSha.take(12)}..., got ${actualSha.take(12)}...)",
        )
      }
      computedChecksums[fileSpec.filename] = actualSha
      totalBytes += size
    }

    if (missing.isNotEmpty()) {
      return ModelIntegrityResult.MissingFiles(missing)
    }
    return ModelIntegrityResult.Valid(totalBytes, computedChecksums)
  }

  internal fun hasValidGgufMagic(file: File): Boolean {
    if (file.length() < 4) return false
    val header = ByteArray(4)
    FileInputStream(file).use { input ->
      if (input.read(header) != 4) return false
    }
    return header.contentEquals(GGUF_MAGIC)
  }
}
