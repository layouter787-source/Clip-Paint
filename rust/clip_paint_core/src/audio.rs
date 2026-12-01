//! Audio clip metadata, playback clock mapping and waveform peak cache.
//! Actual audio decoding/output is supplied by an Android platform adapter.
#[derive(Clone,Debug,PartialEq,Eq)]
pub struct AudioClip {pub source:String,pub start_ms:u64,pub source_offset_ms:u64,pub duration_ms:u64,pub gain_milli:u16,pub muted:bool}
impl AudioClip{
 pub fn end_ms(&self)->u64{self.start_ms.saturating_add(self.duration_ms)}
 pub fn source_time_at(&self,timeline_ms:u64)->Option<u64>{if timeline_ms<self.start_ms||timeline_ms>=self.end_ms()||self.muted{return None;}Some(self.source_offset_ms.saturating_add(timeline_ms-self.start_ms))}
}
#[derive(Clone,Debug,Default,PartialEq,Eq)]
pub struct Waveform{pub samples_per_second:u32,pub peaks:Vec<u8>}
impl Waveform{
 pub fn from_pcm_mono(samples:&[i16],sample_rate:u32,buckets_per_second:u32)->Result<Self,&'static str>{
  if sample_rate==0||buckets_per_second==0||buckets_per_second>sample_rate{return Err("invalid waveform sampling rate");}
  let bucket=(sample_rate as usize/buckets_per_second as usize).max(1);
  let mut peaks=Vec::new();for chunk in samples.chunks(bucket){let peak=chunk.iter().map(|v|v.unsigned_abs()).max().unwrap_or(0);peaks.push((peak.min(32767) as u32*255/32767) as u8);}
  Ok(Self{samples_per_second:buckets_per_second,peaks})
 }
 pub fn duration_ms(&self)->u64{if self.samples_per_second==0{0}else{self.peaks.len() as u64*1000/self.samples_per_second as u64}}
}
#[cfg(test)]mod tests{use super::*;#[test]fn audio_clip_maps_timeline_to_source(){let c=AudioClip{source:"voice.wav".into(),start_ms:500,duration_ms:1000,source_offset_ms:250,gain_milli:1000,muted:false};assert_eq!(c.source_time_at(700),Some(450));}}
