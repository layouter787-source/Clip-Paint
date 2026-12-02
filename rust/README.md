# Clip Paint — Rust engine branch

This branch develops an original 2D drawing and animation engine in Rust. It is not a copy of another application. The interface and product experience will be designed independently; this crate contains modular engine code, not a finished app.

The Android/Kotlin/C++ project on \`main\` remains untouched.

## Separate engine modules

| Module | Responsibility |
|---|---|
| raster | RGBA storage, alpha compositing and CPU reference raster |
| brush | Brush presets, spacing, hardness, flow, opacity, pressure, tilt, square/round tips, stabilization |
| drawing | Brush, eraser, line, rectangle, ellipse and tolerance flood-fill |
| vector | Editable path commands, cubic Bézier flattening, vector stroke/fill rasterization |
| effects | Grayscale, invert, brightness, contrast, saturation and CPU box blur |
| selection | Rectangle, ellipse and lasso masks, add/subtract/intersect, extraction and alpha masking |
| layers | Layer metadata, visibility, locks, opacity, blend modes and compositing |
| animation | Document, frames/cels, timing, layer edits and onion-skin compositing |
| keyframe | Typed tracks, sorted keys, interpolation, easing and cubic Bézier easing |
| timeline | Tracks/clips, overlap validation, trim/move, snapping and playhead |
| playback | Time-based once/loop/ping-pong playback for variable frame durations |
| camera | Pan, anchored zoom, rotation and screen/world coordinate mapping |
| transform | Transform sessions, pivot, move/rotate/scale and nearest/bilinear raster resampling |
| rigging | Bone hierarchy, rest/pose matrices and weighted point deformation |
| performing | Transform recording and baking position/rotation/scale into keyframe tracks |
| audio | Audio clip timing/source mapping and waveform peak cache (no audio device/decoder yet) |
| history | Undo/redo snapshot stack |
| import | PNG/JPEG/GIF/WebP decode and project/frame import |
| export | PNG, animated GIF, RGBA and sprite-sheet output |
| project | Versioned .cliprust project serialization and validation |

## Build and test

From the repository root:

    cd rust
    cargo test --workspace

A GitHub Actions workflow is configured to run this command on Rust source changes.

## Honest scope

This is a broad engine foundation, not the complete Clip Paint product and not yet verified as compiling on a real Android device. The current raster path is CPU-based and serves as a correctness baseline.

Still required: compile/test and fix any failures; Android UI and stylus event integration; JNI/NDK bridge; GPU/tile renderer; production brush dynamics (smudge, wet paint, texture and brush import); masks/feathering and selection editing; actual audio playback/recording; MP4/WebM export through platform codecs; autosave/recovery; color management; memory/performance profiling; and end-to-end device tests.

Rust does not guarantee speed over the existing native C++ core. Benchmark representative strokes, large canvases, layer compositing and playback before deciding which modules should use Rust, C++ or GPU shaders.
