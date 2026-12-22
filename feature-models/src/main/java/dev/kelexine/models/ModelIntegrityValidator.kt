// Author: kelexine <https://github.com/kelexine>
// Purpose: Model integrity validator (GGUF magic/header, JSON syntax, SHA-256 checksums, storage checks).

package dev.kelexine.models

import android.os.StatFs
import dev.kelexine.nativebridge.PhononEngineManager
import dev.kelexine.nativebridge.SpeechRuntime
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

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

  private data class CachedDigest(
    val size: Long,
    val lastModifiedMs: Long,
    val sha256: String,
  )

  private val sha256Cache = ConcurrentHashMap<String, CachedDigest>()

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

  /** Return the SHA-256 of `file`, reusing a cached digest when size and mtime are unchanged. */
  internal fun cachedSha256Hex(file: File): String {
    val size = file.length()
    val lastModifiedMs = file.lastModified()
    val key = file.absolutePath
    val cached = sha256Cache[key]
    if (cached != null && cached.size == size && cached.lastModifiedMs == lastModifiedMs) {
      return cached.sha256
    }
    val computed = sha256Hex(file)
    sha256Cache[key] = CachedDigest(size, lastModifiedMs, computed)
    return computed
  }

  /** Seed the digest cache for a file whose SHA-256 was just computed during download verification. */
  internal fun rememberSha256(file: File, sha256: String) {
    sha256Cache[file.absolutePath] = CachedDigest(file.length(), file.lastModified(), sha256)
  }

  /** Drop any cached digest for `file` before replacing or deleting it. */
  internal fun invalidateSha256(file: File) {
    sha256Cache.remove(file.absolutePath)
  }

  /** Clear all cached digests (used after deleting a bundle or in tests). */
  fun clearSha256Cache() {
    sha256Cache.clear()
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
        invalidateSha256(file)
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
      val actualSha = cachedSha256Hex(file)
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
