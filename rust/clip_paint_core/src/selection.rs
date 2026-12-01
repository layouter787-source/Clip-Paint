//! Pixel selection masks and boolean selection operations.

use crate::raster::Raster;
use crate::types::{Rect,Rgba8,Vec2};

#[derive(Clone,Copy,Debug,PartialEq,Eq)]
pub enum SelectionOperation { Replace,Add,Subtract,Intersect }
#[derive(Clone,Debug,PartialEq,Eq)]
pub struct SelectionMask { pub width:u32,pub height:u32,pub values:Vec<u8> }
impl SelectionMask {
    pub fn new(width:u32,height:u32)->Result<Self,&'static str> {
        let count=(width as usize).checked_mul(height as usize).ok_or("selection dimensions overflow")?;
        if width==0 || height==0 || count>64_000_000 { return Err("invalid or excessively large selection"); }
        Ok(Self{width,height,values:vec![0;count]})
    }
    pub fn full(width:u32,height:u32)->Result<Self,&'static str> {
        let mut m=Self::new(width,height)?; m.values.fill(255); Ok(m)
    }
    pub fn get(&self,x:u32,y:u32)->Option<u8> {
        if x>=self.width || y>=self.height {return None;}
        self.values.get((y as usize)*(self.width as usize)+x as usize).copied()
    }
    pub fn set(&mut self,x:u32,y:u32,value:u8)->bool {
        if x>=self.width || y>=self.height {return false;}
        self.values[(y as usize)*(self.width as usize)+x as usize]=value; true
    }
    pub fn is_empty(&self)->bool { self.values.iter().all(|v|*v==0) }
    pub fn bounds(&self)->Option<Rect> {
        let mut min=Vec2::new(self.width as f32,self.height as f32);
        let mut max=Vec2::new(-1.0,-1.0);
        for y in 0..self.height { for x in 0..self.width {
            if self.get(x,y).unwrap_or(0)>0 {
                min.x=min.x.min(x as f32); min.y=min.y.min(y as f32);
                max.x=max.x.max(x as f32+1.0); max.y=max.y.max(y as f32+1.0);
            }
        }}
        if max.x<0.0 {None} else {Some(Rect{min,max})}
    }
    pub fn combine(&mut self,other:&Self,operation:SelectionOperation)->Result<(),&'static str> {
        if self.width!=other.width || self.height!=other.height {return Err("selection dimensions must match");}
        for (a,b) in self.values.iter_mut().zip(other.values.iter()) {
            *a=match operation {
                SelectionOperation::Replace=>*b,
                SelectionOperation::Add=> (*a).max(*b),
                SelectionOperation::Subtract=>((*a as u16*(255-*b as u16))/255) as u8,
                SelectionOperation::Intersect=>((*a as u16**b as u16)/255) as u8
            };
        }
        Ok(())
    }
    pub fn invert(&mut self) { for v in &mut self.values {*v=255-*v;} }
    pub fn apply_to_raster(&self,raster:&mut Raster)->Result<(),&'static str> {
        if self.width!=raster.width || self.height!=raster.height {return Err("selection and raster dimensions must match");}
        for (pixel,mask) in raster.pixels.iter_mut().zip(self.values.iter()) {
            pixel.3=((pixel.3 as u16**mask as u16)/255) as u8;
        }
        Ok(())
    }
    pub fn extract(&self,raster:&Raster)->Result<Raster,&'static str> {
        if self.width!=raster.width || self.height!=raster.height {return Err("selection and raster dimensions must match");}
        let mut out=Raster::new(self.width,self.height,Rgba8::TRANSPARENT)?;
        for (i,pixel) in raster.pixels.iter().enumerate() {
            let mask=self.values[i];
            out.pixels[i]=Rgba8(pixel.0,pixel.1,pixel.2,((pixel.3 as u16*mask as u16)/255) as u8);
        }
        Ok(out)
    }
}

