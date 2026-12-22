// Author: kelexine <https://github.com/kelexine>
// Purpose: Resumable HTTP Range model downloader with SHA-256 checksums, partial recovery, and safe deletion.

package dev.kelexine.models

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Runtime status of one model bundle managed on-device. */
sealed interface ModelStatus {
  data object NotInstalled : ModelStatus
  data class Partial(val bytesOnDisk: Long, val approxTotalBytes: Long) : ModelStatus
  data class Downloading(
    val currentFile: String,
    val fileIndex: Int,
    val totalFiles: Int,
    val bytesDownloaded: Long,
    val totalBytes: Long,
  ) : ModelStatus
  data class Verifying(val currentFile: String) : ModelStatus
  data class Installed(val totalBytes: Long, val checksums: Map<String, String>) : ModelStatus
  data class Corrupt(val filename: String, val reason: String) : ModelStatus
  data class Error(val message: String, val isAuthRequired: Boolean = false) : ModelStatus
}

/** Manages on-device speech weights with resumable Range downloads, checksums, storage checks, and deletion. */
class ModelManager(
  private val modelsRootDir: File,
  private val httpClient: OkHttpClient = defaultClient(),
  private val baseUrlProvider: (repoId: String, filename: String) -> String = { repoId, filename ->
    "https://huggingface.co/$repoId/resolve/main/$filename"
  },
  private val storageChecker: (File, Long) -> StorageQuotaReport = ModelIntegrityValidator::checkStorage,
) {
  companion object {
    private const val CHECKSUMS_MANIFEST = ".checksums.json"

    fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private val _statuses = MutableStateFlow<Map<ModelBundleId, ModelStatus>>(emptyMap())
  val statuses: StateFlow<Map<ModelBundleId, ModelStatus>> = _statuses.asStateFlow()

  fun bundleDir(id: ModelBundleId): File = File(modelsRootDir, id.dirName)

  /** Scan disk for all catalog bundles and refresh status (Installed / Partial / Corrupt / NotInstalled). */
  suspend fun refreshAll(): Map<ModelBundleId, ModelStatus> = withContext(Dispatchers.IO) {
    val updated = linkedMapOf<ModelBundleId, ModelStatus>()
    for (spec in ModelCatalog.allBundles) {
      updated[spec.id] = inspectBundle(spec)
    }
    _statuses.value = updated
    updated
  }

  /** Inspect one bundle directory without mutating files. */
  fun inspectBundle(spec: ModelBundleSpec): ModelStatus {
    val dir = bundleDir(spec.id)
    if (!dir.exists()) return ModelStatus.NotInstalled

    val storedChecksums = readChecksumManifest(dir)
    val hasPartFiles = dir.listFiles()?.any { it.name.endsWith(".part") && it.length() > 0L } == true
    val bytesOnDisk = dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    return when (val check = ModelIntegrityValidator.validateBundle(spec, dir, storedChecksums = storedChecksums)) {
      is ModelIntegrityResult.Valid -> ModelStatus.Installed(check.totalBytes, check.fileChecksums)
      is ModelIntegrityResult.CorruptFile -> ModelStatus.Corrupt(check.filename, check.reason)
      is ModelIntegrityResult.MissingFiles -> {
        if (hasPartFiles || bytesOnDisk > 0L) {
          ModelStatus.Partial(bytesOnDisk = bytesOnDisk, approxTotalBytes = spec.approxSizeBytes)
        } else {
          ModelStatus.NotInstalled
        }
      }
    }
  }

  /**
   * Download or resume `spec` into `bundleDir(spec.id)`.
   *
   * - Verifies free storage space via `StatFs` first.
   * - Resumes any existing `.part` files using `Range: bytes=<offset>-` (handles HTTP 206, 200, and 416).
   * - Verifies server `X-Linked-Etag` SHA-256 when provided, GGUF header, and JSON syntax.
   * - Preserves `.part` files on cancellation or transient failure so the next call resumes cleanly.
   */
  suspend fun downloadBundle(
    spec: ModelBundleSpec,
    hfToken: String? = null,
    forceRedownload: Boolean = false,
  ): Result<File> = withContext(Dispatchers.IO) {
    val dir = bundleDir(spec.id)
    val alreadyOnDisk = dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    val remainingEstimate = (spec.approxSizeBytes - alreadyOnDisk).coerceAtLeast(1024L * 1024L)
    val quota = storageChecker(modelsRootDir, remainingEstimate)
    if (!quota.hasEnoughSpace) {
      val needMb = quota.requiredBytes / (1024 * 1024)
      val availMb = quota.availableBytes / (1024 * 1024)
      val msg = "Not enough storage: need ${needMb} MB free (including safety buffer), only ${availMb} MB available."
      updateStatus(spec.id, ModelStatus.Error(msg))
      return@withContext Result.failure(IOException(msg))
    }

    dir.mkdirs()
    val expectedChecksums = readChecksumManifest(dir).toMutableMap()
    var cumulativeBytes = 0L

    try {
      for ((index, fileSpec) in spec.files.withIndex()) {
        coroutineContext.ensureActive()
        val finalFile = File(dir, fileSpec.filename)
        if (finalFile.exists() && !forceRedownload && finalFile.length() >= fileSpec.expectedMinBytes) {
          cumulativeBytes += finalFile.length()
          continue
        }

        val partFile = File(dir, "${fileSpec.filename}.part")
        if (forceRedownload && partFile.exists()) partFile.delete()
        val existingOffset = if (partFile.exists()) partFile.length() else 0L

        val url = baseUrlProvider(spec.repoId, fileSpec.filename)
        val reqBuilder = Request.Builder()
          .url(url)
          .header("User-Agent", "PhononPocket-Android/1.0")
          .header("Accept-Encoding", "identity")
        if (!hfToken.isNullOrBlank()) {
          reqBuilder.header("Authorization", "Bearer ${hfToken.trim()}")
        }
        if (existingOffset > 0L) {
          reqBuilder.header("Range", "bytes=$existingOffset-")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
          when (resp.code) {
            401, 403 -> {
              val msg = "Hugging Face token required for gated repo '${spec.repoId}' (HTTP ${resp.code}). Accept terms at https://huggingface.co/${spec.repoId} and enter your token."
              updateStatus(spec.id, ModelStatus.Error(msg, isAuthRequired = true))
              return@withContext Result.failure(IOException(msg))
            }
            416 -> {
              // Range not satisfiable -> discard stale partial and fail cleanly so retry starts fresh.
              partFile.delete()
              throw IOException("Partial download offset out of range for ${fileSpec.filename}; cleared partial file.")
            }
            200, 206 -> {
              val isResume = resp.code == 206 && existingOffset > 0L
              val body = resp.body ?: throw IOException("Empty response body for ${fileSpec.filename}")
              val contentLen = body.contentLength()
              val linkedSize = extractLinkedSize(resp)
              val expectedTotalBytes = when {
                linkedSize != null && linkedSize > 0L -> linkedSize
                contentLen > 0L -> if (isResume) existingOffset + contentLen else contentLen
                else -> null
              }
              val fileTotalBytes = expectedTotalBytes ?: spec.approxSizeBytes
              val serverSha = extractLinkedSha256(resp)

              var writtenForFile = if (isResume) existingOffset else 0L
              val outStream = FileOutputStream(partFile, isResume)
              outStream.use { out ->
                body.byteStream().use { input ->
                  val buffer = ByteArray(32 * 1024)
                  var lastEmitMs = 0L
                  while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    writtenForFile += read
                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= 120L) {
                      lastEmitMs = now
                      updateStatus(
                        spec.id,
                        ModelStatus.Downloading(
                          currentFile = fileSpec.filename,
                          fileIndex = index + 1,
                          totalFiles = spec.files.size,
                          bytesDownloaded = cumulativeBytes + writtenForFile,
                          totalBytes = (cumulativeBytes + fileTotalBytes).coerceAtLeast(spec.approxSizeBytes),
                        ),
                      )
                    }
                  }
                  out.flush()
                }
              }

              if (expectedTotalBytes != null && partFile.length() < expectedTotalBytes) {
                throw IOException(
                  "Download interrupted for ${fileSpec.filename} (${partFile.length()} / $expectedTotalBytes bytes). Tap Retry to resume.",
                )
              }

              updateStatus(spec.id, ModelStatus.Verifying(fileSpec.filename))
              val computedSha = ModelIntegrityValidator.sha256Hex(partFile)
              val expectedSha = fileSpec.expectedSha256 ?: serverSha
              if (!expectedSha.isNullOrBlank() && !expectedSha.equals(computedSha, ignoreCase = true)) {
                partFile.delete()
                throw IOException("Checksum mismatch for ${fileSpec.filename}: expected $expectedSha, got $computedSha")
              }
              if (finalFile.exists()) finalFile.delete()
              if (!partFile.renameTo(finalFile)) {
                throw IOException("Failed to finalize downloaded file ${fileSpec.filename}")
              }
              ModelIntegrityValidator.rememberSha256(finalFile, computedSha)
              expectedChecksums[fileSpec.filename] = computedSha
              cumulativeBytes += finalFile.length()
            }
            else -> throw IOException("Failed to download ${fileSpec.filename}: HTTP ${resp.code}")
          }
        }
      }

      writeChecksumManifest(dir, expectedChecksums)
      val integrity = ModelIntegrityValidator.validateBundle(spec, dir, storedChecksums = expectedChecksums)
      when (integrity) {
        is ModelIntegrityResult.Valid -> {
          updateStatus(spec.id, ModelStatus.Installed(integrity.totalBytes, integrity.fileChecksums))
          Result.success(dir)
        }
        is ModelIntegrityResult.CorruptFile -> {
          updateStatus(spec.id, ModelStatus.Corrupt(integrity.filename, integrity.reason))
          Result.failure(IOException("Corrupt model file ${integrity.filename}: ${integrity.reason}"))
        }
        is ModelIntegrityResult.MissingFiles -> {
          val msg = "Incomplete model bundle; missing: ${integrity.missing.joinToString()}"
          updateStatus(spec.id, ModelStatus.Error(msg))
          Result.failure(IOException(msg))
        }
      }
    } catch (ce: CancellationException) {
      // Preserve .part files on disk so user can resume where they left off.
      updateStatus(spec.id, inspectBundle(spec))
      throw ce
    } catch (e: Exception) {
      updateStatus(spec.id, ModelStatus.Error(e.message ?: "Download failed"))
      Result.failure(e)
    }
  }

  /** Delete all model weights and partial files for `id` cleanly and free storage. */
  suspend fun deleteBundle(id: ModelBundleId): Boolean = withContext(Dispatchers.IO) {
    val dir = bundleDir(id)
    ModelCatalog.findById(id).files.forEach { fileSpec ->
      ModelIntegrityValidator.invalidateSha256(File(dir, fileSpec.filename))
    }
    val deleted = !dir.exists() || dir.deleteRecursively()
    updateStatus(id, ModelStatus.NotInstalled)
    deleted
  }

  private fun updateStatus(id: ModelBundleId, status: ModelStatus) {
    _statuses.update { current -> current + (id to status) }
  }

  /**
   * Walk the OkHttp redirect chain to extract Hugging Face's `X-Linked-Etag` SHA-256.
   *
   * Hugging Face LFS/Xet downloads redirect (302) from `huggingface.co` (which sets
   * `X-Linked-Etag: "<sha256>"`) to `cdn.hf.co/xet-bridge-*` (whose final 200/206 `ETag`
   * is a 64-hex Xet CAS hash, NOT the file's SHA-256). We therefore must NEVER fall back
   * to the CDN's `ETag` as a SHA-256 checksum.
   */
  internal fun extractLinkedSha256(response: okhttp3.Response): String? {
    var current: okhttp3.Response? = response
    while (current != null) {
      val linked = extractSha256Header(current.header("X-Linked-Etag"))
      if (linked != null) return linked
      current = current.priorResponse
    }
    return null
  }

  private fun extractLinkedSize(response: okhttp3.Response): Long? {
    var current: okhttp3.Response? = response
    while (current != null) {
      val size = current.header("X-Linked-Size")?.trim()?.toLongOrNull()
      if (size != null && size > 0L) return size
      current = current.priorResponse
    }
    return null
  }

  private fun extractSha256Header(vararg headers: String?): String? {
    val shaRegex = Regex("^[a-fA-F0-9]{64}$")
    for (raw in headers) {
      val cleaned = raw?.trim()?.removePrefix("W/")?.trim('"') ?: continue
      if (shaRegex.matches(cleaned)) return cleaned.lowercase()
    }
    return null
  }

  private fun readChecksumManifest(dir: File): Map<String, String> {
    val file = File(dir, CHECKSUMS_MANIFEST)
    if (!file.exists()) return emptyMap()
    return runCatching {
      val obj = JSONObject(file.readText(Charsets.UTF_8))
      buildMap {
        val keys = obj.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          put(k, obj.getString(k))
        }
      }
    }.getOrDefault(emptyMap())
  }

  private fun writeChecksumManifest(dir: File, checksums: Map<String, String>) {
    val obj = JSONObject()
    checksums.forEach { (k, v) -> obj.put(k, v) }
    File(dir, CHECKSUMS_MANIFEST).writeText(obj.toString(2), Charsets.UTF_8)
  }
}
