//! File decoders and raster-sequence import. Decoding is isolated from Android file pickers.

use crate::animation::AnimationDocument;
use crate::raster::Raster;
use crate::types::Rgba8;

#[derive(Clone,Debug,PartialEq,Eq)]
pub struct ImportedImage { pub raster:Raster,pub detected_format:String }
#[derive(Clone,Debug,PartialEq,Eq)]
pub struct ImportedSequence { pub frames:Vec<Raster>,pub durations_ms:Vec<u32> }

pub struct ImportEngine;
impl ImportEngine {
    /// Decodes PNG, JPEG, GIF (first displayed frame), or WebP from memory.
    pub fn decode_image(bytes:&[u8])->Result<ImportedImage,String> {
        let decoded=image::load_from_memory(bytes).map_err(|e|format!("image decode failed: {e}"))?;
        let detected= image::guess_format(bytes).map(|f|format!("{f:?}")).unwrap_or_else(|_|"unknown".into());
        let rgba=decoded.to_rgba8();
        let (w,h)=rgba.dimensions();
        let raster=Raster::from_rgba_bytes(w,h,rgba.as_raw()).map_err(str::to_owned)?;
        Ok(ImportedImage{raster,detected_format:detected})
    }
    pub fn from_rgba(width:u32,height:u32,bytes:&[u8])->Result<ImportedImage,&'static str> {
        Ok(ImportedImage{raster:Raster::from_rgba_bytes(width,height,bytes)?,detected_format:"raw-rgba".into()})
    }
    pub fn sequence(frames:Vec<Raster>,durations_ms:Vec<u32>)->Result<ImportedSequence,&'static str> {
        if frames.is_empty() || frames.len()!=durations_ms.len() { return Err("frame and duration counts must match and be non-empty"); }
        let w=frames[0].width; let h=frames[0].height;
        if frames.iter().any(|f|f.width!=w || f.height!=h) { return Err("all imported frames must have equal dimensions"); }
        if durations_ms.iter().any(|d|*d==0 || *d>60_000) { return Err("frame durations must be 1..60000 ms"); }
        Ok(ImportedSequence{frames,durations_ms})
    }
    pub fn sequence_to_document(name:impl Into<String>,sequence:ImportedSequence,fps:u16)->Result<AnimationDocument,&'static str> {
        if sequence.frames.is_empty() || sequence.frames.len()!=sequence.durations_ms.len() { return Err("invalid imported sequence"); }
        let width=sequence.frames[0].width; let height=sequence.frames[0].height;
        if sequence.frames.iter().any(|f|f.width!=width || f.height!=height) { return Err("sequence dimensions do not match"); }
        let mut document=AnimationDocument::new(name,width,height,fps)?;
        document.frames[0].cels[0]=sequence.frames[0].clone();
        document.frames[0].duration_ms=sequence.durations_ms[0];
        for (raster,duration) in sequence.frames.iter().skip(1).zip(sequence.durations_ms.iter().skip(1)) {
            document.add_frame()?;
            let i=document.active_frame;
            document.frames[i].cels[0]=raster.clone();
            document.frames[i].duration_ms=*duration;
        }
        document.active_frame=0;
        document.validate()?;
        Ok(document)
    }
    pub fn decode_project(bytes:&[u8])->Result<AnimationDocument,&'static str> { crate::project::ProjectCodec::decode(bytes) }
}
