//! Animation document, frame/cel operations and onion-skin rendering.
use crate::layers::{new_layer_id,Layer,LayerEngine};
use crate::raster::Raster;
use crate::types::{FrameId,Rgba8};
use std::collections::HashSet;
use std::sync::atomic::{AtomicU64,Ordering};
static NEXT_FRAME_ID:AtomicU64=AtomicU64::new(1);
fn new_frame_id()->FrameId { NEXT_FRAME_ID.fetch_add(1,Ordering::Relaxed) }
pub(crate) fn reserve_frame_id(id:FrameId) { NEXT_FRAME_ID.fetch_max(id.saturating_add(1),Ordering::Relaxed); }

#[derive(Clone,Debug,PartialEq,Eq)]
pub struct Frame { pub id:FrameId,pub duration_ms:u32,pub cels:Vec<Raster> }
#[derive(Clone,Debug,PartialEq,Eq)]
pub struct AnimationDocument {
    pub name:String,pub width:u32,pub height:u32,pub fps:u16,pub layers:Vec<Layer>,pub frames:Vec<Frame>,
    pub active_frame:usize,pub active_layer:usize
}
impl AnimationDocument {
    pub fn new(name:impl Into<String>,width:u32,height:u32,fps:u16)->Result<Self,&'static str> {
        if fps==0 || fps>120 { return Err("FPS must be between 1 and 120"); }
        let blank=Raster::new(width,height,Rgba8::TRANSPARENT)?;
        let layer=Layer{id:new_layer_id(),name:"Layer 1".into(),visible:true,locked:false,opacity:255,blend_mode:Default::default()};
        Ok(Self{name:name.into(),width,height,fps,layers:vec![layer],
            frames:vec![Frame{id:new_frame_id(),duration_ms:(1000/fps as u32).max(1),cels:vec![blank]}],
            active_frame:0,active_layer:0})
    }
    pub fn validate(&self)->Result<(),&'static str> {
        if self.fps==0 || self.fps>120 { return Err("invalid FPS"); }
        if self.layers.is_empty() || self.frames.is_empty() { return Err("document must contain at least one layer and frame"); }
        if self.active_frame>=self.frames.len() || self.active_layer>=self.layers.len() { return Err("active selection is out of range"); }
        let mut layer_ids=HashSet::new();
        if self.layers.iter().any(|l|!layer_ids.insert(l.id)) {return Err("duplicate layer identifiers");}
        let mut frame_ids=HashSet::new();
        if self.frames.iter().any(|f|!frame_ids.insert(f.id)) {return Err("duplicate frame identifiers");}
        for frame in &self.frames {
            if frame.duration_ms==0 || frame.duration_ms>60_000 || frame.cels.len()!=self.layers.len() { return Err("invalid frame duration or cel count"); }
            if frame.cels.iter().any(|r|r.width!=self.width || r.height!=self.height) { return Err("cel dimensions do not match document"); }
        }
        Ok(())
    }
    pub fn add_frame(&mut self)->Result<FrameId,&'static str> {
        self.validate()?;
        let duration=self.frames[self.active_frame].duration_ms;
        let cels=self.layers.iter().map(|_|Raster::new(self.width,self.height,Rgba8::TRANSPARENT)).collect::<Result<Vec<_>,_>>()?;
        let frame=Frame{id:new_frame_id(),duration_ms:duration,cels};
        let id=frame.id; self.frames.insert(self.active_frame+1,frame); self.active_frame+=1; Ok(id)
    }
    pub fn duplicate_frame(&mut self,index:usize)->Result<FrameId,&'static str> {
        let source=self.frames.get(index).ok_or("frame not found")?;
        let frame=Frame{id:new_frame_id(),duration_ms:source.duration_ms,cels:source.cels.clone()};
        let id=frame.id; self.frames.insert(index+1,frame); self.active_frame=index+1; Ok(id)
    }
    pub fn remove_frame(&mut self,index:usize)->Result<(),&'static str> {
        if self.frames.len()<=1 { return Err("a document must keep at least one frame"); }
        if index>=self.frames.len() { return Err("frame not found"); }
        self.frames.remove(index);
        if self.active_frame>=self.frames.len() { self.active_frame=self.frames.len()-1; }
        else if self.active_frame>index { self.active_frame-=1; }
        Ok(())
    }
    pub fn add_layer(&mut self,name:impl Into<String>)->Result<u64,&'static str> {
        let layer=Layer::new(name); let id=layer.id;
        for frame in &mut self.frames { frame.cels.push(Raster::new(self.width,self.height,Rgba8::TRANSPARENT)?); }
        self.layers.push(layer); self.active_layer=self.layers.len()-1; Ok(id)
    }
    pub fn remove_layer(&mut self,index:usize)->Result<(),&'static str> {
        if self.layers.len()<=1 { return Err("a document must keep at least one layer"); }
        if index>=self.layers.len() { return Err("layer not found"); }
        self.layers.remove(index);
        for frame in &mut self.frames { frame.cels.remove(index); }
        if self.active_layer>=self.layers.len() { self.active_layer=self.layers.len()-1; }
        else if self.active_layer>index { self.active_layer-=1; }
        Ok(())
    }
    pub fn move_layer(&mut self,from:usize,to:usize)->Result<(),&'static str> {
        if from>=self.layers.len() || to>=self.layers.len() { return Err("layer index out of range"); }
        if from==to { return Ok(()); }
        let layer=self.layers.remove(from); self.layers.insert(to,layer);
        for frame in &mut self.frames { let cel=frame.cels.remove(from); frame.cels.insert(to,cel); }
        self.active_layer=to; Ok(())
    }
    pub fn set_frame_duration(&mut self,index:usize,duration_ms:u32)->Result<(),&'static str> {
        if duration_ms==0 || duration_ms>60_000 { return Err("frame duration must be 1..60000 ms"); }
        self.frames.get_mut(index).ok_or("frame not found")?.duration_ms=duration_ms; Ok(())
    }
    pub fn duration_ms(&self)->u64 { self.frames.iter().map(|f|f.duration_ms as u64).sum() }
    pub fn frame_at_time(&self,time_ms:u64)->usize {
        let mut elapsed=0u64;
        for (i,frame) in self.frames.iter().enumerate() {
            elapsed=elapsed.saturating_add(frame.duration_ms as u64);
            if time_ms<elapsed { return i; }
        }
        self.frames.len().saturating_sub(1)
    }
    pub fn composite_frame(&self,index:usize)->Result<Raster,&'static str> { LayerEngine::composite(self,index) }
    pub fn onion_skin(&self,index:usize,previous:usize,next:usize,previous_opacity:f32,next_opacity:f32)->Result<Raster,&'static str> {
        let mut out=Raster::new(self.width,self.height,Rgba8::TRANSPARENT)?;
        if index>0 {
            let start=index.saturating_sub(previous);
            for i in start..index {
                let layer=LayerEngine::composite(self,i)?;
                tint_onion(&mut out,&layer,Rgba8::new(80,150,255,255),previous_opacity/(index-i) as f32)?;
            }
        }
        let end=(index+1+next).min(self.frames.len());
        for i in index+1..end {
            let layer=LayerEngine::composite(self,i)?;
            tint_onion(&mut out,&layer,Rgba8::new(255,100,100,255),next_opacity/(i-index) as f32)?;
        }
        let current=LayerEngine::composite(self,index)?;
        out.composite(&current,1.0,crate::types::BlendMode::Normal)?;
        Ok(out)
    }
}
fn tint_onion(dst:&mut Raster,src:&Raster,tint:Rgba8,opacity:f32)->Result<(), &'static str> {
    if dst.width!=src.width || dst.height!=src.height { return Err("onion dimensions mismatch"); }
    for (i,p) in src.pixels.iter().enumerate() {
        if p.3==0 { continue; }
        let x=(i as u32)%dst.width; let y=(i as u32)/dst.width;
        dst.blend_pixel(x,y,Rgba8(tint.0,tint.1,tint.2,p.3),opacity,1.0,crate::types::BlendMode::Normal);
    }
    Ok(())
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn add_and_duplicate_frames() {
        let mut d=AnimationDocument::new("test",8,8,12).unwrap();
        d.add_frame().unwrap(); d.duplicate_frame(0).unwrap();
        assert_eq!(d.frames.len(),3); assert!(d.validate().is_ok());
    }
    #[test] fn layers_stay_aligned_with_cels() {
        let mut d=AnimationDocument::new("test",8,8,24).unwrap();
        d.add_layer("Ink").unwrap(); d.move_layer(1,0).unwrap();
        assert_eq!(d.layers.len(),2); assert_eq!(d.frames[0].cels.len(),2);
        d.remove_layer(0).unwrap(); assert_eq!(d.frames[0].cels.len(),1);
    }
}
