//! Non-destructive transform sessions and geometric selection operations.

use crate::types::{Rect,Transform2D,Vec2};

#[derive(Clone,Copy,Debug,PartialEq,Eq)]
pub enum TransformHandle { Move,Rotate,Scale,Skew,Pivot }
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
        let corners=[
            self.bounds.min,Vec2::new(self.bounds.max.x,self.bounds.min.y),
            self.bounds.max,Vec2::new(self.bounds.min.x,self.bounds.max.y)
        ].map(|p|self.current.transform_point(p));
        let mut min=corners[0]; let mut max=corners[0];
        for p in corners.iter().skip(1) {
            min=Vec2::new(min.x.min(p.x),min.y.min(p.y));
            max=Vec2::new(max.x.max(p.x),max.y.max(p.y));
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
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn cancel_restores_original_transform() {
        let original=Transform2D::IDENTITY;
        let mut s=TransformSession::begin(original,Rect::from_xywh(0.0,0.0,10.0,10.0));
        s.translate(Vec2::new(5.0,3.0)).unwrap();
        assert_eq!(s.cancel(),original);
    }
}
