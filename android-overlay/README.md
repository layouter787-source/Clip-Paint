# Android animation overlay (incremental integration)

The CodeAssist Android project is currently stored as a `.caproj` archive. CI extracts it and then copies this directory over the extracted Kotlin source tree, so the overlay remains reviewable and reproducible without rewriting the archive binary.

## Implemented in this branch

- A native-project-backed flipbook: each frame/cel is saved as a separate CPD project, preserving the current C++ painting and layer engine.
- Local metadata for frame count, active frame and playback FPS.
- Frame selection, blank frame, duplicate frame and delete frame.
- Playback at selectable 12 / 24 / 30 / 60 FPS, with drawing input disabled during playback.
- Export of the animation as an ordered PNG sequence.
- Autosave of the current cel and the main project file.

The data stays on-device. No account, server, or internet permission is needed for these operations.

## Current limitations (do not market as finished)

- Frames are independent CPD documents; cels are not yet shared layer tracks in one native animation document.
- Onion skin is not implemented in the Android renderer.
- Native keyframe tracks, Performing capture, rigging, transform interpolation and audio are not yet exposed in the Android UI.
- Playback currently switches native project files; performance and memory profiling on physical devices is still required.
- PNG sequence export is implemented; MP4/WebM encoding is not.
- The Rust engine modules are a separate tested foundation and are not yet linked through JNI into the Android C++ engine.

## Build

The `Android CI` workflow copies this overlay after extracting `clip-paint-pro (3).caproj`, applies the existing Kotlin compatibility patch, and runs `gradle assembleDebug`. The Rust workflow separately runs `cargo test --workspace`.
