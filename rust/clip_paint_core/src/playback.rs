//! Deterministic animation playback clock for variable-duration frames.

use crate::animation::AnimationDocument;

#[derive(Clone,Copy,Debug,Default,PartialEq,Eq)]
pub enum PlaybackMode { #[default] Once,Loop,PingPong }

#[derive(Clone,Debug,PartialEq,Eq)]
pub struct PlaybackController {
    pub mode:PlaybackMode,
    pub playing:bool,
    pub playhead_ms:u64,
    pub finished:bool,
    phase_ms:u64,
}
impl Default for PlaybackController {
    fn default()->Self { Self{mode:PlaybackMode::Once,playing:false,playhead_ms:0,finished:false,phase_ms:0} }
}
impl PlaybackController {
    pub fn play(&mut self,document:&AnimationDocument) {
        let duration=document.duration_ms();
        if duration==0 {self.playing=false;self.finished=true;return;}
        if self.mode==PlaybackMode::Once && (self.finished || self.playhead_ms>=duration) {
            self.playhead_ms=0;self.phase_ms=0;
        }
        self.finished=false;self.playing=true;
    }
    pub fn pause(&mut self) { self.playing=false; }
    pub fn stop(&mut self) { self.playing=false;self.finished=false;self.playhead_ms=0;self.phase_ms=0; }
    pub fn seek(&mut self,document:&AnimationDocument,time_ms:u64) {
        self.playhead_ms=time_ms.min(document.duration_ms());
        self.phase_ms=self.playhead_ms;self.finished=false;
    }
    pub fn set_mode(&mut self,mode:PlaybackMode) {
        self.mode=mode;self.phase_ms=self.playhead_ms;self.finished=false;
    }
    /// Advances the clock by wall-clock milliseconds. It never depends on frame rate.
    pub fn advance(&mut self,document:&AnimationDocument,delta_ms:u64)->usize {
        let duration=document.duration_ms();
        if duration==0 {self.playhead_ms=0;self.playing=false;self.finished=true;return 0;}
        if !self.playing {return document.frame_at_time(self.playhead_ms);}
        match self.mode {
            PlaybackMode::Once=>{
                self.playhead_ms=self.playhead_ms.saturating_add(delta_ms).min(duration);
                if self.playhead_ms>=duration {self.playing=false;self.finished=true;self.playhead_ms=duration.saturating_sub(1);}
            }
            PlaybackMode::Loop=>{
                self.playhead_ms=self.playhead_ms.saturating_add(delta_ms)%duration;
                self.phase_ms=self.playhead_ms;
            }
            PlaybackMode::PingPong=>{
                let period=duration.saturating_mul(2).max(1);
                self.phase_ms=self.phase_ms.saturating_add(delta_ms)%period;
                self.playhead_ms=if self.phase_ms<=duration {self.phase_ms} else {period-self.phase_ms};
                if self.playhead_ms>=duration {self.playhead_ms=duration.saturating_sub(1);}
            }
        }
        document.frame_at_time(self.playhead_ms)
    }
    pub fn current_frame(&self,document:&AnimationDocument)->usize {
        if document.frames.is_empty() {0} else {document.frame_at_time(self.playhead_ms)}
    }
}
pub struct PlaybackEngine;
impl PlaybackEngine {
    pub fn play(controller:&mut PlaybackController,document:&AnimationDocument) {controller.play(document);}
    pub fn pause(controller:&mut PlaybackController) {controller.pause();}
    pub fn stop(controller:&mut PlaybackController) {controller.stop();}
    pub fn advance(controller:&mut PlaybackController,document:&AnimationDocument,delta_ms:u64)->usize {
        controller.advance(document,delta_ms)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::animation::AnimationDocument;
    #[test] fn once_stops_and_loop_wraps_with_variable_frame_lengths() {
        let mut d=AnimationDocument::new("Playback",4,4,24).unwrap();
        d.set_frame_duration(0,100).unwrap();d.add_frame().unwrap();d.set_frame_duration(1,250).unwrap();
        let mut p=PlaybackController::default();p.play(&d);
        assert_eq!(p.advance(&d,120),1);
        assert_eq!(p.advance(&d,300),1);
        assert!(p.finished);
        p.set_mode(PlaybackMode::Loop);p.seek(&d,300);p.play(&d);
        assert_eq!(p.advance(&d,100),0);
    }
    #[test] fn ping_pong_reflects_at_the_end() {
        let mut d=AnimationDocument::new("Playback",4,4,24).unwrap();
        d.set_frame_duration(0,100).unwrap();d.add_frame().unwrap();d.set_frame_duration(1,100).unwrap();
        let mut p=PlaybackController::default();p.set_mode(PlaybackMode::PingPong);p.play(&d);
        p.advance(&d,150);assert_eq!(p.playhead_ms,150);
        p.advance(&d,100);assert_eq!(p.playhead_ms,150);
    }
}
