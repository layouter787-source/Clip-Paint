#include "MeshRig.h"
#include "../animation/StudioHistory.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <unordered_map>
#include <cstdio>
#include <cstdint>
#include <string>
#include <sys/stat.h>

namespace ClipPaint {
namespace {
float cross(const Vec2& a,const Vec2& b,const Vec2& c) {
    return (b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x);
}
float dist2(const Vec2& a,const Vec2& b) {
    const float x=a.x-b.x,y=a.y-b.y; return x*x+y*y;
}
bool inCircle(const Vec2& a,const Vec2& b,const Vec2& c,const Vec2& p) {
    const double d=2.0*(a.x*(b.y-c.y)+b.x*(c.y-a.y)+c.x*(a.y-b.y));
    if(std::fabs(d)<1e-9) return false;
    const double aa=a.x*a.x+a.y*a.y, bb=b.x*b.x+b.y*b.y, cc=c.x*c.x+c.y*c.y;
    const double ux=(aa*(b.y-c.y)+bb*(c.y-a.y)+cc*(a.y-b.y))/d;
    const double uy=(aa*(c.x-b.x)+bb*(a.x-c.x)+cc*(b.x-a.x))/d;
    const double r=(ux-a.x)*(ux-a.x)+(uy-a.y)*(uy-a.y);
    const double q=(ux-p.x)*(ux-p.x)+(uy-p.y)*(uy-p.y);
    return q<=r+std::max(1e-5,r*1e-7);
}
}
MeshRigEngine& MeshRigEngine::get(){ static MeshRigEngine e; return e; }
void MeshRigEngine::clear(){
    rest_.clear(); posed_.clear(); triangles_.clear();
    resetHistory();
}

void MeshRigEngine::resetHistory() {
    undo_.clear(); redo_.clear();
    transactionActive_ = false; transactionChanged_ = false;
    transactionBefore_ = {};
    StudioHistory::get().clearMeshActions();
}

bool MeshRigEngine::differs(const MeshSnapshot& a, const MeshSnapshot& b) const {
    if (a.rest.size() != b.rest.size() || a.posed.size() != b.posed.size() ||
        a.triangles != b.triangles) return true;
    for (size_t i = 0; i < a.rest.size(); ++i) {
        if (a.rest[i].x != b.rest[i].x || a.rest[i].y != b.rest[i].y ||
            a.posed[i].x != b.posed[i].x || a.posed[i].y != b.posed[i].y) return true;
    }
    return false;
}

void MeshRigEngine::storeUndoSnapshot(const MeshSnapshot& snapshot) {
    undo_.push_back(snapshot);
    redo_.clear();
    StudioHistory::get().recordMeshAction();
    trimHistory();
}

void MeshRigEngine::recordBeforeMutation() {
    if (transactionActive_) {
        transactionChanged_ = true;
        return;
    }
    storeUndoSnapshot(snapshot());
}

void MeshRigEngine::trimHistory() {
    while (undo_.size() > 64) {
        undo_.erase(undo_.begin());
        StudioHistory::get().forgetOldestMeshUndoAction();
    }
    while (redo_.size() > 64) {
        redo_.erase(redo_.begin());
        StudioHistory::get().forgetOldestMeshRedoAction();
    }
}

void MeshRigEngine::beginEdit() {
    if (transactionActive_) return;
    transactionBefore_ = snapshot();
    transactionActive_ = true;
    transactionChanged_ = false;
}

bool MeshRigEngine::commitEdit() {
    if (!transactionActive_) return false;
    const MeshSnapshot before = transactionBefore_;
    transactionActive_ = false;
    transactionChanged_ = false;
    transactionBefore_ = {};
    if (!differs(before, snapshot())) return false;
    storeUndoSnapshot(before);
    return true;
}

void MeshRigEngine::cancelEdit() {
    if (!transactionActive_) return;
    rest_ = transactionBefore_.rest;
    posed_ = transactionBefore_.posed;
    triangles_ = transactionBefore_.triangles;
    transactionActive_ = false;
    transactionChanged_ = false;
    transactionBefore_ = {};
}

bool MeshRigEngine::clearUndoable() {
    if (rest_.empty() && posed_.empty() && triangles_.empty()) return false;
    recordBeforeMutation();
    rest_.clear(); posed_.clear(); triangles_.clear();
    return true;
}

bool MeshRigEngine::bindToCurrentPose() {
    if (posed_.empty()) return false;
    bool changed = false;
    for (size_t i = 0; i < posed_.size(); ++i) {
        if (rest_[i].x != posed_[i].x || rest_[i].y != posed_[i].y) { changed = true; break; }
    }
    if (!changed) return false;
    recordBeforeMutation();
    rest_ = posed_;
    return true;
}

bool MeshRigEngine::undo() {
    cancelEdit();
    if (undo_.empty()) return false;
    redo_.push_back(snapshot());
    const MeshSnapshot prior = std::move(undo_.back());
    undo_.pop_back();
    rest_ = prior.rest; posed_ = prior.posed; triangles_ = prior.triangles;
    StudioHistory::get().completeMeshUndo();
    trimHistory();
    return true;
}

bool MeshRigEngine::redo() {
    cancelEdit();
    if (redo_.empty()) return false;
    undo_.push_back(snapshot());
    const MeshSnapshot next = std::move(redo_.back());
    redo_.pop_back();
    rest_ = next.rest; posed_ = next.posed; triangles_ = next.triangles;
    StudioHistory::get().completeMeshRedo();
    trimHistory();
    return true;
}
bool MeshRigEngine::generateGrid(float l,float t,float r,float b,float spacing){
    if(!(r>l&&b>t)) return false;
    recordBeforeMutation();
    rest_.clear(); posed_.clear(); triangles_.clear();
    float step=std::max(24.0f,spacing);
    int cols=1,rows=1;
    do {
        cols=std::max(1,(int)std::ceil((r-l)/step));
        rows=std::max(1,(int)std::ceil((b-t)/step));
        if((long long)(cols+1)*(rows+1)<=600) break;
        step*=1.25f;
    } while(step<1e7f);
    const int stride=cols+1;
    for(int y=0;y<=rows;++y) for(int x=0;x<=cols;++x){
        Vec2 p(l+(r-l)*x/cols,t+(b-t)*y/rows); rest_.push_back(p); posed_.push_back(p);
    }
    for(int y=0;y<rows;++y) for(int x=0;x<cols;++x){
        const int a=y*stride+x,b0=a+1,c=a+stride+1,d=a+stride;
        triangles_.insert(triangles_.end(),{a,b0,c,a,c,d});
    }
    return true;
}
bool MeshRigEngine::addPoint(float x,float y){
    if(rest_.size()>=600 || !std::isfinite(x) || !std::isfinite(y)) return false;
    Vec2 p(x,y);
    for(const auto& q:rest_) if(dist2(p,q)<9.0f) return false;
    recordBeforeMutation();
    rest_.push_back(p); posed_.push_back(p); triangulate(); return true;
}
void MeshRigEngine::triangulate(){
    triangles_.clear(); const int n=(int)rest_.size(); if(n<3||n>600)return;
    std::vector<Vec2> p=rest_;
    float minX=p[0].x,maxX=p[0].x,minY=p[0].y,maxY=p[0].y;
    for(const auto& v:p){minX=std::min(minX,v.x);maxX=std::max(maxX,v.x);minY=std::min(minY,v.y);maxY=std::max(maxY,v.y);}
    const float span=std::max(1.0f,std::max(maxX-minX,maxY-minY)),cx=(minX+maxX)*.5f,cy=(minY+maxY)*.5f;
    p.emplace_back(cx-20*span,cy-span);p.emplace_back(cx,cy+20*span);p.emplace_back(cx+20*span,cy-span);
    std::vector<std::array<int,3>> work{{n,n+1,n+2}};
    struct Edge{int a,b,count;};
    for(int i=0;i<n;++i){
        std::vector<bool> bad(work.size(),false); std::unordered_map<unsigned long long,Edge> edges;
        for(size_t k=0;k<work.size();++k){auto q=work[k];if(!inCircle(p[q[0]],p[q[1]],p[q[2]],p[i]))continue;bad[k]=true;
            auto add=[&](int a,int b){int lo=std::min(a,b),hi=std::max(a,b);unsigned long long key=((unsigned long long)(unsigned)lo<<32)|(unsigned)hi;auto it=edges.find(key);if(it==edges.end())edges.emplace(key,Edge{a,b,1});else it->second.count++;};
            add(q[0],q[1]);add(q[1],q[2]);add(q[2],q[0]);
        }
        std::vector<std::array<int,3>> keep;keep.reserve(work.size()+edges.size());
        for(size_t k=0;k<work.size();++k)if(!bad[k])keep.push_back(work[k]);
        for(const auto& kv:edges)if(kv.second.count==1){int a=kv.second.a,b=kv.second.b;if(std::fabs(cross(p[a],p[b],p[i]))<1e-5f)continue;if(cross(p[a],p[b],p[i])<0)std::swap(a,b);keep.push_back({a,b,i});}
        work.swap(keep);
    }
    for(const auto& q:work)if(q[0]<n&&q[1]<n&&q[2]<n)triangles_.insert(triangles_.end(),{q[0],q[1],q[2]});
}
bool MeshRigEngine::moveVertex(int i,float x,float y){
    if(i<0 || (size_t)i>=posed_.size() || !std::isfinite(x) || !std::isfinite(y)) return false;
    if(posed_[(size_t)i].x==x && posed_[(size_t)i].y==y) return false;
    recordBeforeMutation();
    posed_[(size_t)i]=Vec2(x,y); return true;
}
bool MeshRigEngine::smudge(float x,float y,float dx,float dy,float radius,float strength){
    if(posed_.empty() || radius<=0.0f || !std::isfinite(radius) ||
       !std::isfinite(x) || !std::isfinite(y) || !std::isfinite(dx) || !std::isfinite(dy)) return false;
    const float r2=radius*radius, s=std::clamp(strength,0.0f,1.0f);
    if(s<=0.0f || (std::fabs(dx)+std::fabs(dy))<=1e-8f) return false;
    bool affects=false;
    for(const auto& p:posed_) if(dist2(p,Vec2(x,y))<r2){affects=true;break;}
    if(!affects) return false;
    recordBeforeMutation();
    for(auto& p:posed_){
        const float d2=dist2(p,Vec2(x,y)); if(d2>=r2) continue;
        const float d=std::sqrt(d2),w=std::pow(1.0f-d/radius,2.0f)*s;
        p.x+=dx*w; p.y+=dy*w;
    }
    return true;
}
MeshSnapshot MeshRigEngine::snapshot()const{return {rest_,posed_,triangles_};}
bool MeshRigEngine::replace(const std::vector<float>& v,const std::vector<int>& t){
    if(v.size()%4 || v.size()/4>600 || t.size()%3) return false;
    const size_t vertexCount=v.size()/4;
    if((vertexCount==0 && !t.empty()) || (vertexCount<3 && !t.empty())) return false;
    std::vector<Vec2> r,p;
    r.reserve(vertexCount); p.reserve(vertexCount);
    for(size_t i=0;i<v.size();i+=4){
        if(!std::isfinite(v[i]) || !std::isfinite(v[i+1]) ||
           !std::isfinite(v[i+2]) || !std::isfinite(v[i+3])) return false;
        r.emplace_back(v[i],v[i+1]); p.emplace_back(v[i+2],v[i+3]);
    }
    for(int i:t) if(i<0 || (size_t)i>=r.size()) return false;
    recordBeforeMutation();
    rest_.swap(r); posed_.swap(p); triangles_=t; return true;
}

bool MeshRigEngine::saveToFile(const std::string& path) const {
    if (path.empty() || rest_.size() != posed_.size() || rest_.size() > 600 ||
        triangles_.size() % 3 != 0 || triangles_.size() > 18000) return false;

    const size_t slash = path.find_last_of('/');
    if (slash != std::string::npos && slash > 0) {
        const std::string directory = path.substr(0, slash);
        std::string current;
        for (size_t i = 0; i < directory.size(); ++i) {
            current.push_back(directory[i]);
            if (directory[i] == '/') ::mkdir(current.c_str(), 0755);
        }
        ::mkdir(directory.c_str(), 0755);
    }

    const std::string tempPath = path + ".tmp";
    FILE* file = std::fopen(tempPath.c_str(), "wb");
    if (!file) return false;

    const uint32_t header[4] = {0x3148534Du, static_cast<uint32_t>(rest_.size()),
                                static_cast<uint32_t>(triangles_.size()), 1u};
    bool ok = std::fwrite(header, sizeof(uint32_t), 4, file) == 4;
    for (size_t i = 0; i < rest_.size() && ok; ++i) {
        const float vertex[4] = {rest_[i].x, rest_[i].y, posed_[i].x, posed_[i].y};
        ok = std::fwrite(vertex, sizeof(float), 4, file) == 4;
    }
    if (ok && !triangles_.empty()) {
        ok = std::fwrite(triangles_.data(), sizeof(int), triangles_.size(), file) == triangles_.size();
    }
    ok = ok && std::fflush(file) == 0;
    const bool closed = std::fclose(file) == 0;
    if (!ok || !closed) {
        std::remove(tempPath.c_str());
        return false;
    }
    if (std::rename(tempPath.c_str(), path.c_str()) != 0) {
        std::remove(tempPath.c_str());
        return false;
    }
    return true;
}

bool MeshRigEngine::loadFromFile(const std::string& path) {
    if (path.empty()) return false;
    FILE* file = std::fopen(path.c_str(), "rb");
    if (!file) return false;

    uint32_t header[4] = {};
    bool ok = std::fread(header, sizeof(uint32_t), 4, file) == 4;
    if (!ok || header[0] != 0x3148534Du || header[1] > 600 ||
        header[2] > 18000 || header[2] % 3 != 0 || header[3] != 1u) {
        std::fclose(file);
        return false;
    }

    const size_t vertexCount = header[1];
    const size_t indexCount = header[2];
    if ((vertexCount == 0 && indexCount != 0) || (vertexCount > 0 && vertexCount < 3 && indexCount != 0)) {
        std::fclose(file);
        return false;
    }

    std::vector<float> vertices(vertexCount * 4);
    std::vector<int> indices(indexCount);
    if (vertexCount > 0) {
        ok = std::fread(vertices.data(), sizeof(float), vertices.size(), file) == vertices.size();
    }
    if (ok && indexCount > 0) {
        ok = std::fread(indices.data(), sizeof(int), indices.size(), file) == indices.size();
    }
    const int extra = std::fgetc(file);
    std::fclose(file);
    if (!ok || extra != EOF) return false;

    for (float value : vertices) if (!std::isfinite(value)) return false;
    for (int index : indices) if (index < 0 || static_cast<size_t>(index) >= vertexCount) return false;

    rest_.clear(); posed_.clear(); triangles_.clear();
    for (size_t i = 0; i < vertices.size(); i += 4) {
        rest_.emplace_back(vertices[i], vertices[i + 1]);
        posed_.emplace_back(vertices[i + 2], vertices[i + 3]);
    }
    triangles_ = std::move(indices);
    undo_.clear(); redo_.clear();
    transactionActive_ = false; transactionChanged_ = false;
    transactionBefore_ = {};
    StudioHistory::get().clearMeshActions();
    return true;
}
}
