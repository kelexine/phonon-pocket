# Author: kelexine <https://github.com/kelexine>
# Keep JNI methods and callback interfaces invoked from Rust phonon-ffi.
-keep class dev.kelexine.nativebridge.PhononNativeBridge { *; }
-keep interface dev.kelexine.nativebridge.NativeAudioChunkCallback { *; }
-keep class * implements dev.kelexine.nativebridge.NativeAudioChunkCallback { *; }