pub struct SelectionEngine;
impl SelectionEngine {
    pub fn rectangle(width:u32,height:u32,rect:Rect)->Result<SelectionMask,&'static str> {
        let mut mask=SelectionMask::new(width,height)?;
        let x0=rect.min.x.floor().max(0.0).min(width as f32) as u32;
        let y0=rect.min.y.floor().max(0.0).min(height as f32) as u32;
        let x1=rect.max.x.ceil().max(0.0).min(width as f32) as u32;
        let y1=rect.max.y.ceil().max(0.0).min(height as f32) as u32;
        for y in y0..y1 { for x in x0..x1 {mask.set(x,y,255);} }
        Ok(mask)
    }
    pub fn ellipse(width:u32,height:u32,center:Vec2,radii:Vec2)->Result<SelectionMask,&'static str> {
        if !center.is_finite() || !radii.is_finite() || radii.x<=0.0 || radii.y<=0.0 {return Err("ellipse radii must be positive and finite");}
        let mut mask=SelectionMask::new(width,height)?;
        let x0=(center.x-radii.x).floor().max(0.0).min(width as f32) as u32;
        let y0=(center.y-radii.y).floor().max(0.0).min(height as f32) as u32;
        let x1=(center.x+radii.x).ceil().max(0.0).min(width as f32) as u32;
        let y1=(center.y+radii.y).ceil().max(0.0).min(height as f32) as u32;
        for y in y0..y1 {for x in x0..x1 {
            let dx=(x as f32+0.5-center.x)/radii.x;
            let dy=(y as f32+0.5-center.y)/radii.y;
            if dx*dx+dy*dy<=1.0 {mask.set(x,y,255);}
        }}
        Ok(mask)
    }
    /// Polygon/lasso selection using an even-odd point-in-polygon test.
    pub fn polygon(width:u32,height:u32,points:&[Vec2])->Result<SelectionMask,&'static str> {
        if points.len()<3 || points.iter().any(|p|!p.is_finite()) {return Err("lasso needs at least three finite points");}
        let mut mask=SelectionMask::new(width,height)?;
        let mut min=points[0]; let mut max=points[0];
        for p in points.iter().skip(1) {
            min=Vec2::new(min.x.min(p.x),min.y.min(p.y)); max=Vec2::new(max.x.max(p.x),max.y.max(p.y));
        }
        let x0=min.x.floor().max(0.0).min(width as f32) as u32;
        let y0=min.y.floor().max(0.0).min(height as f32) as u32;
        let x1=max.x.ceil().max(0.0).min(width as f32) as u32;
        let y1=max.y.ceil().max(0.0).min(height as f32) as u32;
        for y in y0..y1 {for x in x0..x1 {
            if point_in_polygon(Vec2::new(x as f32+0.5,y as f32+0.5),points) {mask.set(x,y,255);}
        }}
        Ok(mask)
    }
}
fn point_in_polygon(p:Vec2,points:&[Vec2])->bool {
    let mut inside=false; let mut j=points.len()-1;
    for i in 0..points.len() {
        let a=points[i]; let b=points[j];
        if (a.y>p.y)!=(b.y>p.y) {
            let crossing=(b.x-a.x)*(p.y-a.y)/(b.y-a.y)+a.x;
            if p.x<crossing {inside=!inside;}
        }
        j=i;
    }
    inside
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn selection_boolean_ops_and_extract() {
        let mut a=SelectionEngine::rectangle(8,8,Rect::from_xywh(1.0,1.0,4.0,4.0)).unwrap();
        let b=SelectionEngine::rectangle(8,8,Rect::from_xywh(3.0,3.0,4.0,4.0)).unwrap();
        a.combine(&b,SelectionOperation::Intersect).unwrap();
        assert_eq!(a.get(3,3),Some(255)); assert_eq!(a.get(1,1),Some(0));
        let mut r=Raster::new(8,8,Rgba8::WHITE).unwrap();
        let cut=a.extract(&r).unwrap(); assert_eq!(cut.pixel(3,3).unwrap().3,255);
        a.apply_to_raster(&mut r).unwrap(); assert_eq!(r.pixel(1,1).unwrap().3,0);
    }
}
