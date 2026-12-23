// Author: kelexine <https://github.com/kelexine>

package dev.kelexine.update

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkMonitorTest {
  @Test
  fun runsOnceAfterTheConnectionArrives() = runBlocking {
    var runs = 0
    runOnceWhenOnline(flowOf(false, false, true, false, true)) { runs++ }
    assertEquals(1, runs)
  }

  @Test
  fun doesNotRunWhileOffline() = runBlocking {
    var runs = 0
    runCatching { runOnceWhenOnline(flowOf(false, false)) { runs++ } }
    assertEquals(0, runs)
  }
}
