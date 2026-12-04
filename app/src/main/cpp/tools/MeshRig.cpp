#include "MeshRig.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <unordered_map>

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
void MeshRigEngine::clear(){rest_.clear();posed_.clear();triangles_.clear();}
bool MeshRigEngine::generateGrid(float l,float t,float r,float b,float spacing){
    clear();
    if(!(r>l&&b>t)) return false;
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
    if(rest_.size()>=600) return false;
    Vec2 p(x,y);
    for(const auto& q:rest_) if(dist2(p,q)<9.0f) return false;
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
bool MeshRigEngine::moveVertex(int i,float x,float y){if(i<0||(size_t)i>=posed_.size())return false;posed_[(size_t)i]=Vec2(x,y);return true;}
bool MeshRigEngine::smudge(float x,float y,float dx,float dy,float radius,float strength){
    if(posed_.empty()||radius<=0)return false;bool changed=false;const float r2=radius*radius,s=std::clamp(strength,0.0f,1.0f);
    for(auto& p:posed_){const float d2=dist2(p,Vec2(x,y));if(d2>=r2)continue;const float d=std::sqrt(d2),w=std::pow(1.0f-d/radius,2.0f)*s;p.x+=dx*w;p.y+=dy*w;changed=true;}return changed;
}
MeshSnapshot MeshRigEngine::snapshot()const{return {rest_,posed_,triangles_};}
bool MeshRigEngine::replace(const std::vector<float>& v,const std::vector<int>& t){
    if(v.size()<6||v.size()%4||v.size()/4>600||t.size()<3||t.size()%3)return false;
    std::vector<Vec2> r,p;for(size_t i=0;i<v.size();i+=4){r.emplace_back(v[i],v[i+1]);p.emplace_back(v[i+2],v[i+3]);}
    for(int i:t)if(i<0||(size_t)i>=r.size())return false;
    rest_.swap(r);posed_.swap(p);triangles_=t;return true;
}
}
