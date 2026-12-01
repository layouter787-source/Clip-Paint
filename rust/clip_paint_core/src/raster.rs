//! CPU reference raster. It is the correctness baseline for a future GPU backend.

use crate::types::{BlendMode,Rgba8};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Raster { pub width:u32, pub height:u32, pub pixels:Vec<Rgba8> }

impl Raster {
    pub fn new(width:u32,height:u32,clear:Rgba8)->Result<Self,&'static str> {
        let count=(width as usize).checked_mul(height as usize).ok_or("canvas dimensions overflow")?;
        if width==0 || height==0 || count>64_000_000 { return Err("invalid or excessively large canvas"); }
        Ok(Self{width,height,pixels:vec![clear;count]})
    }
    pub fn from_rgba_bytes(width:u32,height:u32,bytes:&[u8])->Result<Self,&'static str> {
        let count=(width as usize).checked_mul(height as usize).ok_or("canvas dimensions overflow")?;
        if width==0 || height==0 || count>64_000_000 { return Err("invalid or excessively large canvas"); }
        if bytes.len()!=count.checked_mul(4).ok_or("byte length overflow")? { return Err("RGBA byte length does not match dimensions"); }
        let pixels=bytes.chunks_exact(4).map(|p|Rgba8(p[0],p[1],p[2],p[3])).collect();
        Ok(Self{width,height,pixels})
    }
    pub fn to_rgba_bytes(&self)->Vec<u8> {
        let mut out=Vec::with_capacity(self.pixels.len()*4);
        for p in &self.pixels { out.extend_from_slice(&p.channels()); }
        out
    }
    pub fn pixel(&self,x:u32,y:u32)->Option<Rgba8> {
        if x>=self.width || y>=self.height { return None; }
        self.pixels.get((y as usize)*(self.width as usize)+(x as usize)).copied()
    }
    pub fn set_pixel(&mut self,x:u32,y:u32,color:Rgba8)->bool {
        if x>=self.width || y>=self.height { return false; }
        let i=(y as usize)*(self.width as usize)+(x as usize);
        self.pixels[i]=color; true
    }
    pub fn clear(&mut self,color:Rgba8) { self.pixels.fill(color); }
    pub fn blend_pixel(&mut self,x:u32,y:u32,color:Rgba8,opacity:f32,coverage:f32,mode:BlendMode) {
        if x>=self.width || y>=self.height { return; }
        let i=(y as usize)*(self.width as usize)+(x as usize);
        self.pixels[i]=blend(self.pixels[i],color,opacity.clamp(0.0,1.0)*coverage.clamp(0.0,1.0),mode);
    }
    pub fn stamp_soft(&mut self,cx:f32,cy:f32,radius:f32,hardness:f32,opacity:f32,color:Rgba8,mode:BlendMode) {
        if !cx.is_finite() || !cy.is_finite() || !radius.is_finite() || radius<=0.0 { return; }
        let r=radius.min(self.width.max(self.height) as f32);
        let left=(cx-r).floor().max(0.0) as u32;
        let top=(cy-r).floor().max(0.0) as u32;
        let right=(cx+r).ceil().min(self.width as f32) as u32;
        let bottom=(cy+r).ceil().min(self.height as f32) as u32;
        let hard=hardness.clamp(0.0,1.0);
        for y in top..bottom { for x in left..right {
            let dx=x as f32+0.5-cx; let dy=y as f32+0.5-cy;
            let normalized=(dx*dx+dy*dy).sqrt()/r;
            if normalized>1.0 { continue; }
            let coverage=if normalized<=hard || hard>=0.999 { 1.0 } else {
                let t=((1.0-normalized)/(1.0-hard)).clamp(0.0,1.0);
                t*t*(3.0-2.0*t)
            };
            self.blend_pixel(x,y,color,opacity,coverage,mode);
        }}
    }
    pub fn composite(&mut self,source:&Raster,opacity:f32,mode:BlendMode)->Result<(),&'static str> {
        if self.width!=source.width || self.height!=source.height { return Err("raster dimensions must match"); }
        for (i,p) in source.pixels.iter().enumerate() {
            let x=(i as u32)%self.width; let y=(i as u32)/self.width;
            self.blend_pixel(x,y,*p,opacity,1.0,mode);
        }
        Ok(())
    }
    pub fn stamp(&mut self,cx:f32,cy:f32,radius:f32,color:Rgba8) {
        self.stamp_soft(cx,cy,radius,1.0,1.0,color,BlendMode::Normal);
    }
    pub fn stroke(&mut self,points:&[(f32,f32)],radius:f32,color:Rgba8) {
        if points.is_empty() { return; }
        self.stamp(points[0].0,points[0].1,radius,color);
        for pair in points.windows(2) {
            let (x0,y0)=pair[0]; let (x1,y1)=pair[1];
            let distance=((x1-x0).powi(2)+(y1-y0).powi(2)).sqrt();
            let step=(radius.max(0.5)*0.35).max(0.5);
            let count=(distance/step).ceil().max(1.0) as usize;
            for n in 1..=count { let t=n as f32/count as f32; self.stamp(x0+(x1-x0)*t,y0+(y1-y0)*t,radius,color); }
        }
    }
}

fn blend(dst:Rgba8,src:Rgba8,opacity:f32,mode:BlendMode)->Rgba8 {
    let sa=(src.3 as f32/255.0)*opacity;
    let da=dst.3 as f32/255.0;
    if mode==BlendMode::Erase {
        let oa=da*(1.0-sa);
        if oa<=0.0 { return Rgba8::TRANSPARENT; }
        return Rgba8(dst.0,dst.1,dst.2,(oa*255.0).round() as u8);
    }
    let oa=sa+da*(1.0-sa);
    if oa<=0.0 { return Rgba8::TRANSPARENT; }
    let channel=|s:u8,d:u8| {
        let sf=s as f32/255.0; let df=d as f32/255.0;
        let mixed=match mode {
            BlendMode::Multiply=>sf*df,
            BlendMode::Screen=>1.0-(1.0-sf)*(1.0-df),
            BlendMode::Add=>(sf+df).min(1.0),
            _=>sf
        };
        let premul=(1.0-sa)*da*df+(1.0-da)*sa*sf+sa*da*mixed;
        ((premul/oa*255.0).round()).clamp(0.0,255.0) as u8
    };
    Rgba8(channel(src.0,dst.0),channel(src.1,dst.1),channel(src.2,dst.2),(oa*255.0).round() as u8)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn bounds_and_stamp_work() {
        let mut r=Raster::new(16,16,Rgba8::TRANSPARENT).unwrap();
        r.stamp(8.0,8.0,2.0,Rgba8::new(255,0,0,255));
        assert_eq!(r.pixel(8,8),Some(Rgba8::new(255,0,0,255)));
        assert_eq!(r.pixel(16,16),None);
    }
    #[test] fn byte_round_trip_checks_size() {
        let r=Raster::new(2,1,Rgba8::new(3,4,5,6)).unwrap();
        let b=r.to_rgba_bytes();
        assert_eq!(Raster::from_rgba_bytes(2,1,&b).unwrap(),r);
        assert!(Raster::from_rgba_bytes(2,1,&[0;7]).is_err());
    }
}
