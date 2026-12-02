//! Versioned, self-contained .cliprust project codec with strict bounds checking.
use crate::animation::{reserve_frame_id,AnimationDocument,Frame};
use crate::layers::{reserve_layer_id,Layer};
use crate::raster::Raster;
use crate::types::BlendMode;

const MAGIC:&[u8;9]=b"CLIPRUST1";
const MAX_LAYERS:usize=4096;
const MAX_FRAMES:usize=100_000;
const MAX_NAME_BYTES:usize=1_000_000;
pub struct ProjectCodec;
impl ProjectCodec {
    pub fn encode(document:&AnimationDocument)->Result<Vec<u8>,&'static str> {
        document.validate()?;
        let mut out=Vec::new(); out.extend_from_slice(MAGIC);
        put_u32(&mut out,document.width); put_u32(&mut out,document.height); put_u16(&mut out,document.fps);
        put_string(&mut out,&document.name)?;
        put_u32(&mut out,u32::try_from(document.layers.len()).map_err(|_|"too many layers")?);
        for layer in &document.layers {
            put_u64(&mut out,layer.id); put_string(&mut out,&layer.name)?;
            out.push(layer.visible as u8); out.push(layer.locked as u8); out.push(layer.opacity);
            out.push(match layer.blend_mode {BlendMode::Normal=>0,BlendMode::Multiply=>1,BlendMode::Screen=>2,BlendMode::Add=>3,BlendMode::Erase=>4});
        }
        put_u32(&mut out,u32::try_from(document.frames.len()).map_err(|_|"too many frames")?);
        for frame in &document.frames {
            put_u64(&mut out,frame.id); put_u32(&mut out,frame.duration_ms);
            put_u32(&mut out,u32::try_from(frame.cels.len()).map_err(|_|"too many cels")?);
            for cel in &frame.cels { out.extend_from_slice(&cel.to_rgba_bytes()); }
        }
        Ok(out)
    }
    pub fn decode(bytes:&[u8])->Result<AnimationDocument,&'static str> {
        let mut r=Reader{bytes,pos:0};
        if r.take(MAGIC.len())?!=MAGIC { return Err("not a Clip Paint project or unsupported version"); }
        let width=r.u32()?; let height=r.u32()?; let fps=r.u16()?; let name=r.string()?;
        let layer_count=r.u32()? as usize;
        if layer_count==0 || layer_count>MAX_LAYERS { return Err("project layer count is invalid"); }
        let mut layers=Vec::with_capacity(layer_count);
        for _ in 0..layer_count {
            let id=r.u64()?; let layer_name=r.string()?;
            let visible=r.byte()?!=0; let locked=r.byte()?!=0; let opacity=r.byte()?;
            let blend_mode=match r.byte()? {0=>BlendMode::Normal,1=>BlendMode::Multiply,2=>BlendMode::Screen,3=>BlendMode::Add,4=>BlendMode::Erase,_=>return Err("unknown layer blend mode")};
            reserve_layer_id(id);
            layers.push(Layer{id,name:layer_name,visible,locked,opacity,blend_mode});
        }
        let frame_count=r.u32()? as usize;
        if frame_count==0 || frame_count>MAX_FRAMES { return Err("project frame count is invalid"); }
        let pixel_count=(width as usize).checked_mul(height as usize).ok_or("project dimensions overflow")?;
        if width==0 || height==0 || pixel_count>64_000_000 { return Err("project dimensions are invalid"); }
        let cel_bytes=pixel_count.checked_mul(4).ok_or("project cel size overflow")?;
        let mut frames=Vec::with_capacity(frame_count);
        for _ in 0..frame_count {
            let id=r.u64()?; let duration_ms=r.u32()?;
            if duration_ms==0 || duration_ms>60_000 { return Err("project frame duration is invalid"); }
            let cel_count=r.u32()? as usize;
            if cel_count!=layer_count { return Err("project frame/layer count mismatch"); }
            let mut cels=Vec::with_capacity(cel_count);
            for _ in 0..cel_count { cels.push(Raster::from_rgba_bytes(width,height,r.take(cel_bytes)?)?); }
            reserve_frame_id(id);
            frames.push(Frame{id,duration_ms,cels});
        }
        if r.pos!=bytes.len() { return Err("project contains trailing or corrupt data"); }
        let document=AnimationDocument{name,width,height,fps,layers,frames,active_frame:0,active_layer:0};
        document.validate()?; Ok(document)
    }
}
fn put_u16(out:&mut Vec<u8>,v:u16) { out.extend_from_slice(&v.to_le_bytes()); }
fn put_u32(out:&mut Vec<u8>,v:u32) { out.extend_from_slice(&v.to_le_bytes()); }
fn put_u64(out:&mut Vec<u8>,v:u64) { out.extend_from_slice(&v.to_le_bytes()); }
fn put_string(out:&mut Vec<u8>,s:&str)->Result<(),&'static str> {
    if s.len()>MAX_NAME_BYTES { return Err("project string is too long"); }
    put_u32(out,s.len() as u32); out.extend_from_slice(s.as_bytes()); Ok(())
}
struct Reader<'a> { bytes:&'a [u8],pos:usize }
impl<'a> Reader<'a> {
    fn take(&mut self,n:usize)->Result<&'a [u8],&'static str> {
        let end=self.pos.checked_add(n).ok_or("project offset overflow")?;
        if end>self.bytes.len() { return Err("project is truncated"); }
        let s=&self.bytes[self.pos..end]; self.pos=end; Ok(s)
    }
    fn byte(&mut self)->Result<u8,&'static str> { Ok(self.take(1)?[0]) }
    fn u16(&mut self)->Result<u16,&'static str> { Ok(u16::from_le_bytes(self.take(2)?.try_into().map_err(|_|"invalid u16")?)) }
    fn u32(&mut self)->Result<u32,&'static str> { Ok(u32::from_le_bytes(self.take(4)?.try_into().map_err(|_|"invalid u32")?)) }
    fn u64(&mut self)->Result<u64,&'static str> { Ok(u64::from_le_bytes(self.take(8)?.try_into().map_err(|_|"invalid u64")?)) }
    fn string(&mut self)->Result<String,&'static str> {
        let len=self.u32()? as usize;
        if len>MAX_NAME_BYTES { return Err("project string exceeds safety limit"); }
        String::from_utf8(self.take(len)?.to_vec()).map_err(|_|"project string is not UTF-8")
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::Rgba8;
    #[test] fn project_round_trip_preserves_frames_and_pixels() {
        let mut d=AnimationDocument::new("Sample",4,4,24).unwrap();
        d.frames[0].cels[0].set_pixel(2,1,Rgba8::new(10,20,30,255));
        d.add_layer("Sketch").unwrap(); d.add_frame().unwrap();
        let bytes=ProjectCodec::encode(&d).unwrap(); let decoded=ProjectCodec::decode(&bytes).unwrap();
        assert_eq!(decoded.width,d.width); assert_eq!(decoded.layers.len(),2); assert_eq!(decoded.frames.len(),2);
        assert_eq!(decoded.frames[0].cels[0].pixel(2,1),Some(Rgba8::new(10,20,30,255)));
    }
    #[test] fn truncated_projects_are_rejected() { assert!(ProjectCodec::decode(b"CLIPRUST1").is_err()); }
}
