// Author: kelexine <https://github.com/kelexine>
// Purpose: Network and disk side of the updater: fetch the latest release, download and verify its APK.

package dev.kelexine.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateRepository(
  private val updatesDir: File,
  private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .followSslRedirects(false)
    .build(),
  private val latestReleaseUrl: String =
    "https://api.github.com/repos/${UpdateLogic.REPOSITORY}/releases/latest",
) {
  /** Latest usable release, or null when the repository has none. */
  suspend fun latestRelease(): ReleaseInfo? = withContext(Dispatchers.IO) {
    get(latestReleaseUrl).use { response ->
      if (response.code == 404) return@withContext null
      ReleaseParser.parse(response.requireBody().string())
    }
  }

  /** Downloads the APK and returns it only if its SHA-256 matches the published checksum. */
  suspend fun download(release: ReleaseInfo, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
    val name = UpdateLogic.apkAssetName(release.tag)
    val expected = get(release.checksumsUrl).use {
      UpdateLogic.checksumFor(it.requireBody().string(), name)
    } ?: throw IOException("Release has no checksum for $name")

    updatesDir.deleteRecursively()
    if (!updatesDir.mkdirs()) throw IOException("Cannot create update folder")
    if (release.apkSizeBytes > MAX_APK_BYTES) throw IOException("Update is unexpectedly large")
    if (updatesDir.usableSpace < release.apkSizeBytes * 2) throw IOException("Not enough storage for the update")

    val partial = File(updatesDir, "$name.part")
    val digest = MessageDigest.getInstance("SHA-256")
    try {
      get(release.apkUrl).use { response ->
        val body = response.requireBody()
        val total = release.apkSizeBytes.takeIf { it > 0 } ?: body.contentLength()
        var written = 0L
        var lastPercent = -1
        partial.outputStream().use { out ->
          val input = body.byteStream()
          val buffer = ByteArray(64 * 1024)
          while (true) {
            ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            written += read
            if (written > MAX_APK_BYTES) throw IOException("Update is unexpectedly large")
            out.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            val percent = if (total > 0) (written * 100 / total).toInt().coerceIn(0, 100) else 0
            if (percent != lastPercent) {
              lastPercent = percent
              onProgress(percent / 100f)
            }
          }
        }
      }
      val actual = digest.digest().joinToString("") { "%02x".format(it) }
      if (actual != expected) throw IOException("Checksum mismatch; the download was discarded")
      val apk = File(updatesDir, name)
      if (!partial.renameTo(apk)) throw IOException("Cannot save the update")
      apk
    } finally {
      partial.delete()
    }
  }

  private fun get(url: String): Response =
    client.newCall(
      Request.Builder().url(url).header("User-Agent", "PhononPocket-Updater").build(),
    ).execute()

  private fun Response.requireBody() =
    body?.takeIf { isSuccessful } ?: throw IOException("Update server returned HTTP $code")

  private companion object {
    const val MAX_APK_BYTES = 300L * 1024 * 1024
  }
}
