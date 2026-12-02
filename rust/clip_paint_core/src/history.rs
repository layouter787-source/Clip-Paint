//! Snapshot undo/redo history. Snapshot granularity is intentionally explicit.

#[derive(Clone,Debug)]
pub struct UndoRedo<T:Clone> { past:Vec<T>,future:Vec<T>,capacity:usize }
impl<T:Clone> UndoRedo<T> {
    pub fn new(capacity:usize)->Self { Self{past:Vec::new(),future:Vec::new(),capacity:capacity.max(1)} }
    pub fn record_before_change(&mut self,current:&T) {
        self.past.push(current.clone());
        if self.past.len()>self.capacity { self.past.remove(0); }
        self.future.clear();
    }
    pub fn undo(&mut self,current:&mut T)->bool {
        if let Some(previous)=self.past.pop() {
            self.future.push(current.clone()); *current=previous; true
        } else { false }
    }
    pub fn redo(&mut self,current:&mut T)->bool {
        if let Some(next)=self.future.pop() {
            self.past.push(current.clone()); *current=next; true
        } else { false }
    }
    pub fn clear(&mut self) { self.past.clear(); self.future.clear(); }
    pub fn can_undo(&self)->bool { !self.past.is_empty() }
    pub fn can_redo(&self)->bool { !self.future.is_empty() }
}
impl<T:Clone> Default for UndoRedo<T> { fn default()->Self { Self::new(100) } }

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn snapshot_undo_redo() {
        let mut state=1u32; let mut h=UndoRedo::new(10);
        h.record_before_change(&state); state=2;
        assert!(h.undo(&mut state)); assert_eq!(state,1);
        assert!(h.redo(&mut state)); assert_eq!(state,2);
    }
}
