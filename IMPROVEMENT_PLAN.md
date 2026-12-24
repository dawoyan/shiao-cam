# Smart Cam improvement plan

Review baseline: 0.9.0 debug APK and the current working tree. This is a code review and an implementation plan, not a claim that every issue has been reproduced on a physical phone. Existing uncommitted application changes are part of the reviewed baseline.

## Progress in 0.10.6

Implemented: durable edit recovery for crop and beauty; compact landscape layout and readable translucent controls; inset-aware, background-loaded scaled photo previews; restoration of lens, flash, timer and zoom on activity recreation; camera rebind after interruption; location updates paused while hidden; recording timer; and a smaller optional ARM64 APK. The camera fallback now prefers retaining photo analysis until recording starts. Recent portrait-color and media features remain in the combined source.

Verified on the emulator: the recovery-backed crop in an earlier development build modified the same media item, and the combined build’s landscape controls fit the tested screen and recorded and saved a video. A previous development build also returned from Home. The APKs were built and installed/inspected as appropriate. Process-kill recovery, visual beauty quality, broad screen/device compatibility, physical video behavior and quantitative performance measurements remain outstanding. The previous sections below record the original review and should be read alongside this progress note.

## Findings that should be addressed first

1. **Photos can be at risk during edits.** Crop and beautification replace the original URI by truncating and rewriting it. A crash, process kill, storage exhaustion, or failed restore during that window can leave a damaged image. Crop retains a backup if restoration fails but does not surface its location; beautification can delete its backup even when restoration fails. Only a subset of EXIF data is copied. The current crop requirement is to keep the same gallery item, so design recovery around that requirement rather than creating a permanent visible copy. (`MainActivity.kt`: `beautifyPhoto`, `saveCrop`.)
2. **Memory use can cause stalls or termination.** Beauty processing allocates multiple full-resolution bitmaps and face crops. Crop decodes the entire image, and the viewer and one-second preview load images with `setImageURI` on the main thread. For a 12 MP photo, one ARGB bitmap is about 48 MB before other allocations; multiple buffers can exceed 100 MB. A real device profile is needed to measure the peak. (`beautifyPhoto`, `openCropEditor`, `showCapturePreview`, `openGallery`.)
3. **Minimize/return is fragile.** `onStop` explicitly stops recording. Most screen state lives in the Activity; rotation or system process death can discard the selected lens, timer, exposure, zoom, crop selection and pending UI work. Beauty and crop callbacks reference the Activity, and a finished edit may not reopen or restore the viewer if the Activity was recreated. Android may kill a background process, so never promise to keep the process alive; instead release camera resources and restore the app quickly and reliably. Decide and clearly show what happens to an active recording on Home, calls and rotation.
4. **Layout is not adaptive enough.** The top bar and indicator offset are fixed; the landscape side panel has a fixed width and vertically stacks controls of fixed heights. Small landscape windows, split screen, large font scales and cutouts can crowd or clip controls. Camera controls and text are all set to 50% alpha, reducing contrast along with the backgrounds. The one-second preview is attached to `android.R.id.content`, outside the root that applies insets. Viewer controls use fixed widths; use actual window size and safe insets everywhere.
5. **Camera setup and recovery need a real state model.** Binding tries four use cases, then silently drops analysis or rebinds for video. This is a useful fallback, but hardware capability and asynchronous camera failures can leave controls or indicators unavailable or stale. Switching cameras or changing quality unbinds everything; handling of readiness, errors, callbacks, recording finalization and return to foreground is scattered. Only display the shutter or record button as ready when its use case is actually ready.
6. **Preview and captured framing can differ.** `PreviewView` uses `FILL_CENTER`, but the capture and analysis use cases are not grouped with a shared viewport. Match the visible area and output intentionally, with a consistent aspect ratio and an explicit decision about whether to crop saved photos.
7. **Automatic scene modes overstate their effect.** Pet and Portrait currently have no distinct capture tuning in `applyPreset`; Document and Nature adjust exposure by one compensation index, which is device-dependent. Face detection labels a portrait but does not currently perform face autofocus. The general image labeler is not a reliable document detector. Either implement and validate meaningful, device-supported behavior or label these as suggestions and keep manual override.
8. **Quality guidance is heuristic.** The red/green dot uses simple brightness, clipping and single-pixel edge thresholds on the Y plane. Noise, dark subjects, shallow depth of field and low-detail scenes can mislead it; the analyzer can also be unavailable depending on the chosen camera use-case combination. Calibrate on real samples, use uncertain/neutral states, and never prevent capture based on the dot.
9. **Video is not integrated with the viewer.** It is saved to Movies/Smart Cam, but `lastPhoto` and Back/gallery only open photos. Recording has no elapsed time or visible audio/quality status; photo capture and camera switching are blocked while recording, and recording is explicitly stopped on backgrounding. Some features may be unavailable when video is bound; make that clear and restore them afterwards.
10. **APK and maintainability.** The 0.9.0 universal debug APK is about 91 MiB. The APK contains native libraries for four architectures: approximately 18.64 MiB arm64, 11.77 MiB armeabi-v7a, 21.19 MiB x86, and 20.85 MiB x86_64, plus code and bundled models. Debug universal size is not a production or device-specific size measurement. Almost all behavior is in one 606-line Activity, and no app test sources are present. README and FEATURES are outdated.

