//! Brush presets and pressure-aware stroke sampling.
use crate::raster::Raster;
use crate::types::{BlendMode,Rgba8,Vec2};

#[derive(Clone,Copy,Debug,Default,PartialEq,Eq)]
pub enum BrushTip { #[default] Round,Square }
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BrushSettings {
    pub size:f32,pub opacity:f32,pub flow:f32,pub spacing:f32,pub hardness:f32,
    pub pressure_size:f32,pub pressure_opacity:f32,pub tip:BrushTip,pub angle_radians:f32,
    pub tilt_angle:bool,pub stabilization:f32
}
impl Default for BrushSettings {
    fn default()->Self {
        Self{size:12.0,opacity:1.0,flow:1.0,spacing:0.18,hardness:0.85,pressure_size:0.75,
            pressure_opacity:0.35,tip:BrushTip::Round,angle_radians:0.0,tilt_angle:false,stabilization:0.0}
    }
}
impl BrushSettings {
    pub fn validate(&self)->Result<(),&'static str> {
        if !self.size.is_finite() || self.size<=0.0 || self.size>1024.0 { return Err("brush size must be in (0, 1024]"); }
        if !self.angle_radians.is_finite() {return Err("brush angle must be finite");}
        for v in [self.opacity,self.flow,self.spacing,self.hardness,self.pressure_size,self.pressure_opacity] {
            if !v.is_finite() || !(0.0..=1.0).contains(&v) { return Err("brush parameters must be between 0 and 1"); }
        }
        if !self.stabilization.is_finite() || !(0.0..=0.95).contains(&self.stabilization) {return Err("stabilization must be between 0 and 0.95");}
        if self.spacing<0.01 { return Err("brush spacing must be at least 0.01"); }
        Ok(())
    }
}
#[derive(Clone, Debug, PartialEq)]
pub struct BrushPreset { pub name:String,pub settings:BrushSettings }
impl BrushPreset {
    pub fn new(name:impl Into<String>,settings:BrushSettings)->Result<Self,&'static str> {
        settings.validate()?; Ok(Self{name:name.into(),settings})
    }
}
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct StrokePoint { pub position:Vec2,pub pressure:f32,pub tilt:Vec2,pub time_ms:u64 }
impl StrokePoint {
    pub fn new(x:f32,y:f32,pressure:f32,time_ms:u64)->Self {
        Self{position:Vec2::new(x,y),pressure:pressure.clamp(0.0,1.0),tilt:Vec2::ZERO,time_ms}
    }
    pub fn with_tilt(mut self,x:f32,y:f32)->Self {self.tilt=Vec2::new(x,y);self}
}
pub struct BrushEngine;
impl BrushEngine {
    pub fn paint_stroke(target:&mut Raster,points:&[StrokePoint],settings:BrushSettings,color:Rgba8,mode:BlendMode)->Result<(), &'static str> {
        settings.validate()?;
        if points.is_empty() {return Ok(());}
        if points.iter().any(|p|!p.position.is_finite() || !p.pressure.is_finite() || !p.tilt.is_finite()) {
            return Err("stroke contains non-finite input");
        }
        let mut smoothed=Vec::with_capacity(points.len());
        let mut previous=points[0];
        smoothed.push(previous);
        let response=1.0-settings.stabilization*0.9;
        for point in points.iter().skip(1) {
            let mut filtered=*point;
            filtered.position=previous.position.lerp(point.position,response);
            filtered.pressure=previous.pressure+(point.pressure-previous.pressure)*response;
            filtered.tilt=previous.tilt.lerp(point.tilt,response);
            smoothed.push(filtered); previous=filtered;
        }
        let step=(settings.size*settings.spacing).max(0.25);
        Self::stamp(target,smoothed[0],settings,color,mode);
        for pair in smoothed.windows(2) {
            let a=pair[0]; let b=pair[1];
            let distance=a.position.distance(b.position);
            let count=(distance/step).ceil().max(1.0).min(100_000.0) as usize;
            for n in 1..=count {
                let t=n as f32/count as f32;
                let point=StrokePoint {
                    position:a.position.lerp(b.position,t),
                    pressure:a.pressure+(b.pressure-a.pressure)*t,
                    tilt:a.tilt.lerp(b.tilt,t),
                    time_ms:a.time_ms+((b.time_ms.saturating_sub(a.time_ms)) as f32*t) as u64
                };
                Self::stamp(target,point,settings,color,mode);
            }
        }
        Ok(())
    }
    fn stamp(target:&mut Raster,p:StrokePoint,s:BrushSettings,color:Rgba8,mode:BlendMode) {
        let pressure=p.pressure.clamp(0.0,1.0);
        let size_factor=1.0-s.pressure_size*(1.0-pressure);
        let opacity_factor=1.0-s.pressure_opacity*(1.0-pressure);
        let radius=(s.size*size_factor).max(0.1)*0.5;
        let opacity=(s.opacity*opacity_factor*s.flow).clamp(0.0,1.0);
        let tilt_rotation=if s.tilt_angle && p.tilt.length()>0.001 {p.tilt.y.atan2(p.tilt.x)} else {0.0};
        let angle=s.angle_radians+tilt_rotation;
        match s.tip {
            BrushTip::Round=>target.stamp_soft(p.position.x,p.position.y,radius,s.hardness,opacity,color,mode),
            BrushTip::Square=>stamp_square(target,p.position,radius,angle,opacity,color,mode)
        }
    }
}
fn stamp_square(target:&mut Raster,center:Vec2,radius:f32,angle:f32,opacity:f32,color:Rgba8,mode:BlendMode) {
    let (sin,cos)=angle.sin_cos();
    let extent=radius*std::f32::consts::SQRT_2;
    let left=(center.x-extent).floor().max(0.0) as u32;
    let top=(center.y-extent).floor().max(0.0) as u32;
    let right=(center.x+extent).ceil().min(target.width as f32) as u32;
    let bottom=(center.y+extent).ceil().min(target.height as f32) as u32;
    for y in top..bottom {for x in left..right {
        let dx=x as f32+0.5-center.x; let dy=y as f32+0.5-center.y;
        let local_x=dx*cos+dy*sin; let local_y=-dx*sin+dy*cos;
        let edge=radius-local_x.abs().max(local_y.abs());
        let coverage=(edge+0.5).clamp(0.0,1.0);
        if coverage>0.0 {target.blend_pixel(x,y,color,opacity,coverage,mode);}
    }}
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn pressure_stroke_paints_continuously() {
        let mut r=Raster::new(64,16,Rgba8::TRANSPARENT).unwrap();
        let pts=[StrokePoint::new(2.0,8.0,1.0,0),StrokePoint::new(60.0,8.0,1.0,100)];
        BrushEngine::paint_stroke(&mut r,&pts,BrushSettings::default(),Rgba8::BLACK,BlendMode::Normal).unwrap();
        assert_ne!(r.pixel(31,8),Some(Rgba8::TRANSPARENT));
    }
    #[test] fn square_tip_is_supported() {
        let mut r=Raster::new(32,32,Rgba8::TRANSPARENT).unwrap();
        let settings=BrushSettings{size:10.0,tip:BrushTip::Square,..BrushSettings::default()};
        BrushEngine::paint_stroke(&mut r,&[StrokePoint::new(16.0,16.0,1.0,0)],settings,Rgba8::BLACK,BlendMode::Normal).unwrap();
        assert_ne!(r.pixel(11,11),Some(Rgba8::TRANSPARENT));
    }
}
