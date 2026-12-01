//! Resolution-independent vector path model and CPU rasterization helpers.
use crate::drawing::DrawingEngine;
use crate::raster::Raster;
use crate::types::{Rgba8,Vec2};

#[derive(Clone,Copy,Debug,PartialEq)]
pub enum PathCommand { MoveTo(Vec2),LineTo(Vec2),CubicTo(Vec2,Vec2,Vec2),Close }
#[derive(Clone,Debug,Default,PartialEq)]
pub struct VectorPath { pub commands:Vec<PathCommand>,pub closed:bool }
impl VectorPath {
    pub fn move_to(&mut self,p:Vec2)->Result<(), &'static str> { check(p)?;self.commands.push(PathCommand::MoveTo(p));Ok(()) }
    pub fn line_to(&mut self,p:Vec2)->Result<(), &'static str> { check(p)?;if self.commands.is_empty(){return Err("path must begin with MoveTo");}self.commands.push(PathCommand::LineTo(p));Ok(()) }
    pub fn cubic_to(&mut self,a:Vec2,b:Vec2,end:Vec2)->Result<(), &'static str> {
        check(a)?;check(b)?;check(end)?;if self.commands.is_empty(){return Err("path must begin with MoveTo");}
        self.commands.push(PathCommand::CubicTo(a,b,end));Ok(())
    }
    pub fn close(&mut self) {self.commands.push(PathCommand::Close);self.closed=true;}
    pub fn flatten(&self,segments_per_curve:usize)->Result<Vec<Vec2>, &'static str> {
        let mut out=Vec::new();let mut current=Vec2::ZERO;let mut start=Vec2::ZERO;
        let n=segments_per_curve.clamp(2,256);
        for command in &self.commands {
            match *command {
                PathCommand::MoveTo(p)=>{current=p;start=p;out.push(p);}
                PathCommand::LineTo(p)=>{current=p;out.push(p);}
                PathCommand::CubicTo(a,b,end)=>{
                    let origin=current;
                    for i in 1..=n {
                        let t=i as f32/n as f32;let u=1.0-t;
                        let p=origin*(u*u*u)+a*(3.0*u*u*t)+b*(3.0*u*t*t)+end*(t*t*t);
                        out.push(p);
                    }
                    current=end;
                }
                PathCommand::Close=>{if current.distance(start)>0.0001 {out.push(start);}current=start;}
            }
            if out.len()>1_000_000{return Err("vector path exceeds point limit");}
        }
        Ok(out)
    }
}
fn check(p:Vec2)->Result<(), &'static str>{if p.is_finite(){Ok(())}else{Err("path point must be finite")}}
pub struct VectorEngine;
impl VectorEngine {
    pub fn stroke(path:&VectorPath,target:&mut Raster,width:f32,color:Rgba8)->Result<(), &'static str> {
        if !width.is_finite()||width<=0.0{return Err("stroke width must be positive");}
        let points=path.flatten(24)?;
        for pair in points.windows(2){DrawingEngine::line(target,pair[0],pair[1],width,color)?;}
        Ok(())
    }
    pub fn fill(path:&VectorPath,target:&mut Raster,color:Rgba8)->Result<usize, &'static str> {
        if !path.closed{return Err("fill requires a closed path");}
        let points=path.flatten(24)?;
        if points.len()<3{return Err("fill path needs at least three points");}
        let mut count=0;
        for y in 0..target.height {
            let scan=y as f32+0.5;let mut intersections=Vec::new();
            for edge in points.windows(2){
                let a=edge[0];let b=edge[1];
                if (a.y>scan)!=(b.y>scan){
                    intersections.push(a.x+(scan-a.y)*(b.x-a.x)/(b.y-a.y));
                }
            }
            intersections.sort_by(|a,b|a.total_cmp(b));
            for pair in intersections.chunks_exact(2){
                let left=pair[0].ceil().max(0.0).min(target.width as f32) as u32;
                let right=pair[1].ceil().max(0.0).min(target.width as f32) as u32;
                for x in left..right{target.blend_pixel(x,y,color,1.0,1.0,crate::types::BlendMode::Normal);count+=1;}
            }
        }
        Ok(count)
    }
}
#[cfg(test)]
mod tests{
 use super::*;
 #[test]fn cubic_curve_flattens_and_closed_shape_fills(){
  let mut p=VectorPath::default();p.move_to(Vec2::new(2.0,2.0)).unwrap();
  p.cubic_to(Vec2::new(8.0,0.0),Vec2::new(12.0,12.0),Vec2::new(18.0,2.0)).unwrap();
  p.line_to(Vec2::new(18.0,18.0)).unwrap();p.line_to(Vec2::new(2.0,18.0)).unwrap();p.close();
  assert!(p.flatten(16).unwrap().len()>10);
  let mut r=Raster::new(24,24,Rgba8::TRANSPARENT).unwrap();
  assert!(VectorEngine::fill(&p,&mut r,Rgba8::BLACK).unwrap()>0);
 }
}
