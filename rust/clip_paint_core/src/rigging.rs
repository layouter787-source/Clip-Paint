//! 2D bone hierarchy and weighted point deformation.

use crate::types::{Affine2,BoneId,Transform2D,Vec2};
use std::collections::{HashMap,HashSet};
use std::sync::atomic::{AtomicU64,Ordering};
static NEXT_BONE_ID:AtomicU64=AtomicU64::new(1);

#[derive(Clone,Debug,PartialEq)]
pub struct Bone { pub id:BoneId,pub name:String,pub parent:Option<BoneId>,pub rest:Transform2D,pub pose:Transform2D }
#[derive(Clone,Debug,PartialEq)]
pub struct VertexWeights { pub influences:Vec<(BoneId,f32)> }
impl VertexWeights {
    pub fn normalized(mut influences:Vec<(BoneId,f32)>)->Result<Self,&'static str> {
        influences.retain(|(_,w)|w.is_finite() && *w>0.0);
        let sum:f32=influences.iter().map(|(_,w)|*w).sum();
        if sum<=0.0 { return Err("vertex needs at least one positive bone weight"); }
        for (_,w) in &mut influences { *w/=sum; }
        Ok(Self{influences})
    }
}
#[derive(Clone,Debug,Default,PartialEq)]
pub struct Skeleton { pub bones:Vec<Bone> }
impl Skeleton {
    pub fn add_bone(&mut self,name:impl Into<String>,parent:Option<BoneId>,rest:Transform2D)->Result<BoneId,&'static str> {
        if let Some(p)=parent { if !self.bones.iter().any(|b|b.id==p) { return Err("parent bone does not exist"); } }
        let id=NEXT_BONE_ID.fetch_add(1,Ordering::Relaxed);
        self.bones.push(Bone{id,name:name.into(),parent,rest,pose:Transform2D::IDENTITY}); Ok(id)
    }
    pub fn set_pose(&mut self,id:BoneId,pose:Transform2D)->Result<(),&'static str> {
        let bone=self.bones.iter_mut().find(|b|b.id==id).ok_or("bone not found")?;
        bone.pose=pose; Ok(())
    }
    pub fn remove_bone(&mut self,id:BoneId)->Result<(),&'static str> {
        if self.bones.iter().any(|b|b.parent==Some(id)) { return Err("cannot remove a bone that still has children"); }
        let i=self.bones.iter().position(|b|b.id==id).ok_or("bone not found")?;
        self.bones.remove(i); Ok(())
    }
    pub fn world_matrices(&self)->Result<(HashMap<BoneId,Affine2>,HashMap<BoneId,Affine2>),&'static str> {
        let mut rest=HashMap::new(); let mut posed=HashMap::new(); let mut visiting=HashSet::new();
        for bone in &self.bones {
            self.resolve(bone.id,false,&mut rest,&mut visiting)?;
            self.resolve(bone.id,true,&mut posed,&mut HashSet::new())?;
        }
        Ok((rest,posed))
    }
    fn resolve(&self,id:BoneId,with_pose:bool,cache:&mut HashMap<BoneId,Affine2>,visiting:&mut HashSet<BoneId>)->Result<Affine2,&'static str> {
        if let Some(m)=cache.get(&id) { return Ok(*m); }
        if !visiting.insert(id) { return Err("bone hierarchy contains a cycle"); }
        let bone=self.bones.iter().find(|b|b.id==id).ok_or("bone parent reference is missing")?;
        let local=if with_pose {bone.rest.to_affine().compose(bone.pose.to_affine())} else {bone.rest.to_affine()};
        let world=if let Some(parent)=bone.parent {
            self.resolve(parent,with_pose,cache,visiting)?.compose(local)
        } else { local };
        visiting.remove(&id); cache.insert(id,world); Ok(world)
    }
    pub fn skin_point(&self,point:Vec2,weights:&VertexWeights)->Result<Vec2,&'static str> {
        let (rest,posed)=self.world_matrices()?;
        let mut result=Vec2::ZERO; let mut total=0.0;
        for (id,weight) in &weights.influences {
            if !weight.is_finite() || *weight<0.0 { return Err("invalid vertex weight"); }
            let r=*rest.get(id).ok_or("weight references a missing bone")?;
            let p=*posed.get(id).ok_or("weight references a missing bone")?;
            let inverse=r.inverse().ok_or("bone rest transform is singular")?;
            let deformed=p.compose(inverse).transform_point(point);
            result=result+deformed * *weight; total+=*weight;
        }
        if total<=0.0 { return Err("vertex has no usable influences"); }
        Ok(result/total)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn weighted_rig_deforms_a_point() {
        let mut s=Skeleton::default();
        let b=s.add_bone("root",None,Transform2D::IDENTITY).unwrap();
        let mut pose=Transform2D::IDENTITY; pose.position=Vec2::new(10.0,0.0); s.set_pose(b,pose).unwrap();
        let w=VertexWeights::normalized(vec![(b,1.0)]).unwrap();
        assert!(s.skin_point(Vec2::new(2.0,3.0),&w).unwrap().distance(Vec2::new(12.0,3.0))<0.001);
    }
}
