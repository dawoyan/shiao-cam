# shiao-cam

An early offline Android camera for Android 10 and newer. Grant camera permission, tap the preview to focus, pinch or use 1×/2×/3× to zoom digitally, adjust exposure, and tap the shutter. Use the top controls for flash, timer and diagnostics. Volume buttons also trigger capture. Photos are saved to Pictures/shiao-cam; the gallery button opens the last photo when available. Offline face detection can guide focus and a low-light indicator suggests holding still. It does not alter the image with AI.

Build with Android SDK 36 and JDK 17: `./gradlew assembleDebug`. Install with `adb install -r app/build/outputs/apk/debug/app-debug.apk`. This is a debug-signed development build, not a production release. See FEATURES.md for status and limitations. No internet permission, analytics, or telemetry are included.
