// Author: kelexine <https://github.com/kelexine>
// Purpose: Pure update rules: version comparison, asset naming, trusted URLs, and checksum lookup.

package dev.kelexine.update

data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
  override fun compareTo(other: AppVersion): Int =
    compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

  companion object {
    private val PATTERN = Regex("""^v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})(\+[0-9A-Za-z.-]+)?$""")

    /** Parses `v3.1.0` or `v3.1.0+abc123`. Pre-release tags and junk return null. */
    fun parse(text: String): AppVersion? {
      val (major, minor, patch) = PATTERN.matchEntire(text.trim())?.destructured ?: return null
      return AppVersion(major.toInt(), minor.toInt(), patch.toInt())
    }
  }
}

object UpdateLogic {
  const val REPOSITORY = "kelexine/phonon-pocket"
  const val CHECKSUMS_ASSET = "SHA256SUMS.txt"
  const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
  private const val DOWNLOAD_PREFIX = "https://github.com/$REPOSITORY/releases/download/"
  private val HEX_64 = Regex("^[0-9a-fA-F]{64}$")

  fun apkAssetName(tag: String): String = "phonon-pocket-$tag-arm64-v8a.apk"

  fun isTrustedAssetUrl(url: String): Boolean = url.startsWith(DOWNLOAD_PREFIX) && ".." !in url

  fun isNewer(latestTag: String, installedVersion: String): Boolean {
    val latest = AppVersion.parse(latestTag) ?: return false
    val installed = AppVersion.parse(installedVersion) ?: return false
    return latest > installed
  }

  /** Reads `sha256sum` output and returns the lowercase digest recorded for [fileName]. */
  fun checksumFor(manifest: String, fileName: String): String? =
    manifest.lineSequence()
      .map { it.trim().split(Regex("\\s+"), limit = 2) }
      .firstOrNull { it.size == 2 && it[1].removePrefix("*") == fileName && HEX_64.matches(it[0]) }
      ?.get(0)
      ?.lowercase()

  /** True when a check is due. A clock that moved backwards also counts as due. */
  fun isCheckDue(lastCheckMs: Long, nowMs: Long): Boolean =
    nowMs < lastCheckMs || nowMs - lastCheckMs >= CHECK_INTERVAL_MS
}
