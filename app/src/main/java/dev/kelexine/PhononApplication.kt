// Author: kelexine <https://github.com/kelexine>
// Purpose: Application class forwarding Android low-memory trim callbacks to the native Rust engine registry.

package dev.kelexine

import android.app.Application
import dev.kelexine.nativebridge.PhononEngineManager

class PhononApplication : Application() {
  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    PhononEngineManager.trimMemory(level)
  }

  override fun onLowMemory() {
    super.onLowMemory()
    PhononEngineManager.trimMemory(TRIM_LEVEL_FULL_EVICT)
  }

  companion object {
    // Matches EngineRegistry::trim_memory full-eviction threshold (formerly TRIM_MEMORY_COMPLETE).
    private const val TRIM_LEVEL_FULL_EVICT = 80
  }
}
