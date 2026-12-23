// Author: kelexine <https://github.com/kelexine>

package dev.kelexine.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReleaseParserTest {
  private val base = "https://github.com/kelexine/phonon-pocket/releases/download/v3.1.0"

  private fun release(prerelease: Boolean = false, apk: String = "phonon-pocket-v3.1.0-arm64-v8a.apk") = """
    {"tag_name":"v3.1.0","draft":false,"prerelease":$prerelease,"assets":[
      {"name":"$apk","size":42,"browser_download_url":"$base/$apk"},
      {"name":"SHA256SUMS.txt","browser_download_url":"$base/SHA256SUMS.txt"}]}
  """.trimIndent()

  @Test
  fun parsesTheApkAndChecksumAssets() {
    val info = ReleaseParser.parse(release())!!
    assertEquals("v3.1.0", info.tag)
    assertEquals(42L, info.apkSizeBytes)
    assertEquals("$base/SHA256SUMS.txt", info.checksumsUrl)
  }

  @Test
  fun rejectsPrereleasesMissingAssetsAndJunk() {
    assertNull(ReleaseParser.parse(release(prerelease = true)))
    assertNull(ReleaseParser.parse(release(apk = "something-else.apk")))
    assertNull(ReleaseParser.parse("not json"))
  }
}
