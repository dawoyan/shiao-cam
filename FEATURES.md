# Feature status

## Implemented
CameraX preview and JPEG capture via Camera2, MediaStore saving, camera switching, flash modes, tap to focus, pinch zoom, exposure compensation where supported, volume shutter, Camera2 diagnostic JSON saved locally and shared as text. Availability depends on the device camera provider.

## Tested
Debug APK compilation only. No physical device or emulator camera verification has been performed.

## Requires device testing
Preview, capture, gallery saving, lens switching, flash, metering, zoom, exposure and diagnostic accuracy on Xiaomi 12T and other devices. CameraX chooses accessible cameras and resolution; advertised 108 MP and individual physical lenses are not assumed accessible.

## Not implemented
The requested AI scene and face/eye analysis, ML models, learning, processing profiles, RAW/DNG, HEIF, manual ISO/shutter/focus, multi-frame HDR, best shot, comparison, C++/OpenCV/LiteRT, thermal management, calibration and advanced UI are not implemented. The current camera relies on the device ISP and does not add AI processing. This is an initial development build, not completion of the requested roadmap.
