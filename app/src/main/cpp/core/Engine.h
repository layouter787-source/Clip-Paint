// Clip Paint - motor nativo: documento + editor + thread de renderizacao (EGL/GLES3) ligados ao Kotlin via JNI.
#pragma once

#include <android/asset_manager.h>

#include <atomic>
#include <condition_variable>
#include <list>
#include <mutex>
#include <thread>
#include <unordered_map>
#include <unordered_set>

#include "Editor.h"
#include "InputManager.h"

namespace ClipPaint {

class Engine {
public:
    static Engine& get();

    std::mutex mtx;   // protege `ed` (documento, ferramentas); segurar em toda chamada que o toque/UI faz
    Editor ed;

    void init(AAssetManager* mgr, const std::string& internalDir, const std::string& externalDir, float dp);
    bool inited() const { return inited_; }

    bool openProject(const std::string& path, int w, int h, bool transparent, int dpi);
    bool openFrameProject(const std::string& path, int w, int h, bool transparent, int dpi);
    bool saveProject(const std::string& path);
    bool exportPng(const std::string& path);
    bool saveThumbnail(const std::string& path, int maxSize);
    bool saveActivePreview(const std::string& path, int maxSize, bool withPaper);

    void surfaceCreated(ANativeWindow* window);  // assume a posse (ja adquirida)
    void surfaceDestroyed();
    void setMargins(float top, float bottom);
    void touch(const TouchEvent& ev);
    bool colorDrop(float screenX, float screenY);
    void requestRender(int frames = 8);
    void setAnimationPose(float x, float y, float scale, float rotationDegrees, float opacity);
    void clearAnimationPose();

private:
    struct CachedFrame {
        DocumentFrameSnapshot snapshot;
        uint64_t modifiedSeconds = 0;
        uint64_t fileSize = 0;
    };

    void renderLoop();
    void frame();
    bool openProjectInternal(const std::string& path, int w, int h, bool transparent, int dpi, bool preserveView);
    void cacheFrame(const std::string& path);
    bool restoreCachedFrame(const std::string& path);
    void touchFrameCache(const std::string& path);
    void trimFrameCache();
    size_t frameCacheBytes() const;

    static constexpr size_t kFrameCacheLimit = 4;
    static constexpr size_t kFrameCacheBudgetBytes = 48ULL * 1024ULL * 1024ULL;
    std::unordered_map<std::string, CachedFrame> frameCache_;
    std::list<std::string> frameCacheLru_;

    InputManager input_;
    Renderer rd_;
    ANativeWindow* window_ = nullptr;
    std::thread th_;
    std::mutex m_;
    std::condition_variable cv_;
    bool running_ = false;
    int activity_ = 0;
    bool inited_ = false;
    float dp_ = 2.75f;
    int lastW_ = 0, lastH_ = 0;
    bool needFit_ = true;
    bool animationPoseActive_ = false;
    float animationX_ = 0.0f, animationY_ = 0.0f;
    float animationScale_ = 1.0f, animationRotation_ = 0.0f, animationOpacity_ = 1.0f;
};

}  // namespace ClipPaint
