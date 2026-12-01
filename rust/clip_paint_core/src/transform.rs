//! Non-destructive transform sessions and raster resampling.
use crate::raster::Raster;
use crate::types::{Rect,Rgba8,Transform2D,Vec2};

#[derive(Clone,Copy,Debug,PartialEq,Eq)]
pub enum TransformHandle { Move,Rotate,Scale,Skew,Pivot }
#[derive(Clone,Copy,Debug,PartialEq,Eq)]
pub enum TransformFilter { Nearest,Bilinear }
#[derive(Clone,Debug,PartialEq)]
pub struct TransformSession { pub original:Transform2D,pub current:Transform2D,pub bounds:Rect,pub active:bool }
impl TransformSession {
    pub fn begin(original:Transform2D,bounds:Rect)->Self { Self{original,current:original,bounds,active:true} }
    pub fn translate(&mut self,delta:Vec2)->Result<(),&'static str> {
        self.ensure_active()?; if !delta.is_finite() { return Err("translation must be finite"); }
        self.current.position=self.current.position+delta; Ok(())
    }
    pub fn rotate(&mut self,radians:f32)->Result<(),&'static str> {
        self.ensure_active()?; if !radians.is_finite() { return Err("rotation must be finite"); }
        self.current.rotation+=radians; Ok(())
    }
    pub fn scale(&mut self,factor:Vec2,uniform:bool)->Result<(),&'static str> {
        self.ensure_active()?; if !factor.is_finite() { return Err("scale must be finite"); }
        let f=if uniform { let v=factor.x; Vec2::new(v,v) } else { factor };
        self.current.scale=Vec2::new((self.current.scale.x*f.x).clamp(-100.0,100.0),(self.current.scale.y*f.y).clamp(-100.0,100.0));
        Ok(())
    }
    pub fn set_pivot(&mut self,pivot:Vec2)->Result<(),&'static str> {
        self.ensure_active()?; if !pivot.is_finite() { return Err("pivot must be finite"); }
        self.current.pivot=pivot; Ok(())
    }
    pub fn transformed_bounds(&self)->Rect {
        let corners=[self.bounds.min,Vec2::new(self.bounds.max.x,self.bounds.min.y),self.bounds.max,Vec2::new(self.bounds.min.x,self.bounds.max.y)].map(|p|self.current.transform_point(p));
        let mut min=corners[0]; let mut max=corners[0];
        for p in corners.iter().skip(1) {
            min=Vec2::new(min.x.min(p.x),min.y.min(p.y)); max=Vec2::new(max.x.max(p.x),max.y.max(p.y));
        }
        Rect{min,max}
    }
    pub fn commit(mut self)->Transform2D { self.active=false; self.current }
    pub fn cancel(mut self)->Transform2D { self.active=false; self.original }
    fn ensure_active(&self)->Result<(),&'static str> { if self.active {Ok(())} else {Err("transform session is closed")} }
}
pub struct TransformEngine;
impl TransformEngine {
    pub fn begin(transform:Transform2D,bounds:Rect)->TransformSession { TransformSession::begin(transform,bounds) }
    pub fn transform_point(transform:Transform2D,point:Vec2)->Vec2 { transform.transform_point(point) }
    pub fn inverse_point(transform:Transform2D,point:Vec2)->Option<Vec2> { transform.inverse_point(point) }
    /// Applies a transform to a same-sized transparent canvas using inverse mapping.
    pub fn apply_raster(source:&Raster,transform:Transform2D,filter:TransformFilter)->Result<Raster,&'static str> {
        if !transform.position.is_finite() || !transform.scale.is_finite() || !transform.rotation.is_finite() || !transform.pivot.is_finite() {
            return Err("transform contains non-finite values");
        }
        let inverse=transform.to_affine().inverse().ok_or("cannot rasterize a singular transform")?;
        let mut output=Raster::new(source.width,source.height,Rgba8::TRANSPARENT)?;
        for y in 0..source.height { for x in 0..source.width {
            let p=inverse.transform_point(Vec2::new(x as f32+0.5,y as f32+0.5));
            let pixel=match filter { TransformFilter::Nearest=>sample_nearest(source,p), TransformFilter::Bilinear=>sample_bilinear(source,p) };
            output.set_pixel(x,y,pixel);
        }}
        Ok(output)
    }
}
fn sample_nearest(source:&Raster,p:Vec2)->Rgba8 {
    if p.x<0.0 || p.y<0.0 || p.x>=source.width as f32 || p.y>=source.height as f32 {return Rgba8::TRANSPARENT;}
    source.pixel(p.x.floor() as u32,p.y.floor() as u32).unwrap_or(Rgba8::TRANSPARENT)
}
fn sample_bilinear(source:&Raster,p:Vec2)->Rgba8 {
    let fx=p.x-0.5; let fy=p.y-0.5;
    let x0=fx.floor() as i32; let y0=fy.floor() as i32;
    let tx=fx-x0 as f32; let ty=fy-y0 as f32;
    let samples=[
        (get_pixel(source,x0,y0),(1.0-tx)*(1.0-ty)),
        (get_pixel(source,x0+1,y0),tx*(1.0-ty)),
        (get_pixel(source,x0,y0+1),(1.0-tx)*ty),
        (get_pixel(source,x0+1,y0+1),tx*ty)
    ];
    let mut alpha=0.0f32; let mut red=0.0f32; let mut green=0.0f32; let mut blue=0.0f32;
    for (pixel,weight) in samples {
        let a=pixel.3 as f32/255.0*weight; alpha+=a;
        red+=pixel.0 as f32/255.0*a; green+=pixel.1 as f32/255.0*a; blue+=pixel.2 as f32/255.0*a;
    }
    if alpha<=0.0 {return Rgba8::TRANSPARENT;}
    Rgba8((red/alpha*255.0).round().clamp(0.0,255.0) as u8,
          (green/alpha*255.0).round().clamp(0.0,255.0) as u8,
          (blue/alpha*255.0).round().clamp(0.0,255.0) as u8,
          (alpha*255.0).round().clamp(0.0,255.0) as u8)
}
fn get_pixel(source:&Raster,x:i32,y:i32)->Rgba8 {
    if x<0 || y<0 {return Rgba8::TRANSPARENT;}
    source.pixel(x as u32,y as u32).unwrap_or(Rgba8::TRANSPARENT)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn cancel_restores_original_transform() {
        let original=Transform2D::IDENTITY;
        let mut s=TransformSession::begin(original,Rect::from_xywh(0.0,0.0,10.0,10.0));
        s.translate(Vec2::new(5.0,3.0)).unwrap(); assert_eq!(s.cancel(),original);
    }
    #[test] fn raster_transform_moves_a_pixel() {
        let mut r=Raster::new(8,4,Rgba8::TRANSPARENT).unwrap();
        r.set_pixel(1,1,Rgba8::new(255,0,0,255));
        let mut t=Transform2D::IDENTITY; t.position=Vec2::new(2.0,0.0);
        let out=TransformEngine::apply_raster(&r,t,TransformFilter::Nearest).unwrap();
        assert_eq!(out.pixel(3,1),Some(Rgba8::new(255,0,0,255)));
    }
}
