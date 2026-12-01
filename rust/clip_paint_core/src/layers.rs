//! Layer metadata and compositing engine.
use crate::animation::AnimationDocument;
use crate::raster::Raster;
use crate::types::{BlendMode,LayerId,Rgba8};
use std::sync::atomic::{AtomicU64,Ordering};

static NEXT_LAYER_ID:AtomicU64=AtomicU64::new(1);
pub fn new_layer_id()->LayerId { NEXT_LAYER_ID.fetch_add(1,Ordering::Relaxed) }
pub(crate) fn reserve_layer_id(id:LayerId) { NEXT_LAYER_ID.fetch_max(id.saturating_add(1),Ordering::Relaxed); }

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Layer {
    pub id:LayerId,pub name:String,pub visible:bool,pub locked:bool,pub opacity:u8,pub blend_mode:BlendMode
}
impl Layer {
    pub fn new(name:impl Into<String>)->Self {
        Self{id:new_layer_id(),name:name.into(),visible:true,locked:false,opacity:255,blend_mode:BlendMode::Normal}
    }
}
pub struct LayerEngine;
impl LayerEngine {
    pub fn rename(layers:&mut [Layer],id:LayerId,name:impl Into<String>)->Result<(),&'static str> {
        let layer=layers.iter_mut().find(|l|l.id==id).ok_or("layer not found")?; layer.name=name.into(); Ok(())
    }
    pub fn set_visibility(layers:&mut [Layer],id:LayerId,visible:bool)->Result<(),&'static str> {
        let layer=layers.iter_mut().find(|l|l.id==id).ok_or("layer not found")?; layer.visible=visible; Ok(())
    }
    pub fn set_opacity(layers:&mut [Layer],id:LayerId,opacity:u8)->Result<(),&'static str> {
        let layer=layers.iter_mut().find(|l|l.id==id).ok_or("layer not found")?; layer.opacity=opacity; Ok(())
    }
    pub fn set_locked(layers:&mut [Layer],id:LayerId,locked:bool)->Result<(),&'static str> {
        let layer=layers.iter_mut().find(|l|l.id==id).ok_or("layer not found")?; layer.locked=locked; Ok(())
    }
    pub fn composite(document:&AnimationDocument,frame_index:usize)->Result<Raster,&'static str> {
        let frame=document.frames.get(frame_index).ok_or("frame not found")?;
        if frame.cels.len()!=document.layers.len() { return Err("frame/layer cel count is inconsistent"); }
        let mut result=Raster::new(document.width,document.height,Rgba8::TRANSPARENT)?;
        for (layer,cel) in document.layers.iter().zip(frame.cels.iter()) {
            if layer.visible && layer.opacity>0 { result.composite(cel,layer.opacity as f32/255.0,layer.blend_mode)?; }
        }
        Ok(result)
    }
}
