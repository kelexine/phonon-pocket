# Author: kelexine <https://github.com/kelexine>
# Keep JNI methods and callback interfaces invoked from Rust phonon-ffi.
-keep class com.phonon.pocket.nativebridge.PhononNativeBridge { *; }
-keep interface com.phonon.pocket.nativebridge.NativeAudioChunkCallback { *; }
-keep class * implements com.phonon.pocket.nativebridge.NativeAudioChunkCallback { *; }
