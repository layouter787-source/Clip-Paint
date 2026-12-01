# Clip Paint — Rust development branch

This branch starts a **Rust-first** implementation for the Android 2D animation app.
The existing Android/Kotlin/C++ project on `main` is preserved; this branch does not replace or delete it.

## Current foundation
- Platform-independent Rust core (`clip_paint_core`)
- RGBA raster buffer, circular brush stamps, interpolated stroke paths
- Animation document, layers, blank cels and frame insertion
- Unit tests for raster bounds, stroke interpolation and frame creation

## Development stages
1. Test and expand the Rust core (brush pressure/spacing, selections, compositing, undo/redo).
2. Add project serialization and autosave.
3. Build a Rust Android shell and integrate touch/stylus input.
4. Add timeline, onion skin, transform tools and export.
5. Profile on actual Android devices; optimize large canvases.

This is an early engine foundation, **not yet a complete or installable professional app**. Android UI, stylus pressure, GPU acceleration, full document format and video export remain to be implemented. Use Rust because it provides memory safety and native performance potential; actual speed must be benchmarked, not assumed.
