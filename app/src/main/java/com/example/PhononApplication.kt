// Author: kelexine <https://github.com/kelexine>
// Purpose: Application class forwarding Android low-memory trim callbacks to the native Rust engine registry.

package com.example

import android.app.Application
import com.phonon.pocket.nativebridge.PhononEngineManager

class PhononApplication : Application() {
  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    PhononEngineManager.trimMemory(level)
  }

  override fun onLowMemory() {
    super.onLowMemory()
    PhononEngineManager.trimMemory(TRIM_MEMORY_COMPLETE)
  }
}
