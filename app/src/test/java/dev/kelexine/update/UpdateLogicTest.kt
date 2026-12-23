// Author: kelexine <https://github.com/kelexine>

package dev.kelexine.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {
  @Test
  fun comparesVersionsNumericallyAndIgnoresBuildMetadata() {
    assertTrue(UpdateLogic.isNewer("v3.10.0", "v3.9.9+abc1234"))
    assertFalse(UpdateLogic.isNewer("v3.0.0", "v3.0.0+43773e4"))
    assertFalse(UpdateLogic.isNewer("v2.9.9", "v3.0.0"))
    assertFalse(UpdateLogic.isNewer("v4.0.0-rc1", "v3.0.0"))
    assertFalse(UpdateLogic.isNewer("latest", "v3.0.0"))
  }

  @Test
  fun readsOnlyTheMatchingWellFormedChecksum() {
    val digest = "a".repeat(64)
    val manifest = "${"b".repeat(64)}  other.apk\n${digest.uppercase()} *app.apk\nshort  bad.apk\n"
    assertEquals(digest, UpdateLogic.checksumFor(manifest, "app.apk"))
    assertNull(UpdateLogic.checksumFor(manifest, "bad.apk"))
    assertNull(UpdateLogic.checksumFor(manifest, "app"))
  }

  @Test
  fun trustsOnlyThisRepositorysReleaseAssets() {
    val base = "https://github.com/kelexine/phonon-pocket/releases/download"
    assertTrue(UpdateLogic.isTrustedAssetUrl("$base/v3.1.0/a.apk"))
    assertFalse(UpdateLogic.isTrustedAssetUrl("$base/../../../evil/a.apk"))
    assertFalse(UpdateLogic.isTrustedAssetUrl("https://example.com/a.apk"))
  }

  @Test
  fun checksOncePerDayAndAfterClockRollback() {
    val day = UpdateLogic.CHECK_INTERVAL_MS
    assertFalse(UpdateLogic.isCheckDue(lastCheckMs = day, nowMs = day + 1))
    assertTrue(UpdateLogic.isCheckDue(lastCheckMs = day, nowMs = 2 * day))
    assertTrue(UpdateLogic.isCheckDue(lastCheckMs = day, nowMs = 0))
  }
}