## Implementation order

### 1. Protect photos and recover state

- Introduce a media-edit repository with staged encoding, validated output, a durable recovery journal and backup outside cache eviction, and a safe replace/rollback path. Keep the original MediaStore URI after success; recover interrupted replacements on next launch. Preserve orientation, timestamps, GPS and relevant metadata; verify width/height and thumbnail refresh. Define what to do if storage fills or permission is denied and tell the user when recovery needs attention. Document that a committed crop changes the original.
- Separate camera, recording, viewer, crop and edit states from the Activity; save durable URI and settings, restore transient UI state, and tie asynchronous work to its correct owner. Make return from Home, permission prompts, shares and incoming calls reopen the camera without losing the last photo. Preserve an in-progress crop across rotation when practical; never let an old callback reopen an unwanted screen.
- Stop or finalize recording safely on interruptions, report the result and keep any recoverable file. Explore persistent recording across rotation only when device and CameraX support it; do not silently keep the microphone/camera running in the background. A background foreground-service recording feature would need an explicit product decision and Android platform compliance.
- Add failure-injection tests for interruption, process death, full storage, permission changes, cancel/rotate during edit and rollback.

### 2. Rebuild the camera layout around safe areas

- Define one inset-aware layout for all screens, including the brief post-shot preview. Use available width/height rather than a fixed landscape rail and fixed top offsets; support system bars, display cutouts, gesture and three-button navigation, rotation, split screen and enlarged fonts. Do not place controls under Android UI.
- Keep photo shutter centered and prominent. Put the one-tap video button immediately beside it with a clear red record/stop state and elapsed timer. Position last media and camera switch consistently around them; keep flash, timer and settings at the top. Use a compact secondary strip or expandable panel for exposure and zoom so the viewfinder remains useful. Place level and quality indicators where they never cover controls.
- Replace Unicode/emoji glyphs with consistent vector icons, standardize 48 dp or larger touch targets, spacing and labels. Keep the requested translucent appearance by making backgrounds translucent while maintaining legible text and icons. Add accessibility descriptions, contrast, haptics and clear disabled states; verify right-to-left layouts and large text.
- Keep the one-second preview, its tap-to-open behavior, pinch-to-zoom, Back-to-last-photo and Back-to-camera behavior. Make Crop, Share and Delete easy to reach in the viewer, including landscape. Preserve no-photo behavior and handle deleted/unavailable media.

### 3. Make camera and video reliable

- Build a lifecycle-aware camera controller with explicit initializing, ready, capturing, recording, finalizing, paused and error states. Handle use-case combination fallbacks and availability changes; rebind only when necessary, observe camera state/errors, and reset stale references. Restore selected lens, flash, zoom and exposure appropriately.
- Use a shared `ViewPort`/`UseCaseGroup` where supported to align preview, analysis and capture; verify sensor/display rotation and front-camera mirroring. Decide aspect-ratio behavior explicitly and test captured output against preview.
- Validate video quality against each camera's capabilities, show the actual selected fallback, handle microphone permission denial and silent recording, and report recording/save errors. Add last-media thumbnail and photo/video playback/share/delete while keeping a direct record button. Protect camera switch, settings and capture transitions while recording is finalizing.
- Pause unnecessary analysis while recording or when UI is hidden; surface when quality/scene analysis is unavailable. Keep all image proxies closed, including cancellation/error paths. Ensure scene and photo settings do not unexpectedly override the user's exposure adjustment.

