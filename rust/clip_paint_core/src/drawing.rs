//! Drawing tools operating on editable raster cels.

use crate::brush::{BrushEngine,BrushSettings,StrokePoint};
use crate::raster::Raster;
use crate::types::{BlendMode,Rgba8,Vec2};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DrawTool { Brush, Eraser, Line, Rectangle, Ellipse }
pub struct DrawingEngine;
impl DrawingEngine {
    pub fn stroke(target:&mut Raster,tool:DrawTool,points:&[StrokePoint],settings:BrushSettings,color:Rgba8)->Result<(), &'static str> {
        let mode=if tool==DrawTool::Eraser { BlendMode::Erase } else { BlendMode::Normal };
        BrushEngine::paint_stroke(target,points,settings,color,mode)
    }
    pub fn line(target:&mut Raster,a:Vec2,b:Vec2,width:f32,color:Rgba8)->Result<(), &'static str> {
        let settings=BrushSettings{size:width.max(0.1),spacing:0.12,pressure_size:0.0,pressure_opacity:0.0,..BrushSettings::default()};
        let points=[StrokePoint{position:a,pressure:1.0,tilt:Vec2::ZERO,time_ms:0},StrokePoint{position:b,pressure:1.0,tilt:Vec2::ZERO,time_ms:1}];
        BrushEngine::paint_stroke(target,&points,settings,color,BlendMode::Normal)
    }
    pub fn rectangle(target:&mut Raster,a:Vec2,b:Vec2,width:f32,color:Rgba8)->Result<(), &'static str> {
        let l=a.x.min(b.x); let r=a.x.max(b.x); let t=a.y.min(b.y); let bot=a.y.max(b.y);
        Self::line(target,Vec2::new(l,t),Vec2::new(r,t),width,color)?;
        Self::line(target,Vec2::new(r,t),Vec2::new(r,bot),width,color)?;
        Self::line(target,Vec2::new(r,bot),Vec2::new(l,bot),width,color)?;
        Self::line(target,Vec2::new(l,bot),Vec2::new(l,t),width,color)
    }
    pub fn ellipse(target:&mut Raster,center:Vec2,radii:Vec2,width:f32,color:Rgba8)->Result<(), &'static str> {
        if !center.is_finite() || !radii.is_finite() || radii.x<=0.0 || radii.y<=0.0 { return Err("ellipse radii must be positive and finite"); }
        let circumference=std::f32::consts::TAU*((radii.x*radii.x+radii.y*radii.y)*0.5).sqrt();
        let count=(circumference/2.0).ceil().clamp(24.0,4096.0) as usize;
        let settings=BrushSettings{size:width.max(0.1),spacing:0.1,pressure_size:0.0,pressure_opacity:0.0,..BrushSettings::default()};
        let points=(0..=count).map(|i|{
            let angle=std::f32::consts::TAU*i as f32/count as f32;
            StrokePoint{position:Vec2::new(center.x+radii.x*angle.cos(),center.y+radii.y*angle.sin()),pressure:1.0,tilt:Vec2::ZERO,time_ms:i as u64}
        }).collect::<Vec<_>>();
        BrushEngine::paint_stroke(target,&points,&settings,color,BlendMode::Normal)
    }
    /// Contiguous flood fill using maximum per-channel color distance as its tolerance.
    pub fn flood_fill(target:&mut Raster,x:u32,y:u32,replacement:Rgba8,tolerance:u8)->Result<usize,&'static str> {
        if x>=target.width || y>=target.height { return Err("fill origin is outside the canvas"); }
        let original=target.pixel(x,y).ok_or("invalid fill origin")?;
        if original==replacement { return Ok(0); }
        let close=|candidate:Rgba8| {
            let a=original.channels(); let b=candidate.channels();
            a.iter().zip(b.iter()).all(|(left,right)|left.abs_diff(*right)<=tolerance)
        };
        let mut stack=vec![(x,y)]; let mut changed=0usize;
        while let Some((px,py))=stack.pop() {
            let Some(current)=target.pixel(px,py) else { continue; };
            if !close(current) { continue; }
            target.set_pixel(px,py,replacement); changed+=1;
            if changed>64_000_000 { return Err("fill exceeded the pixel safety limit"); }
            if px>0 { stack.push((px-1,py)); }
            if px+1<target.width { stack.push((px+1,py)); }
            if py>0 { stack.push((px,py-1)); }
            if py+1<target.height { stack.push((px,py+1)); }
        }
        Ok(changed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn rectangle_draws_edges() {
        let mut r=Raster::new(20,20,Rgba8::TRANSPARENT).unwrap();
        DrawingEngine::rectangle(&mut r,Vec2::new(2.0,2.0),Vec2::new(15.0,15.0),1.0,Rgba8::BLACK).unwrap();
        assert_ne!(r.pixel(8,2),Some(Rgba8::TRANSPARENT));
    }
    #[test] fn fill_stays_inside_target() {
        let mut r=Raster::new(3,3,Rgba8::WHITE).unwrap();
        assert_eq!(DrawingEngine::flood_fill(&mut r,1,1,Rgba8::BLACK,0).unwrap(),9);
    }
}
