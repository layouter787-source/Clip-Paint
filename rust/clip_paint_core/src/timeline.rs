//! Timeline tracks, clips, snapping and document-time navigation.

use crate::animation::AnimationDocument;
use crate::types::TrackId;
use std::sync::atomic::{AtomicU64,Ordering};
static NEXT_TRACK_ID:AtomicU64=AtomicU64::new(1);
static NEXT_CLIP_ID:AtomicU64=AtomicU64::new(1);

#[derive(Clone,Copy,Debug,PartialEq,Eq)]
pub enum TimelineTrackKind { Drawing,Audio,Video,Group,Animation }
#[derive(Clone,Debug,PartialEq,Eq)]
pub struct TimelineClip { pub id:u64,pub start_ms:u64,pub duration_ms:u64,pub source_in_ms:u64 }
impl TimelineClip { pub fn end_ms(&self)->u64 { self.start_ms.saturating_add(self.duration_ms) } }
#[derive(Clone,Debug,PartialEq,Eq)]
pub struct TimelineTrack { pub id:TrackId,pub name:String,pub kind:TimelineTrackKind,pub clips:Vec<TimelineClip>,pub muted:bool }
#[derive(Clone,Debug,Default,PartialEq,Eq)]
pub struct Timeline { pub tracks:Vec<TimelineTrack>,pub duration_ms:u64,pub playhead_ms:u64 }

impl Timeline {
    pub fn add_track(&mut self,name:impl Into<String>,kind:TimelineTrackKind)->TrackId {
        let id=NEXT_TRACK_ID.fetch_add(1,Ordering::Relaxed);
        self.tracks.push(TimelineTrack{id,name:name.into(),kind,clips:Vec::new(),muted:false}); id
    }
    pub fn add_clip(&mut self,track_id:TrackId,start_ms:u64,duration_ms:u64,source_in_ms:u64)->Result<u64,&'static str> {
        if duration_ms==0 { return Err("clip duration must be positive"); }
        let track=self.tracks.iter_mut().find(|t|t.id==track_id).ok_or("track not found")?;
        let end=start_ms.saturating_add(duration_ms);
        if track.clips.iter().any(|c|start_ms<c.end_ms() && end>c.start_ms) { return Err("clips cannot overlap on the same track"); }
        let id=NEXT_CLIP_ID.fetch_add(1,Ordering::Relaxed);
        track.clips.push(TimelineClip{id,start_ms,duration_ms,source_in_ms});
        track.clips.sort_by_key(|c|c.start_ms);
        self.duration_ms=self.duration_ms.max(end); Ok(id)
    }
    pub fn move_clip(&mut self,track_id:TrackId,clip_id:u64,new_start_ms:u64)->Result<(),&'static str> {
        let track=self.tracks.iter_mut().find(|t|t.id==track_id).ok_or("track not found")?;
        let clip=track.clips.iter().find(|c|c.id==clip_id).cloned().ok_or("clip not found")?;
        let end=new_start_ms.saturating_add(clip.duration_ms);
        if track.clips.iter().any(|c|c.id!=clip_id && new_start_ms<c.end_ms() && end>c.start_ms) { return Err("move would overlap another clip"); }
        let moved=track.clips.iter_mut().find(|c|c.id==clip_id).ok_or("clip not found")?;
        moved.start_ms=new_start_ms;
        track.clips.sort_by_key(|c|c.start_ms);
        self.duration_ms=self.tracks.iter().flat_map(|t|t.clips.iter()).map(|c|c.end_ms()).max().unwrap_or(0);
        Ok(())
    }
    pub fn trim_clip(&mut self,track_id:TrackId,clip_id:u64,new_duration_ms:u64)->Result<(),&'static str> {
        if new_duration_ms==0 { return Err("clip duration must be positive"); }
        let track=self.tracks.iter_mut().find(|t|t.id==track_id).ok_or("track not found")?;
        let start=track.clips.iter().find(|c|c.id==clip_id).ok_or("clip not found")?.start_ms;
        let end=start.saturating_add(new_duration_ms);
        if track.clips.iter().any(|c|c.id!=clip_id && start<c.end_ms() && end>c.start_ms) { return Err("trim would overlap another clip"); }
        track.clips.iter_mut().find(|c|c.id==clip_id).ok_or("clip not found")?.duration_ms=new_duration_ms;
        self.duration_ms=self.tracks.iter().flat_map(|t|t.clips.iter()).map(|c|c.end_ms()).max().unwrap_or(0);
        Ok(())
    }
    pub fn seek(&mut self,time_ms:u64) { self.playhead_ms=time_ms.min(self.duration_ms); }
    pub fn snap_time(time_ms:u64,grid_ms:u64)->u64 {
        if grid_ms==0 { return time_ms; }
        ((time_ms as f64/grid_ms as f64).round() as u64).saturating_mul(grid_ms)
    }
}
pub struct TimelineEngine;
impl TimelineEngine {
    pub fn frame_at(document:&AnimationDocument,time_ms:u64)->usize { document.frame_at_time(time_ms) }
    pub fn frame_start_time(document:&AnimationDocument,index:usize)->Option<u64> {
        if index>=document.frames.len() { return None; }
        Some(document.frames[..index].iter().map(|f|f.duration_ms as u64).sum())
    }
    pub fn seek_frame(document:&AnimationDocument,index:usize)->Option<u64> { Self::frame_start_time(document,index) }
    pub fn insert_blank_frame(document:&mut AnimationDocument,after:usize)->Result<(),&'static str> {
        if after>=document.frames.len() { return Err("frame index out of range"); }
        document.active_frame=after; document.add_frame().map(|_|())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn clip_overlap_is_rejected_and_snap_works() {
        let mut t=Timeline::default();
        let track=t.add_track("Drawings",TimelineTrackKind::Drawing);
        t.add_clip(track,0,100,0).unwrap();
        assert!(t.add_clip(track,50,100,0).is_err());
        assert_eq!(Timeline::snap_time(149,50),150);
    }
}
