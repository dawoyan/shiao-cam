# Smart Cam feature status

## Implemented

- CameraX preview, JPEG capture, one-tap MP4 video, flash, timer, front/rear switching, digital zoom, exposure, tap focus and volume shutter.
- On-device face and scene recognition, a heuristic exposure/sharpness indicator, and a sensor-based level indicator.
- Animals: cats, dogs, birds and other animals are recognized on-device in the live view and in saved photos. Animal beautify (own strength setting, 40% by default) makes fur clearer, opens up dark fur, enriches color and brightens eyes without reshaping anything; people in the photo are left alone, and the human beautifier skips animals. The animal face is found by a hand-written search that was checked on one real cat photo and drawn heads only; when no face is found, only the body is improved. Portrait stack uses an animal's face to choose the sharpest shot when no person is present. Needs testing with real animals on a phone.
- Stack brush: a source shot is lined up by its clear details (not by blank areas), painted with a soft edge, and leaves the photo untouched where it shows nothing. A shot that cannot be lined up is refused.
- Portrait stack mode: one tap takes six shots, picks the one with open eyes and the sharpest face, lines the others up piece by piece and merges them for less noise. Areas that differ between shots (blinks, movement) keep the best shot. If merging is not possible, the best single shot is saved. Flash stays off for these shots. Not yet tested on a physical phone.
- Portrait HDR mode captures three ordinary portrait shots plus darker and brighter background exposures when the camera supports compensation. It selects a portrait, detects the person on-device and conservatively blends verified, aligned exposures into the background. It restores exposure afterward and falls back to the selected portrait if the mask, exposure data or alignment is unsuitable. HDR output is capped at 8 MP; originals remain in the stack for review. This mode needs physical-device testing, particularly person masks, movement and exposure behavior.
- Stack processing continues while taking other photos, with a progress indicator. Source frames stay in private app storage. From the saved stack, use Stack options to compare and zoom individual shots, save a full-resolution original, or paint from an aligned source frame. After saving, choose whether to delete the sources. The brush edit starts from the selected original and saves a separate JPEG of up to 4 MP; it can only replace an object if another shot shows what was behind it. Alignment and object removal still need real-camera testing.
- Stack storage is looked after: deleting a stacked photo also deletes its source shots, leftovers are cleaned at start, and a portrait interrupted while combining is saved to the gallery the next time the app opens.
- JPEG/HEIC photo format selection with JPEG fallback; optional location tagging, beauty and portrait coloring; settings for recording quality and sound.
- Custom color has individual slider resets and a pinned preview with pinch, double-tap and drag. An optional, enabled-by-default post-capture adjustment gently lifts detected backlit faces while leaving the background and RAW original alone. Face detection and output quality need physical-device verification.
- Latest-media access and a photo viewer with zoom, crop, share and delete. Crop overwrites the original photo; edits use a recovery journal and temporary backup during replacement.
- A compact landscape control layout, safe-area insets, and background-loaded scaled photo previews.

## Verification and limitations

The 0.10.6 debug build was compiled and installed on the Android emulator. Landscape control bounds and video recording were checked on the emulator; the same recovery-backed crop path was checked in an earlier development build. Recovery after a process kill, large-photo processing, real-camera quality, physical-device layouts and video compatibility still need physical-device testing.

The photo-quality indicator is heuristic, and flat or low-detail scenes can be uncertain. Different phones support different combinations of photo, video and analysis; the app may rebind the camera when switching to video. Zoom buttons use digital zoom. Android can remove a background app from memory; recording stops when Smart Cam goes into the background. Beauty adjustment may be skipped if there is insufficient memory.

HEIC validation: on the Android emulator, an HEIC encoder produced visibly corrupted output; 0.11.3 detected the mismatch and retained the JPEG. Successful HEIC quality, compatibility, metadata and crop behavior require testing on a physical device.
