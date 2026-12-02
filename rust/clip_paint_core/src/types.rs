//! Shared math, identifiers and color types used by every engine module.

pub type LayerId = u64;
pub type FrameId = u64;
pub type TrackId = u64;
pub type BoneId = u64;
pub type ObjectId = u64;
pub type KeyframeId = u64;

#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Vec2 { pub x: f32, pub y: f32 }

impl Vec2 {
    pub const ZERO: Self = Self { x: 0.0, y: 0.0 };
    pub const ONE: Self = Self { x: 1.0, y: 1.0 };
    pub const fn new(x: f32, y: f32) -> Self { Self { x, y } }
    pub fn length(self) -> f32 { (self.x*self.x + self.y*self.y).sqrt() }
    pub fn distance(self, other: Self) -> f32 { (self-other).length() }
    pub fn lerp(self, other: Self, t: f32) -> Self { self + (other-self)*t.clamp(0.0,1.0) }
    pub fn is_finite(self) -> bool { self.x.is_finite() && self.y.is_finite() }
}

impl std::ops::Add for Vec2 {
    type Output=Self;
    fn add(self, rhs:Self)->Self { Self::new(self.x+rhs.x,self.y+rhs.y) }
}
impl std::ops::Sub for Vec2 {
    type Output=Self;
    fn sub(self, rhs:Self)->Self { Self::new(self.x-rhs.x,self.y-rhs.y) }
}
impl std::ops::Mul<f32> for Vec2 {
    type Output=Self;
    fn mul(self, rhs:f32)->Self { Self::new(self.x*rhs,self.y*rhs) }
}
impl std::ops::Div<f32> for Vec2 {
    type Output=Self;
    fn div(self, rhs:f32)->Self { Self::new(self.x/rhs,self.y/rhs) }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Rgba8(pub u8, pub u8, pub u8, pub u8);

impl Rgba8 {
    pub const TRANSPARENT: Self = Self(0,0,0,0);
    pub const BLACK: Self = Self(0,0,0,255);
    pub const WHITE: Self = Self(255,255,255,255);
    pub const fn new(r:u8,g:u8,b:u8,a:u8)->Self { Self(r,g,b,a) }
    pub fn with_alpha(self, alpha:u8)->Self { Self(self.0,self.1,self.2,alpha) }
    pub fn channels(self)->[u8;4] { [self.0,self.1,self.2,self.3] }
}

#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Rect { pub min: Vec2, pub max: Vec2 }

impl Rect {
    pub fn from_xywh(x:f32,y:f32,width:f32,height:f32)->Self {
        let a=Vec2::new(x,y); let b=Vec2::new(x+width,y+height);
        Self { min:Vec2::new(a.x.min(b.x),a.y.min(b.y)), max:Vec2::new(a.x.max(b.x),a.y.max(b.y)) }
    }
    pub fn width(self)->f32 { self.max.x-self.min.x }
    pub fn height(self)->f32 { self.max.y-self.min.y }
    pub fn contains(self,p:Vec2)->bool { p.x>=self.min.x && p.y>=self.min.y && p.x<=self.max.x && p.y<=self.max.y }
    pub fn union(self,other:Self)->Self {
        Self { min:Vec2::new(self.min.x.min(other.min.x),self.min.y.min(other.min.y)),
               max:Vec2::new(self.max.x.max(other.max.x),self.max.y.max(other.max.y)) }
    }
}

/// 2D affine matrix: [a c tx; b d ty; 0 0 1].
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Affine2 { pub a:f32,pub b:f32,pub c:f32,pub d:f32,pub tx:f32,pub ty:f32 }

impl Default for Affine2 { fn default()->Self { Self::IDENTITY } }
impl Affine2 {
    pub const IDENTITY:Self=Self{a:1.0,b:0.0,c:0.0,d:1.0,tx:0.0,ty:0.0};
    pub fn transform_point(self,p:Vec2)->Vec2 { Vec2::new(self.a*p.x+self.c*p.y+self.tx,self.b*p.x+self.d*p.y+self.ty) }
    /// Returns self followed by local: parent * local.
    pub fn compose(self,local:Self)->Self {
        Self {
            a:self.a*local.a+self.c*local.b, b:self.b*local.a+self.d*local.b,
            c:self.a*local.c+self.c*local.d, d:self.b*local.c+self.d*local.d,
            tx:self.a*local.tx+self.c*local.ty+self.tx, ty:self.b*local.tx+self.d*local.ty+self.ty
        }
    }
    pub fn inverse(self)->Option<Self> {
        let det=self.a*self.d-self.b*self.c;
        if !det.is_finite() || det.abs()<1e-8 { return None; }
        let inv=1.0/det;
        let a=self.d*inv; let b=-self.b*inv; let c=-self.c*inv; let d=self.a*inv;
        Some(Self{a,b,c,d,tx:-(a*self.tx+c*self.ty),ty:-(b*self.tx+d*self.ty)})
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Transform2D {
    pub position:Vec2,
    pub scale:Vec2,
    pub rotation:f32,
    pub pivot:Vec2
}
impl Default for Transform2D { fn default()->Self { Self::IDENTITY } }
impl Transform2D {
    pub const IDENTITY:Self=Self{position:Vec2::ZERO,scale:Vec2::ONE,rotation:0.0,pivot:Vec2::ZERO};
    pub fn to_affine(self)->Affine2 {
        let (s,c)=self.rotation.sin_cos();
        let a=c*self.scale.x; let b=s*self.scale.x; let cc=-s*self.scale.y; let d=c*self.scale.y;
        let tx=self.position.x+self.pivot.x-a*self.pivot.x-cc*self.pivot.y;
        let ty=self.position.y+self.pivot.y-b*self.pivot.x-d*self.pivot.y;
        Affine2{a,b,c:cc,d,tx,ty}
    }
    pub fn transform_point(self,p:Vec2)->Vec2 { self.to_affine().transform_point(p) }
    pub fn inverse_point(self,p:Vec2)->Option<Vec2> { self.to_affine().inverse().map(|m|m.transform_point(p)) }
    pub fn lerp(self,other:Self,t:f32)->Self {
        let t=t.clamp(0.0,1.0);
        let mut delta=(other.rotation-self.rotation)%(std::f32::consts::PI*2.0);
        if delta>std::f32::consts::PI { delta-=std::f32::consts::PI*2.0; }
        if delta< -std::f32::consts::PI { delta+=std::f32::consts::PI*2.0; }
        Self{position:self.position.lerp(other.position,t),scale:self.scale.lerp(other.scale,t),
             rotation:self.rotation+delta*t,pivot:self.pivot.lerp(other.pivot,t)}
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum BlendMode { #[default] Normal, Multiply, Screen, Add, Erase }