### 4. Make image processing faster and lighter

- Decode appropriately sized previews off the main thread, use tiled/region processing for crop and localized face edits, and bound concurrency and memory. Keep saved output at original resolution where feasible. Measure peak heap/native memory and latency before and after; no unmeasured performance claims.
- Initialize AI detectors lazily, throttle analysis, avoid running it when AI is disabled or the camera is not visible, and close all detectors once work finishes. Fix stale callbacks and lifecycle races. Scope location updates to when they are useful and permitted; retain the existing optional location behavior.
- Improve beauty with carefully feathered masks and landmark-aware adjustments; test faces of different sizes, skin tones, lighting, orientation and multiple subjects. Keep the existing opt-in strength behavior and make it explicit that the saved image is changed. Do not add a new generative model. Keep any future generative AI on the user's shared Gemma model in Documents/Shared.
- Benchmark startup-to-preview, shutter-to-saved image, recording start, crop load/save, frame smoothness, memory, battery and heat, using the same devices and scenes before/after. Optimize only against measured bottlenecks.

### 5. Reduce download size and improve delivery

- Build and measure a production-like, optimized release separately from debug. Generate architecture-specific APKs for direct GitHub downloads, retaining a universal option, and verify update signing and device compatibility. An ARM64-only artifact eliminates the other architecture libraries, but measure the actual finished APK; do not promise a precise reduction. Consider an Android App Bundle if Play distribution is desired.
- Assess shrinking and resource removal with actual release builds and regression tests. Consider downloadable Play Services ML models only if offline-first availability and non-Play devices remain acceptable; this changes behavior and must not silently remove offline functionality.
- Keep a versioned Mac copy and upload each successful APK build as a GitHub release asset as required by the project instructions. Do not commit APKs.

### 6. Raise quality and keep the app maintainable

- Extract camera control, media storage, processing, settings and UI components from `MainActivity`; use structured state and lifecycle-aware work. Add focused tests for crop coordinates/orientation, metadata preservation, safe writes, mode selection, quality thresholds and camera state transitions.
- Add automated UI and device tests for portrait/landscape, Android 10–15+, gesture/three-button navigation, cutouts, large font, small windows, front/back cameras, all supported quality levels, denied permissions, minimize/restore and repeated capture/video/crop/share/delete. Validate on a physical Xiaomi phone and a lower-memory device, plus emulator coverage; emulator success does not prove real camera compatibility.
- Update README and feature documentation to match the actual behavior, including recording interruption, location, beauty, image edits, and offline analysis. Review diagnostic sharing for accidental disclosure. Add production signing, versioning and release checks when preparing a public release.

## Acceptance checks

- No actionable control overlaps system bars or cutouts; portrait and landscape fit without clipping at normal and enlarged font sizes.
- Returning after Home, a call, a share sheet or a permission dialog restores a working camera and expected viewer; process recreation does not lose saved media or leave edits corrupt.
- A crop changes the same gallery image and produces a valid correctly oriented JPEG with tested metadata; interrupted writes can be recovered.
- One tap starts/stops video on supported devices, records sound only with permission and the setting enabled, and saves a playable file. The app clearly reports unavailable capabilities and interruptions.
- A repeatable benchmark shows actual startup, memory, processing and APK-size changes compared with 0.9.0; no target or improvement percentage is claimed before measurement.

## References

- Android activity lifecycle and process death: https://developer.android.com/guide/components/activities/activity-lifecycle
- Android 15 edge-to-edge and insets: https://developer.android.com/about/versions/15/behavior-changes-15
- CameraX video use cases and supported combinations: https://developer.android.com/media/camera/camerax/video-capture
- CameraX use-case viewport configuration: https://developer.android.com/media/camera/camerax/configuration
- Android app-size reduction: https://developer.android.com/topic/performance/reduce-apk-size
- ML Kit image-labeling bundled/unbundled trade-offs: https://developers.google.com/ml-kit/vision/image-labeling/android
