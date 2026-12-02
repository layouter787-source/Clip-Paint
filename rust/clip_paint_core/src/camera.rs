//! Two-dimensional camera: pan, anchored zoom, rotation and coordinate conversion.

use crate::types::Vec2;

#[derive(Clone,Copy,Debug,PartialEq)]
pub struct CameraState { pub position:Vec2,pub zoom:f32,pub rotation:f32,pub viewport:Vec2 }
impl CameraState {
    pub fn new(viewport:Vec2)->Result<Self,&'static str> {
        if !viewport.is_finite() || viewport.x<=0.0 || viewport.y<=0.0 { return Err("viewport dimensions must be positive and finite"); }
        Ok(Self{position:Vec2::ZERO,zoom:1.0,rotation:0.0,viewport})
    }
    pub fn world_to_screen(&self,world:Vec2)->Vec2 {
        let local=rotate(world-self.position,-self.rotation)*self.zoom;
        self.viewport*0.5+local
    }
    pub fn screen_to_world(&self,screen:Vec2)->Vec2 {
        self.position+rotate((screen-self.viewport*0.5)/self.zoom,self.rotation)
    }
    pub fn pan_screen(&mut self,delta:Vec2) {
        if delta.is_finite() { self.position=self.position+rotate(delta/self.zoom,self.rotation)*-1.0; }
    }
    pub fn set_zoom(&mut self,zoom:f32)->Result<(),&'static str> {
        if !zoom.is_finite() { return Err("zoom must be finite"); }
        self.zoom=zoom.clamp(0.05,32.0); Ok(())
    }
    /// Keeps the world point under the cursor stationary while zooming.
    pub fn zoom_at(&mut self,screen_anchor:Vec2,factor:f32)->Result<(),&'static str> {
        if !factor.is_finite() || factor<=0.0 { return Err("zoom factor must be positive and finite"); }
        let world_before=self.screen_to_world(screen_anchor);
        self.zoom=(self.zoom*factor).clamp(0.05,32.0);
        let world_after=self.screen_to_world(screen_anchor);
        self.position=self.position+(world_before-world_after);
        Ok(())
    }
    pub fn rotate_at(&mut self,screen_anchor:Vec2,delta_radians:f32)->Result<(),&'static str> {
        if !delta_radians.is_finite() { return Err("rotation must be finite"); }
        let world_before=self.screen_to_world(screen_anchor);
        self.rotation=(self.rotation+delta_radians)%(std::f32::consts::TAU);
        let world_after=self.screen_to_world(screen_anchor);
        self.position=self.position+(world_before-world_after);
        Ok(())
    }
    pub fn resize_viewport(&mut self,viewport:Vec2)->Result<(),&'static str> {
        if !viewport.is_finite() || viewport.x<=0.0 || viewport.y<=0.0 { return Err("viewport dimensions must be positive and finite"); }
        self.viewport=viewport; Ok(())
    }
}
fn rotate(v:Vec2,angle:f32)->Vec2 { let (s,c)=angle.sin_cos(); Vec2::new(v.x*c-v.y*s,v.x*s+v.y*c) }

pub struct CameraEngine;
impl CameraEngine {
    pub fn pan(camera:&mut CameraState,screen_delta:Vec2) { camera.pan_screen(screen_delta); }
    pub fn zoom(camera:&mut CameraState,anchor:Vec2,factor:f32)->Result<(),&'static str> { camera.zoom_at(anchor,factor) }
    pub fn rotate(camera:&mut CameraState,anchor:Vec2,radians:f32)->Result<(),&'static str> { camera.rotate_at(anchor,radians) }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn zoom_keeps_cursor_world_position() {
        let mut c=CameraState::new(Vec2::new(1000.0,800.0)).unwrap();
        let anchor=Vec2::new(250.0,320.0);
        let before=c.screen_to_world(anchor);
        c.zoom_at(anchor,2.0).unwrap();
        let after=c.screen_to_world(anchor);
        assert!(before.distance(after)<0.001);
    }
}
