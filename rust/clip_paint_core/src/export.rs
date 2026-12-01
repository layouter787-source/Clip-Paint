//! Export to PNG, animated GIF, sprite sheets and uncompressed RGBA buffers.

use crate::animation::AnimationDocument;
use crate::raster::Raster;
use crate::types::{BlendMode,Rgba8};

use image::{AnimationEncoder,Delay,Frame as ImageFrame,ImageFormat,RgbaImage};
use std::io::Cursor;

#[derive(Clone,Copy,Debug,PartialEq,Eq)]
pub struct SpriteSheetOptions { pub columns:u32,pub spacing:u32,pub background:Rgba8 }
impl Default for SpriteSheetOptions {
    fn default()->Self { Self{columns:4,spacing:0,background:Rgba8::TRANSPARENT} }
}
pub struct ExportEngine;
impl ExportEngine {
    pub fn raw_rgba(raster:&Raster)->Vec<u8> { raster.to_rgba_bytes() }
    pub fn png_bytes(raster:&Raster)->Result<Vec<u8>,String> {
        let rgba=RgbaImage::from_raw(raster.width,raster.height,raster.to_rgba_bytes()).ok_or("invalid raster buffer")?;
        let image=image::DynamicImage::ImageRgba8(rgba);
        let mut cursor=Cursor::new(Vec::new());
        image.write_to(&mut cursor,ImageFormat::Png).map_err(|e|format!("PNG encode failed: {e}"))?;
        Ok(cursor.into_inner())
    }
    pub fn gif_bytes(document:&AnimationDocument)->Result<Vec<u8>,String> {
        document.validate().map_err(str::to_owned)?;
        let mut frames=Vec::with_capacity(document.frames.len());
        for (i,frame) in document.frames.iter().enumerate() {
            let raster=document.composite_frame(i).map_err(str::to_owned)?;
            let rgba=RgbaImage::from_raw(raster.width,raster.height,raster.to_rgba_bytes()).ok_or("invalid GIF frame buffer")?;
            frames.push(ImageFrame::from_parts(rgba,0,0,Delay::from_numer_denom_ms(frame.duration_ms,1)));
        }
        let mut output=Vec::new();
        {
            let encoder=image::codecs::gif::GifEncoder::new(&mut output);
            encoder.encode_frames(frames.into_iter()).map_err(|e|format!("GIF encode failed: {e}"))?;
        }
        Ok(output)
    }
    pub fn sprite_sheet(document:&AnimationDocument,options:SpriteSheetOptions)->Result<Raster,&'static str> {
        document.validate()?;
        if options.columns==0 { return Err("sprite sheet columns must be positive"); }
        let count=document.frames.len() as u32;
        let columns=options.columns.min(count).max(1);
        let rows=(count+columns-1)/columns;
        let spacing=options.spacing as u64;
        let width=(document.width as u64*columns as u64)+spacing*(columns as u64+1);
        let height=(document.height as u64*rows as u64)+spacing*(rows as u64+1);
        if width>u32::MAX as u64 || height>u32::MAX as u64 { return Err("sprite sheet dimensions overflow"); }
        let mut sheet=Raster::new(width as u32,height as u32,options.background)?;
        for index in 0..count {
            let col=index%columns; let row=index/columns;
            let origin_x=options.spacing+(document.width+options.spacing)*col;
            let origin_y=options.spacing+(document.height+options.spacing)*row;
            let frame=document.composite_frame(index as usize)?;
            for y in 0..document.height {
                for x in 0..document.width {
                    if let Some(pixel)=frame.pixel(x,y) {
                        sheet.blend_pixel(origin_x+x,origin_y+y,pixel,1.0,1.0,BlendMode::Normal);
                    }
                }
            }
        }
        Ok(sheet)
    }
    pub fn project_bytes(document:&AnimationDocument)->Result<Vec<u8>,&'static str> { crate::project::ProjectCodec::encode(document) }
}
