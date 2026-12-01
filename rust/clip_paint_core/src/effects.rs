//! CPU reference image effects. GPU implementation can preserve these semantics.
use crate::raster::Raster;
use crate::types::Rgba8;

#[derive(Clone,Copy,Debug,PartialEq)]
pub enum Effect { Grayscale,Invert,Brightness(f32),Contrast(f32),Saturation(f32),BoxBlur(u8) }
pub struct EffectsEngine;
impl EffectsEngine {
 pub fn apply(source:&Raster,effect:Effect)->Result<Raster,&'static str>{
  let mut out=source.clone();
  match effect{
   Effect::Grayscale=>for p in &mut out.pixels{let y=(0.2126*p.0 as f32+0.7152*p.1 as f32+0.0722*p.2 as f32).round() as u8;*p=Rgba8(y,y,y,p.3);},
   Effect::Invert=>for p in &mut out.pixels{*p=Rgba8(255-p.0,255-p.1,255-p.2,p.3);},
   Effect::Brightness(amount)=>{if !amount.is_finite(){return Err("brightness must be finite");}for p in &mut out.pixels{p.0=channel(p.0 as f32+amount*255.0);p.1=channel(p.1 as f32+amount*255.0);p.2=channel(p.2 as f32+amount*255.0);}},
   Effect::Contrast(amount)=>{if !amount.is_finite()||!(-1.0..=1.0).contains(&amount){return Err("contrast must be between -1 and 1");}let factor=(1.0+amount).max(0.0);for p in &mut out.pixels{p.0=channel((p.0 as f32-127.5)*factor+127.5);p.1=channel((p.1 as f32-127.5)*factor+127.5);p.2=channel((p.2 as f32-127.5)*factor+127.5);}},
   Effect::Saturation(amount)=>{if !amount.is_finite()||!(0.0..=2.0).contains(&amount){return Err("saturation must be between 0 and 2");}for p in &mut out.pixels{let gray=0.2126*p.0 as f32+0.7152*p.1 as f32+0.0722*p.2 as f32;p.0=channel(gray+(p.0 as f32-gray)*amount);p.1=channel(gray+(p.1 as f32-gray)*amount);p.2=channel(gray+(p.2 as f32-gray)*amount);}},
   Effect::BoxBlur(radius)=>{if radius>32{return Err("blur radius is capped at 32 pixels");}if radius>0{out=box_blur(source,radius as i32)?;}}
  }
  Ok(out)
 }
}
fn channel(v:f32)->u8{v.round().clamp(0.0,255.0) as u8}
fn box_blur(src:&Raster,r:i32)->Result<Raster,&'static str>{
 let mut out=Raster::new(src.width,src.height,Rgba8::TRANSPARENT)?;
 for y in 0..src.height as i32{for x in 0..src.width as i32{
  let mut sum=[0u64;4];let mut n=0u64;
  for yy in (y-r).max(0)..=(y+r).min(src.height as i32-1){for xx in (x-r).max(0)..=(x+r).min(src.width as i32-1){
   let p=src.pixel(xx as u32,yy as u32).unwrap();sum[0]+=p.0 as u64;sum[1]+=p.1 as u64;sum[2]+=p.2 as u64;sum[3]+=p.3 as u64;n+=1;
  }}
  out.set_pixel(x as u32,y as u32,Rgba8((sum[0]/n) as u8,(sum[1]/n) as u8,(sum[2]/n) as u8,(sum[3]/n) as u8));
 }}
 Ok(out)
}
#[cfg(test)]mod tests{use super::*;#[test]fn invert_and_gray_preserve_alpha(){let mut r=Raster::new(1,1,Rgba8::new(10,20,30,77)).unwrap();let i=EffectsEngine::apply(&r,Effect::Invert).unwrap();assert_eq!(i.pixel(0,0),Some(Rgba8::new(245,235,225,77)));r=EffectsEngine::apply(&i,Effect::Grayscale).unwrap();assert_eq!(r.pixel(0,0).unwrap().3,77);}}
