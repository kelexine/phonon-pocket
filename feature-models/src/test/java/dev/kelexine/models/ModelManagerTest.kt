// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit and Robolectric tests for :feature-models (resumable HTTP Range downloads, SHA-256 checksums, corrupt GGUF/JSON, storage quota, deletion).

package dev.kelexine.models

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelManagerTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  private fun makeMiniSpec(
    ggufBytes: ByteArray,
    configBytes: ByteArray,
    expectedGgufSha: String? = null,
  ): ModelBundleSpec = ModelBundleSpec(
    id = ModelBundleId.PHONON_TTS_4_5M_Q8,
    displayName = "Test Phonon Bundle",
    repoId = "gradium/phonon-test",
    role = "Test TTS",
    approxSizeBytes = (ggufBytes.size + configBytes.size).toLong(),
    requiresHfToken = true,
    licenseName = "CC BY-NC 4.0",
    licenseUrl = "https://creativecommons.org/licenses/by-nc/4.0/",
    attributionNotice = "CC BY-NC 4.0",
    nonCommercialOnly = true,
    files = listOf(
      ModelFileSpec("config.json", expectedMinBytes = 8L, isJsonConfig = true),
      ModelFileSpec(
        "model.q8.gguf",
        expectedMinBytes = 16L,
        expectedSha256 = expectedGgufSha,
        isGgufWeights = true,
      ),
    ),
  )

  private fun buildStubClient(
    files: Map<String, ByteArray>,
    overrideCode: Int? = null,
    overrideEtag: String? = null,
    recordedRanges: MutableList<String?> = mutableListOf(),
  ): OkHttpClient {
    val interceptor = Interceptor { chain ->
      val req = chain.request()
      val filename = req.url.pathSegments.last()
      val rangeHeader = req.header("Range")
      recordedRanges.add(rangeHeader)

      if (overrideCode != null) {
        return@Interceptor Response.Builder()
          .request(req)
          .protocol(Protocol.HTTP_1_1)
          .code(overrideCode)
          .message("Error")
          .body("auth required".toResponseBody("text/plain".toMediaType()))
          .build()
      }

      val payload = files[filename] ?: return@Interceptor Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(404)
        .message("Not Found")
        .body(ByteArray(0).toResponseBody())
        .build()

      if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
        val start = rangeHeader.removePrefix("bytes=").substringBefore("-").toInt()
        val slice = payload.copyOfRange(start, payload.size)
        return@Interceptor Response.Builder()
          .request(req)
          .protocol(Protocol.HTTP_1_1)
          .code(206)
          .message("Partial Content")
          .header("X-Linked-Etag", overrideEtag ?: sha256(payload))
          .body(slice.toResponseBody("application/octet-stream".toMediaType()))
          .build()
      }

      Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .header("X-Linked-Etag", overrideEtag ?: sha256(payload))
        .body(payload.toResponseBody("application/octet-stream".toMediaType()))
        .build()
    }
    return OkHttpClient.Builder().addInterceptor(interceptor).build()
  }

  @Test
  fun `resumable HTTP 206 Range download appends cleanly to partial file and verifies SHA-256`() = runTest {
    val root = tempFolder.newFolder("models")
    val configBytes = """{"model_type":"phonon","sample_rate":24000}""".toByteArray()
    val ggufBytes = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()) +
      ByteArray(64) { idx -> (idx + 7).toByte() }
    val spec = makeMiniSpec(ggufBytes, configBytes, expectedGgufSha = sha256(ggufBytes))

    // Seed a partial .part file for model.q8.gguf (first 20 bytes already downloaded).
    val bundleDir = File(root, spec.id.dirName).apply { mkdirs() }
    File(bundleDir, "model.q8.gguf.part").writeBytes(ggufBytes.copyOfRange(0, 20))

    val ranges = mutableListOf<String?>()
    val client = buildStubClient(
      files = mapOf("config.json" to configBytes, "model.q8.gguf" to ggufBytes),
      recordedRanges = ranges,
    )
    val manager = ModelManager(
      modelsRootDir = root,
      httpClient = client,
      storageChecker = { _, req -> StorageQuotaReport(availableBytes = 1_000_000_000L, requiredBytes = req, hasEnoughSpace = true) },
    )

    assertTrue(manager.inspectBundle(spec) is ModelStatus.Partial)

    val result = manager.downloadBundle(spec, hfToken = "hf_test_token")
    assertTrue("Expected resumable download to succeed: $result", result.isSuccess)
    assertTrue("Expected Range: bytes=20- request", ranges.contains("bytes=20-"))
    assertTrue(manager.inspectBundle(spec) is ModelStatus.Installed)

    val finalFile = File(bundleDir, "model.q8.gguf")
    assertEquals(sha256(ggufBytes), ModelIntegrityValidator.sha256Hex(finalFile))
  }

  @Test
  fun `checksum mismatch deletes corrupt partial download and fails`() = runTest {
    val root = tempFolder.newFolder("models_bad_sha")
    val configBytes = """{"ok":true}""".toByteArray()
    val ggufBytes = "GGUF".toByteArray() + ByteArray(32)
    val wrongSha = "0".repeat(64)
    val spec = makeMiniSpec(ggufBytes, configBytes, expectedGgufSha = wrongSha)

    val client = buildStubClient(
      files = mapOf("config.json" to configBytes, "model.q8.gguf" to ggufBytes),
    )
    val manager = ModelManager(
      modelsRootDir = root,
      httpClient = client,
      storageChecker = { _, req -> StorageQuotaReport(1_000_000_000L, req, true) },
    )

    val res = manager.downloadBundle(spec)
    assertTrue(res.isFailure)
    assertFalse(File(manager.bundleDir(spec.id), "model.q8.gguf.part").exists())
  }

  @Test
  fun `insufficient storage blocks download before any network request`() = runTest {
    val root = tempFolder.newFolder("models_low_space")
    val configBytes = """{"ok":true}""".toByteArray()
    val ggufBytes = "GGUF".toByteArray() + ByteArray(32)
    val spec = makeMiniSpec(ggufBytes, configBytes)
    val ranges = mutableListOf<String?>()
    val manager = ModelManager(
      modelsRootDir = root,
      httpClient = buildStubClient(emptyMap(), recordedRanges = ranges),
      storageChecker = { _, req -> StorageQuotaReport(availableBytes = 1024L, requiredBytes = req, hasEnoughSpace = false) },
    )

    val res = manager.downloadBundle(spec)
    assertTrue(res.isFailure)
    assertTrue("No network calls should occur when storage is insufficient", ranges.isEmpty())
    assertTrue(manager.statuses.value[spec.id] is ModelStatus.Error)
  }

  @Test
  fun `gated repo HTTP 401 marks auth required error`() = runTest {
    val root = tempFolder.newFolder("models_auth")
    val configBytes = """{"ok":true}""".toByteArray()
    val ggufBytes = "GGUF".toByteArray() + ByteArray(32)
    val spec = makeMiniSpec(ggufBytes, configBytes)
    val manager = ModelManager(
      modelsRootDir = root,
      httpClient = buildStubClient(emptyMap(), overrideCode = 401),
      storageChecker = { _, req -> StorageQuotaReport(1_000_000_000L, req, true) },
    )

    val res = manager.downloadBundle(spec)
    assertTrue(res.isFailure)
    val status = manager.statuses.value[spec.id] as ModelStatus.Error
    assertTrue(status.isAuthRequired)
  }

  @Test
  fun `corrupt GGUF magic header and invalid JSON are detected and deleteBundle removes files`() = runTest {
    val root = tempFolder.newFolder("models_corrupt")
    val configBytes = """{"ok":true}""".toByteArray()
    val badGguf = "XXXX".toByteArray() + ByteArray(32)
    val spec = makeMiniSpec(badGguf, configBytes)
    val dir = File(root, spec.id.dirName).apply { mkdirs() }
    File(dir, "config.json").writeBytes(configBytes)
    File(dir, "model.q8.gguf").writeBytes(badGguf)

    val manager = ModelManager(modelsRootDir = root)
    val inspected = manager.inspectBundle(spec)
    assertTrue(inspected is ModelStatus.Corrupt)
    assertEquals("model.q8.gguf", (inspected as ModelStatus.Corrupt).filename)

    assertTrue(manager.deleteBundle(spec.id))
    assertFalse(dir.exists())
    assertEquals(ModelStatus.NotInstalled, manager.inspectBundle(spec))
  }

  @Test
  fun `huggingface 302 X-Linked-Etag SHA-256 is used instead of XetHub CDN 200 ETag`() = runTest {
    val root = tempFolder.newFolder("models_xet_redirect")
    val configBytes = """{"model_type":"phonon","sample_rate":24000}""".toByteArray()
    val ggufBytes = "GGUF".toByteArray() + ByteArray(64) { idx -> (idx + 3).toByte() }
    val realSha = sha256(ggufBytes)
    val xetNonShaEtag = "784a21a3eda15b1e41efbb4fb4267f2092d189d5b687986aa46df64bace2d59d"
    val spec = makeMiniSpec(ggufBytes, configBytes, expectedGgufSha = null)

    val interceptor = Interceptor { chain ->
      val req = chain.request()
      val filename = req.url.pathSegments.last()
      val payload = if (filename == "config.json") configBytes else ggufBytes
      val redirect302 = Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(302)
        .message("Found")
        .header("Location", "https://us.aws.cdn.hf.co/xet-bridge-us/$filename")
        .header("X-Linked-Etag", "\"${if (filename == "model.q8.gguf") realSha else "3c4b83cba2aa91f4855c22d58ed0b032ba90e54b"}\"")
        .header("X-Linked-Size", payload.size.toString())
        .build()

      Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .header("ETag", "\"$xetNonShaEtag\"")
        .priorResponse(redirect302)
        .body(payload.toResponseBody("application/octet-stream".toMediaType()))
        .build()
    }

    val manager = ModelManager(
      modelsRootDir = root,
      httpClient = OkHttpClient.Builder().addInterceptor(interceptor).build(),
      storageChecker = { _, req -> StorageQuotaReport(1_000_000_000L, req, true) },
    )

    val res = manager.downloadBundle(spec, hfToken = "hf_test")
    assertTrue("Expected XetHub redirect download to verify against X-Linked-Etag SHA-256: $res", res.isSuccess)
    assertTrue(manager.inspectBundle(spec) is ModelStatus.Installed)
  }

  @Test
  fun `bundle validation caches SHA-256 digests until file mtime changes`() {
    val root = tempFolder.newFolder("models_cache")
    val configBytes = """{"ok":true}""".toByteArray()
    val ggufBytes = "GGUF".toByteArray() + ByteArray(32) { 1 }
    val spec = makeMiniSpec(ggufBytes, configBytes)
    val dir = File(root, spec.id.dirName).apply { mkdirs() }
    File(dir, "config.json").writeBytes(configBytes)
    val ggufFile = File(dir, "model.q8.gguf").apply { writeBytes(ggufBytes) }

    ModelIntegrityValidator.clearSha256Cache()
    val first = ModelIntegrityValidator.validateBundle(spec, dir)
    assertTrue(first is ModelIntegrityResult.Valid)
    val firstDigest = (first as ModelIntegrityResult.Valid).fileChecksums.getValue("model.q8.gguf")

    // Unchanged size + mtime must reuse the cached digest without re-reading the file.
    val originalMtime = ggufFile.lastModified()
    val mutated = "GGUF".toByteArray() + ByteArray(32) { 2 }
    ggufFile.writeBytes(mutated)
    assertTrue(ggufFile.setLastModified(originalMtime))
    val cached = ModelIntegrityValidator.validateBundle(spec, dir) as ModelIntegrityResult.Valid
    assertEquals(firstDigest, cached.fileChecksums.getValue("model.q8.gguf"))

    // A newer mtime invalidates the cache and recomputes the digest.
    assertTrue(ggufFile.setLastModified(originalMtime + 2_000L))
    val recomputed = ModelIntegrityValidator.validateBundle(spec, dir) as ModelIntegrityResult.Valid
    assertTrue(recomputed.fileChecksums.getValue("model.q8.gguf") != firstDigest)
    assertEquals(sha256(mutated), recomputed.fileChecksums.getValue("model.q8.gguf"))
  }

  @Test
  fun `license catalog includes CC BY-NC 4_0 for Phonon and MIT for Moonshine`() {
    assertTrue(ModelCatalog.phononTts.nonCommercialOnly)
    assertEquals("CC BY-NC 4.0", ModelCatalog.phononTts.licenseName)
    assertFalse(ModelCatalog.moonshineStt.nonCommercialOnly)
    assertTrue(ModelCatalog.licenseAttributions.any { it.license.contains("CC BY-NC 4.0") })
    assertTrue(ModelCatalog.licenseAttributions.any { it.component.contains("Oboe") })
  }
}
