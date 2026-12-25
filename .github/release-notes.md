Fixes the stack brush: painting from a source shot could copy from the wrong place and leave stripes. Shots are now lined up by their clear details, the brush has a soft edge, and nothing is painted where the source shows nothing. A shot that cannot be lined up is refused instead of spoiling the photo.

Tested on an emulator, not yet on a physical phone. This test build is signed with a different key than other builds, so an installed Smart Cam must be uninstalled first; that removes its settings and saved stack source shots, but not gallery photos.
