// Author: kelexine <https://github.com/kelexine>
// Purpose: Parses the GitHub "latest release" response into the assets the updater needs.

package dev.kelexine.update

import org.json.JSONObject

data class ReleaseInfo(
  val tag: String,
  val apkUrl: String,
  val apkSizeBytes: Long,
  val checksumsUrl: String,
)

object ReleaseParser {
  /** Returns null for drafts, pre-releases, or releases without a trusted APK and checksum file. */
  fun parse(json: String): ReleaseInfo? {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
    val tag = root.optString("tag_name")
    if (AppVersion.parse(tag) == null) return null
    val assets = root.optJSONArray("assets") ?: return null

    fun asset(name: String): JSONObject? =
      (0 until assets.length())
        .mapNotNull { assets.optJSONObject(it) }
        .firstOrNull { it.optString("name") == name }
        ?.takeIf { UpdateLogic.isTrustedAssetUrl(it.optString("browser_download_url")) }

    val apk = asset(UpdateLogic.apkAssetName(tag)) ?: return null
    val sums = asset(UpdateLogic.CHECKSUMS_ASSET) ?: return null
    return ReleaseInfo(
      tag = tag,
      apkUrl = apk.getString("browser_download_url"),
      apkSizeBytes = apk.optLong("size", 0L),
      checksumsUrl = sums.getString("browser_download_url"),
    )
  }
}
