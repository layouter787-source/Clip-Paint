#include <jni.h>
#include "core/Engine.h"
#include "tools/MeshRig.h"
using namespace ClipPaint;

extern "C" JNIEXPORT void JNICALL Java_com_clippaint_Native_meshClear(JNIEnv*,jclass){
    Engine& e=Engine::get();std::lock_guard<std::mutex> g(e.mtx);MeshRigEngine::get().clear();
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshGenerateGrid(JNIEnv*,jclass,jfloat l,jfloat t,jfloat r,jfloat b,jfloat spacing){
    Engine& e=Engine::get();bool ok;{std::lock_guard<std::mutex> g(e.mtx);ok=MeshRigEngine::get().generateGrid(l,t,r,b,spacing);if(ok)e.ed.doc.clearRedoHistory();}if(ok)e.requestRender();return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshAddPoint(JNIEnv*,jclass,jfloat x,jfloat y){
    Engine& e=Engine::get();bool ok;{std::lock_guard<std::mutex> g(e.mtx);auto& m=MeshRigEngine::get();ok=m.addPoint(x,y);if(ok&&!m.isEditing())e.ed.doc.clearRedoHistory();}if(ok)e.requestRender();return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshMoveVertex(JNIEnv*,jclass,jint i,jfloat x,jfloat y){
    Engine& e=Engine::get();bool ok;{std::lock_guard<std::mutex> g(e.mtx);auto& m=MeshRigEngine::get();ok=m.moveVertex(i,x,y);if(ok&&!m.isEditing())e.ed.doc.clearRedoHistory();}if(ok)e.requestRender();return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshSmudge(JNIEnv*,jclass,jfloat x,jfloat y,jfloat dx,jfloat dy,jfloat radius,jfloat strength){
    Engine& e=Engine::get();bool ok;{std::lock_guard<std::mutex> g(e.mtx);auto& m=MeshRigEngine::get();ok=m.smudge(x,y,dx,dy,radius,strength);if(ok&&!m.isEditing())e.ed.doc.clearRedoHistory();}if(ok)e.requestRender();return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jfloatArray JNICALL Java_com_clippaint_Native_meshVertices(JNIEnv* env,jclass){
    Engine& e=Engine::get();MeshSnapshot s;{std::lock_guard<std::mutex> g(e.mtx);s=MeshRigEngine::get().snapshot();}
    std::vector<jfloat> v;v.reserve(s.rest.size()*4);for(size_t i=0;i<s.rest.size();++i){v.push_back(s.rest[i].x);v.push_back(s.rest[i].y);v.push_back(s.posed[i].x);v.push_back(s.posed[i].y);}
    jfloatArray out=env->NewFloatArray((jsize)v.size());if(out&&!v.empty())env->SetFloatArrayRegion(out,0,(jsize)v.size(),v.data());return out;
}
extern "C" JNIEXPORT jintArray JNICALL Java_com_clippaint_Native_meshTriangles(JNIEnv* env,jclass){
    Engine& e=Engine::get();MeshSnapshot s;{std::lock_guard<std::mutex> g(e.mtx);s=MeshRigEngine::get().snapshot();}
    jintArray out=env->NewIntArray((jsize)s.triangles.size());if(out&&!s.triangles.empty())env->SetIntArrayRegion(out,0,(jsize)s.triangles.size(),s.triangles.data());return out;
}
extern "C" JNIEXPORT void JNICALL Java_com_clippaint_Native_meshResetHistory(JNIEnv*,jclass){
    Engine& e=Engine::get(); std::lock_guard<std::mutex> g(e.mtx); MeshRigEngine::get().resetHistory();
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshClearUndoable(JNIEnv*,jclass){
    Engine& e=Engine::get(); bool ok;
    { std::lock_guard<std::mutex> g(e.mtx); ok=MeshRigEngine::get().clearUndoable(); if(ok)e.ed.doc.clearRedoHistory(); }
    if(ok)e.requestRender(); return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL Java_com_clippaint_Native_meshBeginEdit(JNIEnv*,jclass){
    Engine& e=Engine::get(); std::lock_guard<std::mutex> g(e.mtx); MeshRigEngine::get().beginEdit();
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshCommitEdit(JNIEnv*,jclass){
    Engine& e=Engine::get(); bool ok;
    { std::lock_guard<std::mutex> g(e.mtx); ok=MeshRigEngine::get().commitEdit(); if(ok)e.ed.doc.clearRedoHistory(); }
    if(ok)e.requestRender(); return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL Java_com_clippaint_Native_meshCancelEdit(JNIEnv*,jclass){
    Engine& e=Engine::get(); { std::lock_guard<std::mutex> g(e.mtx); MeshRigEngine::get().cancelEdit(); }
    e.requestRender();
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshBindToCurrentPose(JNIEnv*,jclass){
    Engine& e=Engine::get(); bool ok;
    { std::lock_guard<std::mutex> g(e.mtx); auto& m=MeshRigEngine::get(); ok=m.bindToCurrentPose(); if(ok&&!m.isEditing())e.ed.doc.clearRedoHistory(); }
    if(ok)e.requestRender(); return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshSave(JNIEnv* env,jclass,jstring path){
    if(!path) return JNI_FALSE;
    const char* raw=env->GetStringUTFChars(path,nullptr);
    if(!raw) return JNI_FALSE;
    Engine& e=Engine::get(); bool ok;
    { std::lock_guard<std::mutex> g(e.mtx); ok=MeshRigEngine::get().saveToFile(raw); }
    env->ReleaseStringUTFChars(path,raw);
    return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshLoad(JNIEnv* env,jclass,jstring path){
    if(!path) return JNI_FALSE;
    const char* raw=env->GetStringUTFChars(path,nullptr);
    if(!raw) return JNI_FALSE;
    Engine& e=Engine::get(); bool ok;
    { std::lock_guard<std::mutex> g(e.mtx); ok=MeshRigEngine::get().loadFromFile(raw); }
    env->ReleaseStringUTFChars(path,raw);
    if(ok) e.requestRender();
    return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_clippaint_Native_meshReplace(JNIEnv* env,jclass,jfloatArray vertices,jintArray triangles){
    if(!vertices||!triangles)return JNI_FALSE;jsize vn=env->GetArrayLength(vertices),tn=env->GetArrayLength(triangles);if(vn%4||vn>2400||tn%3)return JNI_FALSE;
    std::vector<float> v((size_t)vn);std::vector<int> t((size_t)tn);env->GetFloatArrayRegion(vertices,0,vn,v.data());std::vector<jint> raw((size_t)tn);env->GetIntArrayRegion(triangles,0,tn,raw.data());for(jsize i=0;i<tn;++i)t[(size_t)i]=(int)raw[(size_t)i];
    Engine& e=Engine::get();bool ok;{std::lock_guard<std::mutex> g(e.mtx);ok=MeshRigEngine::get().replace(v,t);if(ok)e.ed.doc.clearRedoHistory();}return ok?JNI_TRUE:JNI_FALSE;
}
