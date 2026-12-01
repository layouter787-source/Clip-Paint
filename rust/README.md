# Clip Paint — Rust engine branch

This branch develops an original 2D drawing and animation engine in Rust. It is not a copy of another application. The interface and product experience will be designed independently; this crate contains reusable engine logic, not a finished application.

The Android/Kotlin/C++ project on main remains untouched.

## Engine modules in this branch

| Module | Responsibility |
|---|---|
| raster | RGBA raster storage, alpha compositing, blend modes and soft stamps |
| brush | Brush presets, spacing, hardness, flow, opacity, pressure and stroke interpolation |
| drawing | Brush, eraser, line, rectangle, ellipse and tolerance-based flood fill |
| selection | Rectangle, ellipse and lasso masks, boolean operations, extraction and alpha masking |
| layers | Layer metadata, visibility, locks, opacity, blend modes and compositing |
| animation | Animation documents, frames, cels, frame timing, layer changes and onion skin |
| keyframe | Typed keyframes, sorted tracks, interpolation and easing curves |
| timeline | Tracks, clips, overlap validation, trimming, moving, snapping and playhead |
| camera | Pan, anchored zoom, rotation and world/screen coordinate conversion |
| transform | Non-destructive transforms plus nearest/bilinear pixel resampling |
| rigging | Bone hierarchy, rest/pose matrices and weighted point deformation |
| performing | Live transform capture and baking into position/rotation/scale tracks |
| history | Bounded snapshot undo/redo |
| import | In-memory PNG/JPEG/GIF/WebP decoding and RGBA/frame-sequence import |
| export | PNG, animated GIF, RGBA and sprite-sheet output |
| project | Versioned .cliprust binary project serialization and validation |

## Build and test

From the rust directory:

    cargo test --workspace

GitHub Actions runs this command on changes under rust/.

## Important engineering boundary

This is a substantial first engine layer, not yet the complete Clip Paint product. The core currently uses a CPU raster reference implementation. It does not yet include Android screens, stylus event/JNI integration, GPU tile rendering, advanced selection feathering, smudge/blur/liquify brushes, vector paths, audio playback, MP4 encoding, autosave scheduling, or device-level performance profiling. PNG and GIF export are implemented in the Rust crate; video export needs a platform codec adapter.

The correct next step is to compile and run the CI tests, fix any compiler/test failures, then integrate the core with Android input and rendering. Rust is not automatically faster than the existing native C++ code: both need profiling on representative canvases and devices.
