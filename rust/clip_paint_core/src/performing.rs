//! Motion performance capture: record live object/camera transforms and bake them to tracks.

use crate::keyframe::{Easing,KeyframeEngine,KeyframeTrack};
use crate::types::{ObjectId,Transform2D,Vec2};

#[derive(Clone,Copy,Debug,PartialEq,Eq,Hash)]
pub enum PerformanceTarget { Object(ObjectId), Camera }
#[derive(Clone,Copy,Debug,PartialEq)]
pub struct PerformanceSample { pub time_ms:u64,pub target:PerformanceTarget,pub transform:Transform2D }
#[derive(Clone,Debug,Default,PartialEq)]
pub struct PerformanceTake { pub samples:Vec<PerformanceSample> }
impl PerformanceTake {
    pub fn duration_ms(&self)->u64 { self.samples.iter().map(|s|s.time_ms).max().unwrap_or(0) }
    pub fn bake_transform(&self,target:PerformanceTarget)->Result<BakedTransformTracks,&'static str> {
        let samples=self.samples.iter().filter(|s|s.target==target).collect::<Vec<_>>();
        if samples.is_empty() { return Err("take contains no samples for this target"); }
        let mut position=KeyframeTrack::new("position");
        let mut rotation=KeyframeTrack::new("rotation");
        let mut scale=KeyframeTrack::new("scale");
        for sample in samples {
            KeyframeEngine::set(&mut position,sample.time_ms,crate::keyframe::KeyframeValue::Vector2(sample.transform.position),Easing::Linear);
            KeyframeEngine::set(&mut rotation,sample.time_ms,crate::keyframe::KeyframeValue::Number(sample.transform.rotation),Easing::Linear);
            KeyframeEngine::set(&mut scale,sample.time_ms,crate::keyframe::KeyframeValue::Vector2(sample.transform.scale),Easing::Linear);
        }
        Ok(BakedTransformTracks{position,rotation,scale})
    }
}
#[derive(Clone,Debug,PartialEq)]
pub struct BakedTransformTracks { pub position:KeyframeTrack,pub rotation:KeyframeTrack,pub scale:KeyframeTrack }

#[derive(Clone,Debug,Default)]
pub struct PerformanceRecorder { pub recording:bool,pub samples:Vec<PerformanceSample>,last_time:Option<u64> }
impl PerformanceRecorder {
    pub fn start(&mut self) { self.samples.clear(); self.last_time=None; self.recording=true; }
    pub fn record(&mut self,time_ms:u64,target:PerformanceTarget,transform:Transform2D)->Result<(),&'static str> {
        if !self.recording { return Err("performance recorder is not active"); }
        if self.last_time.is_some_and(|t|time_ms<t) { return Err("performance timestamps must be monotonic"); }
        if !transform.position.is_finite() || !transform.scale.is_finite() || !transform.rotation.is_finite() || !transform.pivot.is_finite() {
            return Err("performance sample contains non-finite transform data");
        }
        self.samples.push(PerformanceSample{time_ms,target,transform}); self.last_time=Some(time_ms); Ok(())
    }
    pub fn stop(&mut self)->PerformanceTake {
        self.recording=false; self.last_time=None; PerformanceTake{samples:std::mem::take(&mut self.samples)}
    }
}
pub struct PerformingEngine;
impl PerformingEngine {
    pub fn record_object(recorder:&mut PerformanceRecorder,time_ms:u64,id:ObjectId,transform:Transform2D)->Result<(),&'static str> {
        recorder.record(time_ms,PerformanceTarget::Object(id),transform)
    }
    pub fn record_camera(recorder:&mut PerformanceRecorder,time_ms:u64,position:Vec2,zoom:f32,rotation:f32)->Result<(),&'static str> {
        let transform=Transform2D{position,scale:Vec2::new(zoom,zoom),rotation,pivot:Vec2::ZERO};
        recorder.record(time_ms,PerformanceTarget::Camera,transform)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn records_and_bakes_motion() {
        let mut r=PerformanceRecorder::default(); r.start();
        r.record(0,PerformanceTarget::Object(4),Transform2D::IDENTITY).unwrap();
        let mut end=Transform2D::IDENTITY; end.position=Vec2::new(20.0,5.0);
        r.record(100,PerformanceTarget::Object(4),end).unwrap();
        let take=r.stop(); let tracks=take.bake_transform(PerformanceTarget::Object(4)).unwrap();
        assert_eq!(tracks.position.evaluate(100),Some(crate::keyframe::KeyframeValue::Vector2(Vec2::new(20.0,5.0))));
    }
}
