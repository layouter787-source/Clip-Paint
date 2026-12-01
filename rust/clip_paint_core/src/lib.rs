//! Clip Paint's Rust-first drawing and animation core.
//! This crate is platform-independent so it can be tested on desktop and reused on Android.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Rgba8(pub u8, pub u8, pub u8, pub u8);

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Raster {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<Rgba8>,
}

impl Raster {
    pub fn new(width: u32, height: u32, clear: Rgba8) -> Result<Self, &'static str> {
        let count = (width as usize).checked_mul(height as usize).ok_or("canvas dimensions overflow")?;
        if width == 0 || height == 0 || count > 64_000_000 {
            return Err("invalid or excessively large canvas");
        }
        Ok(Self { width, height, pixels: vec![clear; count] })
    }

    pub fn pixel(&self, x: u32, y: u32) -> Option<Rgba8> {
        if x >= self.width || y >= self.height { return None; }
        self.pixels.get((y * self.width + x) as usize).copied()
    }

    /// Paints a solid, circular brush stamp with source-over alpha blending.
    pub fn stamp(&mut self, cx: f32, cy: f32, radius: f32, color: Rgba8) {
        if !cx.is_finite() || !cy.is_finite() || !radius.is_finite() || radius <= 0.0 { return; }
        let r = radius.min(self.width.max(self.height) as f32);
        let left = (cx - r).floor().max(0.0) as u32;
        let top = (cy - r).floor().max(0.0) as u32;
        let right = (cx + r).ceil().min(self.width as f32) as u32;
        let bottom = (cy + r).ceil().min(self.height as f32) as u32;
        let rr = r * r;
        for y in top..bottom {
            for x in left..right {
                let dx = x as f32 + 0.5 - cx;
                let dy = y as f32 + 0.5 - cy;
                if dx * dx + dy * dy <= rr {
                    let i = (y * self.width + x) as usize;
                    self.pixels[i] = blend(self.pixels[i], color);
                }
            }
        }
    }

    /// Draws a continuous brush path by interpolating stamps between points.
    pub fn stroke(&mut self, points: &[(f32, f32)], radius: f32, color: Rgba8) {
        if points.is_empty() { return; }
        self.stamp(points[0].0, points[0].1, radius, color);
        for pair in points.windows(2) {
            let (x0, y0) = pair[0];
            let (x1, y1) = pair[1];
            let distance = ((x1-x0).powi(2) + (y1-y0).powi(2)).sqrt();
            let step = (radius.max(0.5) * 0.35).max(0.5);
            let count = (distance / step).ceil().max(1.0) as usize;
            for n in 1..=count {
                let t = n as f32 / count as f32;
                self.stamp(x0 + (x1-x0)*t, y0 + (y1-y0)*t, radius, color);
            }
        }
    }
}

fn blend(dst: Rgba8, src: Rgba8) -> Rgba8 {
    let sa = src.3 as f32 / 255.0;
    let da = dst.3 as f32 / 255.0;
    let oa = sa + da * (1.0 - sa);
    if oa <= 0.0 { return Rgba8(0, 0, 0, 0); }
    let channel = |s: u8, d: u8| (((s as f32 * sa + d as f32 * da * (1.0-sa)) / oa).round()).clamp(0.0,255.0) as u8;
    Rgba8(channel(src.0,dst.0), channel(src.1,dst.1), channel(src.2,dst.2), (oa*255.0).round() as u8)
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Layer {
    pub name: String,
    pub visible: bool,
    pub opacity: u8,
    pub cel: Raster,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Frame {
    pub duration_ms: u16,
    pub layers: Vec<Layer>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AnimationDocument {
    pub name: String,
    pub width: u32,
    pub height: u32,
    pub fps: u16,
    pub frames: Vec<Frame>,
    pub active_frame: usize,
    pub active_layer: usize,
}

impl AnimationDocument {
    pub fn new(name: impl Into<String>, width: u32, height: u32, fps: u16) -> Result<Self, &'static str> {
        if fps == 0 || fps > 120 { return Err("FPS must be between 1 and 120"); }
        let cel = Raster::new(width, height, Rgba8(0,0,0,0))?;
        Ok(Self {
            name: name.into(), width, height, fps,
            frames: vec![Frame { duration_ms: (1000 / fps).max(1), layers: vec![Layer {
                name: "Layer 1".into(), visible: true, opacity: 255, cel
            }]}],
            active_frame: 0, active_layer: 0,
        })
    }

    pub fn add_frame(&mut self) -> Result<(), &'static str> {
        let previous = self.frames.get(self.active_frame).ok_or("active frame out of range")?;
        let frame = Frame {
            duration_ms: previous.duration_ms,
            layers: previous.layers.iter().map(|layer| Layer {
                name: layer.name.clone(), visible: layer.visible, opacity: layer.opacity,
                cel: Raster::new(self.width, self.height, Rgba8(0,0,0,0)).expect("validated document dimensions"),
            }).collect(),
        };
        self.frames.insert(self.active_frame + 1, frame);
        self.active_frame += 1;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn raster_bounds_and_paint() {
        let mut r = Raster::new(16,16,Rgba8(0,0,0,0)).unwrap();
        r.stamp(8.0,8.0,2.0,Rgba8(255,0,0,255));
        assert_eq!(r.pixel(8,8),Some(Rgba8(255,0,0,255)));
        assert_eq!(r.pixel(0,0),Some(Rgba8(0,0,0,0)));
        assert_eq!(r.pixel(16,16),None);
    }
    #[test] fn path_interpolates() {
        let mut r = Raster::new(32,8,Rgba8(0,0,0,0)).unwrap();
        r.stroke(&[(2.0,4.0),(29.0,4.0)],1.5,Rgba8(0,0,0,255));
        assert_ne!(r.pixel(15,4),Some(Rgba8(0,0,0,0)));
    }
    #[test] fn animation_adds_blank_cel_frame() {
        let mut d = AnimationDocument::new("Test",8,8,12).unwrap();
        d.add_frame().unwrap();
        assert_eq!(d.frames.len(),2);
        assert_eq!(d.active_frame,1);
        assert_eq!(d.frames[1].layers[0].cel.pixel(2,2),Some(Rgba8(0,0,0,0)));
    }
}
