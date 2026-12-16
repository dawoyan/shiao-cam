# shiao-cam

An early, offline Android camera for Android 10 and newer. Grant camera permission, tap the preview to focus, pinch to zoom, and use the exposure slider and shutter. Photos are saved to Pictures/shiao-cam. Diagnostics reports Camera2 capabilities and can be shared. The volume buttons also trigger capture.

Build with Android SDK 36 and JDK 17: `./gradlew assembleDebug`. Install the debug APK with `adb install app/build/outputs/apk/debug/app-debug.apk`. This is a debug-signed development build, not a production release.

See FEATURES.md for status and limitations. No internet permission, analytics, or AI models are included.
