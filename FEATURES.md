# Feature status

## Implemented
CameraX/Camera2 preview, ISP-processed JPEG capture saved to MediaStore, front/rear switch, flash, tap focus, digital zoom, exposure compensation, volume shutter, 3/10-second timer, last-photo viewer and shareable Camera2 diagnostics. Offline ML Kit face detection guides autofocus when the user has not recently tapped to focus. Preview luminance provides a basic low-light prompt; it does not change exposure or create a night mode. CameraX requests quality-oriented JPEG capture and the device camera handles automatic exposure and white balance.

## Tested
Debug APK compilation. The Xiaomi 12T diagnostic report supplied by the user shows a rear maximum JPEG of 4096×3072 and two accessible camera IDs. Physical-device testing of this version remains necessary.

## Limitations and remaining work
Face focus is approximate and depends on camera and preview geometry; tap focus is available. The 1×/2×/3× controls are digital zoom, not selection of separate lenses. Flash and exposure availability depends on camera. The Android gallery is used to view photos. No HDR or night extension, manual ISO/shutter, RAW/DNG, AI enhancement, multiframe processing, profiles, preference learning, or other advanced roadmap features are implemented. The device ISP processes images. No claims of 108 MP capture are made.

The bundled model is Google ML Kit Face Detection (`com.google.mlkit:face-detection:16.1.7`), which runs on device without a model download. Model details and terms are supplied by Google in the SDK distribution. It detects faces for focus only; no identity profile is created. Preview frames are processed locally. No INTERNET permission is requested.
