//! Typed keyframe tracks with interpolation and easing.

use crate::types::{KeyframeId,Rgba8,Transform2D,Vec2};
use std::sync::atomic::{AtomicU64,Ordering};
static NEXT_KEYFRAME_ID:AtomicU64=AtomicU64::new(1);
fn new_id()->KeyframeId { NEXT_KEYFRAME_ID.fetch_add(1,Ordering::Relaxed) }

#[derive(Clone,Copy,Debug,PartialEq)]
pub enum KeyframeValue { Number(f32), Vector2(Vec2), Transform(Transform2D), Color(Rgba8), Bool(bool) }
impl KeyframeValue {
    pub fn interpolate(self,other:Self,t:f32)->Option<Self> {
        let t=t.clamp(0.0,1.0);
        match (self,other) {
            (Self::Number(a),Self::Number(b))=>Some(Self::Number(a+(b-a)*t)),
            (Self::Vector2(a),Self::Vector2(b))=>Some(Self::Vector2(a.lerp(b,t))),
            (Self::Transform(a),Self::Transform(b))=>Some(Self::Transform(a.lerp(b,t))),
            (Self::Color(a),Self::Color(b))=>Some(Self::Color(Rgba8(
                lerp_u8(a.0,b.0,t),lerp_u8(a.1,b.1,t),lerp_u8(a.2,b.2,t),lerp_u8(a.3,b.3,t)))),
            (Self::Bool(a),Self::Bool(b))=>Some(Self::Bool(if t<1.0 {a} else {b})),
            _=>None
        }
    }
}
fn lerp_u8(a:u8,b:u8,t:f32)->u8 { (a as f32+(b as f32-a as f32)*t).round().clamp(0.0,255.0) as u8 }

#[derive(Clone,Copy,Debug,PartialEq)]
pub enum Easing { Linear, Hold, EaseIn, EaseOut, EaseInOut, CubicBezier{ x1:f32,y1:f32,x2:f32,y2:f32 } }
impl Easing {
    pub fn apply(self,t:f32)->f32 {
        let t=t.clamp(0.0,1.0);
        match self {
            Self::Linear=>t, Self::Hold=>0.0, Self::EaseIn=>t*t,
            Self::EaseOut=>1.0-(1.0-t)*(1.0-t),
            Self::EaseInOut=>if t<0.5 {2.0*t*t} else {1.0-(-2.0*t+2.0).powi(2)/2.0},
            Self::CubicBezier{x1,y1,x2,y2}=>{
                let (x1,y1,x2,y2)=(x1.clamp(0.0,1.0),y1.clamp(-2.0,2.0),x2.clamp(0.0,1.0),y2.clamp(-2.0,2.0));
                let bez=|u:f32,p1:f32,p2:f32| 3.0*(1.0-u).powi(2)*u*p1+3.0*(1.0-u)*u*u*p2+u.powi(3);
                let mut lo=0.0; let mut hi=1.0; let mut u=t;
                for _ in 0..16 { let x=bez(u,x1,x2); if (x-t).abs()<0.0001 {break;} if x<t {lo=u;} else {hi=u;} u=(lo+hi)*0.5; }
                bez(u,y1,y2).clamp(-2.0,2.0)
            }
        }
    }
}
#[derive(Clone,Copy,Debug,PartialEq)]
pub struct Keyframe { pub id:KeyframeId,pub time_ms:u64,pub value:KeyframeValue,pub easing:Easing }
impl Keyframe {
    pub fn new(time_ms:u64,value:KeyframeValue,easing:Easing)->Self { Self{id:new_id(),time_ms,value,easing} }
}
#[derive(Clone,Debug,PartialEq)]
pub struct KeyframeTrack { pub property:String,pub keyframes:Vec<Keyframe> }
impl KeyframeTrack {
    pub fn new(property:impl Into<String>)->Self { Self{property:property.into(),keyframes:Vec::new()} }
    /// Insert keeps the track sorted and replaces any keyframe at the same timestamp.
    pub fn insert(&mut self,keyframe:Keyframe) {
        match self.keyframes.binary_search_by_key(&keyframe.time_ms,|k|k.time_ms) {
            Ok(i)=>self.keyframes[i]=keyframe, Err(i)=>self.keyframes.insert(i,keyframe)
        }
    }
    pub fn remove_at(&mut self,time_ms:u64)->bool {
        if let Ok(i)=self.keyframes.binary_search_by_key(&time_ms,|k|k.time_ms) { self.keyframes.remove(i); true } else { false }
    }
    pub fn evaluate(&self,time_ms:u64)->Option<KeyframeValue> {
        if self.keyframes.is_empty() { return None; }
        if time_ms<=self.keyframes[0].time_ms { return Some(self.keyframes[0].value); }
        let last=self.keyframes.last()?;
        if time_ms>=last.time_ms { return Some(last.value); }
        let i=self.keyframes.partition_point(|k|k.time_ms<=time_ms);
        let a=self.keyframes[i-1]; let b=self.keyframes[i];
        if a.time_ms==b.time_ms { return Some(b.value); }
        let t=(time_ms-a.time_ms) as f32/(b.time_ms-a.time_ms) as f32;
        a.value.interpolate(b.value,a.easing.apply(t))
    }
}
pub struct KeyframeEngine;
impl KeyframeEngine {
    pub fn create_track(property:impl Into<String>)->KeyframeTrack { KeyframeTrack::new(property) }
    pub fn set(track:&mut KeyframeTrack,time_ms:u64,value:KeyframeValue,easing:Easing) {
        track.insert(Keyframe::new(time_ms,value,easing));
    }
    pub fn sample(track:&KeyframeTrack,time_ms:u64)->Option<KeyframeValue> { track.evaluate(time_ms) }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn numeric_track_interpolates_and_stays_sorted() {
        let mut t=KeyframeTrack::new("opacity");
        KeyframeEngine::set(&mut t,100,KeyframeValue::Number(1.0),Easing::Linear);
        KeyframeEngine::set(&mut t,0,KeyframeValue::Number(0.0),Easing::Linear);
        assert_eq!(t.evaluate(50),Some(KeyframeValue::Number(0.5)));
        assert_eq!(t.keyframes[0].time_ms,0);
    }
    #[test] fn mismatched_types_do_not_interpolate() {
        let mut t=KeyframeTrack::new("value");
        KeyframeEngine::set(&mut t,0,KeyframeValue::Bool(false),Easing::Linear);
        KeyframeEngine::set(&mut t,100,KeyframeValue::Number(1.0),Easing::Linear);
        assert_eq!(t.evaluate(50),None);
    }
}
