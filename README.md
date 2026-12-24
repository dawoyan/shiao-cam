# Smart Cam

Smart Cam is an Android camera app for Android 10 and later. It uses CameraX for photos and one-tap video recording, and runs its scene and face analysis on the device.

The camera screen has photo and video buttons, flash, timer, camera switching, exposure and digital zoom. A quality dot offers approximate exposure and sharpness guidance; the level indicator uses the phone's motion sensor. Tap the preview to focus. Open the most recent media from the camera; the photo viewer supports zoom, crop, share and delete. A saved crop changes the original image.

Settings include JPEG or HEIC photo format, AI and beauty controls, portrait coloring, optional photo location, and video quality and sound. HEIC is encoded after capture and falls back to JPEG when encoding or image validation fails; HEIC availability and size savings vary by device and scene. Beauty and portrait coloring modify saved photos. Video records to `Movies/Smart Cam`; photos go to `Pictures/Smart Cam`. On devices that cannot run every camera feature simultaneously, the app switches camera use cases when needed.

Android may remove a minimized app from memory; Smart Cam attempts to restore its state when reopened. Recording stops when the app goes into the background. Photo edits use a recovery backup while replacing the original. A physical-device test is still needed for camera compatibility, image processing and interruption recovery.

Build with Android SDK 36 and JDK 17: `./gradlew :app:assembleRelease` makes the small, optimized APK in `app/build/outputs/apk/release`. Android Studio's Run button makes a larger debug build. Both are for 64-bit ARM phones (nearly all since about 2017) and signed with the local debug key, so either one updates the other. For other processors add `-PsmartCamAbis=armeabi-v7a` or `-PsmartCamAbis=x86_64`.
