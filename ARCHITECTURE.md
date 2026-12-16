# Architecture and compatibility

The current prototype uses CameraX with its Camera2 backend for lifecycle-aware preview and JPEG capture. CameraManager generates a device-specific capability report independently of capture. Android 10 or later is required. Future calibration, inference and processing modules should be independent of the capture and presentation layers; those modules do not yet exist. Hardware capabilities in the report are values exposed by Android, not a guarantee of available stream combinations.
