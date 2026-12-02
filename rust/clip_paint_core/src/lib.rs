//! Clip Paint's modular, platform-independent Rust engine core.
//! Android UI, GPU rendering and platform codecs are adapters above this crate.

pub mod animation;
pub mod audio;
pub mod brush;
pub mod camera;
pub mod drawing;
pub mod effects;
pub mod export;
pub mod history;
pub mod import;
pub mod keyframe;
pub mod layers;
pub mod performing;
pub mod playback;
pub mod project;
pub mod raster;
pub mod rigging;
pub mod selection;
pub mod timeline;
pub mod transform;
pub mod types;
pub mod vector;

pub use animation::{AnimationDocument,Frame};
pub use audio::{AudioClip,Waveform};
pub use brush::{BrushEngine,BrushPreset,BrushSettings,BrushTip,StrokePoint};
pub use camera::{CameraEngine,CameraState};
pub use drawing::{DrawTool,DrawingEngine};
pub use effects::{Effect,EffectsEngine};
pub use export::{ExportEngine,SpriteSheetOptions};
pub use history::UndoRedo;
pub use import::{ImportEngine,ImportedImage,ImportedSequence};
pub use keyframe::{Easing,Keyframe,KeyframeEngine,KeyframeTrack,KeyframeValue};
pub use layers::{Layer,LayerEngine};
pub use performing::{BakedTransformTracks,PerformanceRecorder,PerformanceTake,PerformanceTarget,PerformingEngine};
pub use playback::{PlaybackController,PlaybackEngine,PlaybackMode};
pub use project::ProjectCodec;
pub use raster::Raster;
pub use rigging::{Bone,Skeleton,VertexWeights};
pub use selection::{SelectionEngine,SelectionMask,SelectionOperation};
pub use timeline::{Timeline,TimelineClip,TimelineEngine,TimelineTrack,TimelineTrackKind};
pub use transform::{TransformEngine,TransformFilter,TransformHandle,TransformSession};
pub use types::{Affine2,BlendMode,BoneId,FrameId,KeyframeId,LayerId,ObjectId,Rect,Rgba8,TrackId,Transform2D,Vec2};
pub use vector::{PathCommand,VectorEngine,VectorPath};

#[cfg(test)]
mod engine_tests {
    use super::*;
    #[test]
    fn document_project_codec_and_png_export_are_connected() {
        let document=AnimationDocument::new("Smoke test",8,8,24).unwrap();
        let project=ExportEngine::project_bytes(&document).unwrap();
        let restored=ImportEngine::decode_project(&project).unwrap();
        assert_eq!(restored.name,"Smoke test");
        let composite=restored.composite_frame(0).unwrap();
        assert!(ExportEngine::png_bytes(&composite).is_ok());
    }
}
