// Torus Retro TV game host.
//
// Loads one libretro engine (a .so inside the app), gives it the game, and on every display
// refresh runs the right number of frames, draws the picture through the chosen screen style
// (sharp, smooth, TV scanlines or handheld LCD) and feeds the sound to AAudio. Everything
// here runs on the GL thread of the game screen; the game runs in its own process, so a
// fresh process starts every engine cleanly.

#include <dlfcn.h>
#include <deque>
#include <cstdarg>
#include <cstdio>
#ifdef __ANDROID__
#include <jni.h>
#include <android/log.h>
#include <aaudio/AAudio.h>
#else
// Desktop build for the engine checks: logs to stderr, sound is counted instead of played.
#include <algorithm>
#define ANDROID_LOG_INFO 4
#define ANDROID_LOG_ERROR 6
static int __android_log_print(int prio, const char* tag, const char* fmt, ...) { va_list ap; va_start(ap, fmt); fprintf(stderr, "[%s] ", tag); vfprintf(stderr, fmt, ap); fputc('\n', stderr); va_end(ap); return 0; }
#endif
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <zlib.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <mutex>
#include <string>
#include <vector>
#include "libretro.h"

#define TAG "RetroHost"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

// ------------------------------------------------------------------ the engine
struct Core {
    void* lib = nullptr;
    void (*init)() = nullptr;
    void (*deinit)() = nullptr;
    void (*set_environment)(retro_environment_t) = nullptr;
    void (*set_video_refresh)(retro_video_refresh_t) = nullptr;
    void (*set_audio_sample)(retro_audio_sample_t) = nullptr;
    void (*set_audio_sample_batch)(retro_audio_sample_batch_t) = nullptr;
    void (*set_input_poll)(retro_input_poll_t) = nullptr;
    void (*set_input_state)(retro_input_state_t) = nullptr;
    void (*get_system_info)(retro_system_info*) = nullptr;
    void (*get_system_av_info)(retro_system_av_info*) = nullptr;
    void (*set_controller_port_device)(unsigned, unsigned) = nullptr;
    void (*reset)() = nullptr;
    void (*run)() = nullptr;
    size_t (*serialize_size)() = nullptr;
    bool (*serialize)(void*, size_t) = nullptr;
    bool (*unserialize)(const void*, size_t) = nullptr;
    bool (*load_game)(const retro_game_info*) = nullptr;
    void (*unload_game)() = nullptr;
    void* (*get_memory_data)(unsigned) = nullptr;
    size_t (*get_memory_size)(unsigned) = nullptr;
} core;

std::string systemDir, saveDir, coreName;
std::map<std::string, std::string> options;     // what Kotlin asked for
std::map<std::string, std::string> optionDefaults;
bool optionsChanged = true;
retro_pixel_format pixFmt = RETRO_PIXEL_FORMAT_0RGB1555;
retro_system_av_info av{};
bool loaded = false;
bool gameLoaded = false;
retro_keyboard_event_t keyboardCb = nullptr;
// Disc control: engines offer the original interface or the extended one; both are kept in one table.
struct Disk {
    retro_set_eject_state_t set_eject_state = nullptr;
    retro_get_eject_state_t get_eject_state = nullptr;
    retro_get_image_index_t get_image_index = nullptr;
    retro_set_image_index_t set_image_index = nullptr;
    retro_get_num_images_t get_num_images = nullptr;
} disk;
bool haveDisk = false;
template <typename T> void takeDisk(const T& c) {
    disk.set_eject_state = c.set_eject_state; disk.get_eject_state = c.get_eject_state; disk.get_image_index = c.get_image_index;
    disk.set_image_index = c.set_image_index; disk.get_num_images = c.get_num_images; haveDisk = true;
}
// Controller types the engine offers per port (from SET_CONTROLLER_INFO), and the one Kotlin asked for by name.
std::vector<std::vector<std::pair<std::string, unsigned>>> portTypes;
std::string deviceHints[4];                 // by port
unsigned rotation = 0;
double displayHz = 60.0;

// Messages from the engine (or the host) for the player, collected until Kotlin picks them up.
std::mutex msgLock;
std::deque<std::string> messages;
std::string lastMessage;
void post(const std::string& m) {
    if (m.empty()) return;
    std::lock_guard<std::mutex> g(msgLock);
    if (m == lastMessage) return;   // the same notice over and over isn't news
    lastMessage = m;
    if (messages.size() < 8) messages.push_back(m);
}
std::string gamePath;
std::vector<uint8_t> gameData;

// ------------------------------------------------------------------ input
std::atomic<uint32_t> buttons[4];
std::atomic<int16_t> axes[4][4];   // lx, ly, rx, ry
std::atomic<int> pointerX{0}, pointerY{0};
std::atomic<bool> pointerDown{false};
constexpr unsigned KEYS = RETROK_LAST;
std::atomic<bool> keyDown[KEYS];

// ------------------------------------------------------------------ video
struct HW {
    bool on = false;
    retro_hw_render_callback cb{};
    GLuint fbo = 0, tex = 0, rb = 0;
    unsigned w = 0, h = 0;
} hw;
GLuint srcTex = 0;           // software frames land here
unsigned texW = 0, texH = 0; // allocated size
unsigned frameW = 0, frameH = 0;
bool frameFromHw = false;
std::vector<uint8_t> convert;      // software frame converted for upload
std::vector<uint32_t> lastFrame;   // last software frame as RGBA, for screenshots
bool haveFrame = false;
GLuint prog[4] = {0, 0, 0, 0};
GLuint vbo = 0;
int look = 0;          // 0 sharp, 1 smooth, 2 crt, 3 lcd
int viewW = 1, viewH = 1;
float userAspect = 0;  // 0 = engine's own
bool glReady = false;

// ------------------------------------------------------------------ sound
constexpr int OUT_RATE = 48000;
constexpr int RING = OUT_RATE * 2 / 2 * 2; // one second of stereo floats
std::vector<float> ring(RING * 2);
std::atomic<int64_t> rHead{0}, rTail{0};
#ifdef __ANDROID__
AAudioStream* stream = nullptr;
#endif
double srcRate = 44100;
double resamplePos = 0;
float prevL = 0, prevR = 0;
std::atomic<bool> muted{false};
std::atomic<bool> flushAudio{false};   // drop what's queued (new timeline: reset, restore, rewind)
std::atomic<bool> audioBroken{false};  // the output stream failed or the route changed; reopen on the GL thread
bool discardAudio = false;
void dropQueuedAudio() { flushAudio.store(true); resamplePos = 0; prevL = prevR = 0; }

// ------------------------------------------------------------------ timing
double acc = 0, ffAcc = 0, rwAcc = 0;
std::chrono::steady_clock::time_point lastTick;
bool paused = false;
int ffSpeed = 1;
bool rewinding = false;
bool runAhead = false;
std::vector<uint8_t> pendingState; // a saved game waiting for the engine to finish starting
constexpr double PENDING_LIMIT = 60; // seconds of running time it's given: slow TVs and big games can need most of it
double pendingLeft = 0;
// What happened to the last load: 0 nothing pending, 1 applied, 2 still waiting, -1 the engine refused it, -2 the
// engine was still starting when the time ran out (so the save itself may be fine).
std::atomic<int> loadResult{0};

// ------------------------------------------------------------------ rewind
struct Rewind {
    bool enabled = false;
    size_t cap = 48u << 20;
    std::deque<std::vector<uint8_t>> frames;  // compressed XOR deltas against the next newer state
    std::vector<uint8_t> current;             // newest full state
    size_t bytes = 0;
    int interval = 2, counter = 0;
} rw;

void log_cb(enum retro_log_level level, const char* fmt, ...) {
    char buf[1024];
    va_list ap; va_start(ap, fmt); vsnprintf(buf, sizeof buf, fmt, ap); va_end(ap);
    __android_log_print(level >= RETRO_LOG_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, coreName.c_str(), "%s", buf);
}


uintptr_t hw_get_fb() { return hw.fbo; }
retro_proc_address_t hw_get_proc(const char* sym) { return (retro_proc_address_t)eglGetProcAddress(sym); }

void makeHwFbo(unsigned w, unsigned h) {
    if (hw.fbo && w <= hw.w && h <= hw.h) return;
    if (hw.fbo) { glDeleteFramebuffers(1, &hw.fbo); glDeleteTextures(1, &hw.tex); glDeleteRenderbuffers(1, &hw.rb); }
    hw.w = w; hw.h = h;
    glGenTextures(1, &hw.tex);
    glBindTexture(GL_TEXTURE_2D, hw.tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, (GLsizei)w, (GLsizei)h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenRenderbuffers(1, &hw.rb);
    glBindRenderbuffer(GL_RENDERBUFFER, hw.rb);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, (GLsizei)w, (GLsizei)h);
    glGenFramebuffers(1, &hw.fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, hw.fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, hw.tex, 0);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, hw.rb);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) LOGE("engine framebuffer incomplete");
    glClearColor(0, 0, 0, 1); glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
}

bool environment(unsigned cmd, void* data) {
    if (!data) {
        // Engines sometimes ask "do you support this?" or clear an interface by passing nothing.
        switch (cmd) {
            case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE:
            case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE: haveDisk = false; disk = Disk{}; return true;
            case RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK: keyboardCb = nullptr; return true;
            case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
            case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            case RETRO_ENVIRONMENT_SET_SUPPORT_ACHIEVEMENTS:
            case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT:
                return true;
            default: return false;
        }
    }
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: ((retro_log_callback*)data)->log = log_cb; return true;
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: *(const char**)data = systemDir.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *(const char**)data = saveDir.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY: *(const char**)data = systemDir.c_str(); return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            auto f = *(retro_pixel_format*)data;
            if (f > RETRO_PIXEL_FORMAT_RGB565) return false;
            pixFmt = f; return true;
        }
        case RETRO_ENVIRONMENT_GET_CAN_DUPE: *(bool*)data = true; return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *(unsigned*)data = 0; return true;
        case RETRO_ENVIRONMENT_SET_VARIABLES: {
            for (auto* v = (const retro_variable*)data; v && v->key; v++) {
                // "Description; first|second|third" -> default is the first choice
                std::string val = v->value ? v->value : "";
                auto semi = val.find("; ");
                std::string choices = semi == std::string::npos ? val : val.substr(semi + 2);
                optionDefaults[v->key] = choices.substr(0, choices.find('|'));
            }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            auto* v = (retro_variable*)data;
            if (!v || !v->key) return false;
            auto it = options.find(v->key);
            if (it != options.end()) { v->value = it->second.c_str(); return true; }
            auto d = optionDefaults.find(v->key);
            if (d != optionDefaults.end()) { v->value = d->second.c_str(); return true; }
            v->value = nullptr; return false;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *(bool*)data = optionsChanged; optionsChanged = false; return true;
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            auto* cb = (retro_hw_render_callback*)data;
            if (cb->context_type != RETRO_HW_CONTEXT_OPENGLES2 && cb->context_type != RETRO_HW_CONTEXT_OPENGLES3 &&
                cb->context_type != RETRO_HW_CONTEXT_OPENGLES_VERSION && cb->context_type != RETRO_HW_CONTEXT_OPENGL) return false;
            cb->get_current_framebuffer = hw_get_fb;
            cb->get_proc_address = hw_get_proc;
            hw.cb = *cb; hw.on = true;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER: *(unsigned*)data = RETRO_HW_CONTEXT_OPENGLES3; return true;
        case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT: return true;
        case RETRO_ENVIRONMENT_SET_GEOMETRY: {
            auto* g = (retro_game_geometry*)data;
            av.geometry.base_width = g->base_width; av.geometry.base_height = g->base_height; av.geometry.aspect_ratio = g->aspect_ratio;
            if (g->max_width) av.geometry.max_width = std::max(av.geometry.max_width, g->max_width);
            if (g->max_height) av.geometry.max_height = std::max(av.geometry.max_height, g->max_height);
            return true;
        }
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
            av = *(retro_system_av_info*)data;
            srcRate = av.timing.sample_rate > 0 ? av.timing.sample_rate : 44100;
            if (hw.on && glReady) makeHwFbo(av.geometry.max_width, av.geometry.max_height);
            return true;
        }
        case RETRO_ENVIRONMENT_SET_ROTATION: rotation = *(unsigned*)data; return true;
        case RETRO_ENVIRONMENT_GET_LANGUAGE: *(unsigned*)data = RETRO_LANGUAGE_ENGLISH; return true;
        case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE: return false; // no vibration is driven, so don't say there is
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: return true;
        case RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES: *(uint64_t*)data = (1 << RETRO_DEVICE_JOYPAD) | (1 << RETRO_DEVICE_ANALOG) | (1 << RETRO_DEVICE_KEYBOARD) | (1 << RETRO_DEVICE_POINTER); return true;
        case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE: *(int*)data = 3; return true;
        case RETRO_ENVIRONMENT_GET_FASTFORWARDING: *(bool*)data = ffSpeed > 1; return true;
        case RETRO_ENVIRONMENT_GET_TARGET_REFRESH_RATE: *(float*)data = (float)displayHz; return true;
        case RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK: keyboardCb = ((retro_keyboard_callback*)data)->callback; return true;
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE: takeDisk(*(retro_disk_control_callback*)data); return true;
        case RETRO_ENVIRONMENT_GET_DISK_CONTROL_INTERFACE_VERSION: *(unsigned*)data = 1; return true;
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE: takeDisk(*(retro_disk_control_ext_callback*)data); return true;
        case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO: {
            portTypes.clear();
            for (auto* p = (const retro_controller_info*)data; p && p->types; p++) {
                std::vector<std::pair<std::string, unsigned>> t;
                for (unsigned i = 0; i < p->num_types; i++) t.emplace_back(p->types[i].desc ? p->types[i].desc : "", p->types[i].id);
                portTypes.push_back(std::move(t));
            }
            return true;
        }
        case RETRO_ENVIRONMENT_SET_MESSAGE: { auto* m = (const retro_message*)data; if (m->msg) post(m->msg); return true; }
        case RETRO_ENVIRONMENT_SET_MESSAGE_EXT: {
            auto* m = (const retro_message_ext*)data;
            // Progress bars and debug chatter aren't for the player; notices and warnings are.
            if (m->msg && m->type != RETRO_MESSAGE_TYPE_PROGRESS && m->level >= RETRO_LOG_WARN && m->target != RETRO_MESSAGE_TARGET_LOG) post(m->msg);
            return true;
        }
        case RETRO_ENVIRONMENT_GET_MESSAGE_INTERFACE_VERSION: *(unsigned*)data = 1; return true;
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
        case RETRO_ENVIRONMENT_SET_MEMORY_MAPS:
        case RETRO_ENVIRONMENT_SET_SUBSYSTEM_INFO:
        case RETRO_ENVIRONMENT_SET_SERIALIZATION_QUIRKS:
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
        case RETRO_ENVIRONMENT_SET_SUPPORT_ACHIEVEMENTS:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY:
        case RETRO_ENVIRONMENT_SET_MINIMUM_AUDIO_LATENCY:
            return true;
        case RETRO_ENVIRONMENT_GET_USERNAME: *(const char**)data = "Player"; return true;
        default: return false;
    }
}

// ------------------------------------------------------------------ video
void uploadSoftware(const void* data, unsigned w, unsigned h, size_t pitch) {
    if (w > texW || h > texH) {
        texW = std::max(w, av.geometry.max_width); texH = std::max(h, av.geometry.max_height);
        if (!srcTex) glGenTextures(1, &srcTex);
        glBindTexture(GL_TEXTURE_2D, srcTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, (GLsizei)texW, (GLsizei)texH, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }
    convert.resize((size_t)w * h * 4);
    auto* out = (uint32_t*)convert.data();
    const auto* src = (const uint8_t*)data;
    for (unsigned y = 0; y < h; y++) {
        const uint8_t* row = src + y * pitch;
        uint32_t* o = out + (size_t)y * w;
        if (pixFmt == RETRO_PIXEL_FORMAT_XRGB8888) {
            const auto* p = (const uint32_t*)row;
            for (unsigned x = 0; x < w; x++) { uint32_t c = p[x]; o[x] = 0xFF000000u | ((c & 0xFF) << 16) | (c & 0xFF00) | ((c >> 16) & 0xFF); }
        } else if (pixFmt == RETRO_PIXEL_FORMAT_RGB565) {
            const auto* p = (const uint16_t*)row;
            for (unsigned x = 0; x < w; x++) { uint16_t c = p[x]; uint32_t r = (c >> 11) & 31, g = (c >> 5) & 63, b = c & 31;
                o[x] = 0xFF000000u | (((b << 3) | (b >> 2)) << 16) | (((g << 2) | (g >> 4)) << 8) | ((r << 3) | (r >> 2)); }
        } else {
            const auto* p = (const uint16_t*)row;
            for (unsigned x = 0; x < w; x++) { uint16_t c = p[x]; uint32_t r = (c >> 10) & 31, g = (c >> 5) & 31, b = c & 31;
                o[x] = 0xFF000000u | (((b << 3) | (b >> 2)) << 16) | (((g << 3) | (g >> 2)) << 8) | ((r << 3) | (r >> 2)); }
        }
    }
    glBindTexture(GL_TEXTURE_2D, srcTex);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, (GLsizei)w, (GLsizei)h, GL_RGBA, GL_UNSIGNED_BYTE, convert.data());
    lastFrame.assign(out, out + (size_t)w * h);
}

void video_cb(const void* data, unsigned w, unsigned h, size_t pitch) {
    if (!data || w == 0 || h == 0) return; // dupe: keep the last picture
    frameW = w; frameH = h; haveFrame = true;
    if (data == RETRO_HW_FRAME_BUFFER_VALID) { frameFromHw = true; return; }
    frameFromHw = false;
    uploadSoftware(data, w, h, pitch);
}

// ------------------------------------------------------------------ sound
void pushAudio(const int16_t* s, size_t frames) {
    if (discardAudio || ffSpeed > 1 || muted.load()) return;
    // Gentle speed correction keeps the buffer near half full so sound never drifts or crackles.
    int64_t fill = rHead.load() - rTail.load();
    double target = OUT_RATE * 0.08;
    double adjust = std::max(-0.005, std::min(0.005, (target - (double)fill) / target * 0.005));
    double step = srcRate / OUT_RATE * (1.0 - adjust);
    int64_t head = rHead.load();
    for (size_t i = 0; i < frames; i++) {
        float l = s[i * 2] / 32768.0f, r = s[i * 2 + 1] / 32768.0f;
        while (resamplePos < 1.0) {
            float t = (float)resamplePos;
            if (head - rTail.load() < RING - 2) {
                size_t at = (size_t)(head % RING) * 2;
                ring[at] = prevL + (l - prevL) * t; ring[at + 1] = prevR + (r - prevR) * t;
                head++;
            }
            resamplePos += step;
        }
        resamplePos -= 1.0;
        prevL = l; prevR = r;
    }
    rHead.store(head);
}
size_t audio_batch(const int16_t* data, size_t frames) { pushAudio(data, frames); return frames; }
void audio_sample(int16_t l, int16_t r) { int16_t s[2] = {l, r}; pushAudio(s, 1); }

#ifdef __ANDROID__
aaudio_data_callback_result_t audioOut(AAudioStream*, void*, void* audioData, int32_t numFrames) {
    auto* out = (float*)audioData;
    int64_t tail = rTail.load(), head = rHead.load();
    if (flushAudio.exchange(false)) tail = head;
    for (int32_t i = 0; i < numFrames; i++) {
        if (tail < head && !muted.load()) { size_t at = (size_t)(tail % RING) * 2; out[i * 2] = ring[at]; out[i * 2 + 1] = ring[at + 1]; tail++; }
        else { out[i * 2] = 0; out[i * 2 + 1] = 0; }
    }
    rTail.store(tail);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

bool openAudio() {
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return false;
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, OUT_RATE);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setDataCallback(b, audioOut, nullptr);
    // A disconnected output (HDMI, Bluetooth) or a failed start: reopen from the GL thread, never from the callback.
    AAudioStreamBuilder_setErrorCallback(b, [](AAudioStream*, void*, aaudio_result_t) { audioBroken.store(true); }, nullptr);
    if (AAudioStreamBuilder_openStream(b, &stream) != AAUDIO_OK) stream = nullptr;
    else if (AAudioStream_requestStart(stream) != AAUDIO_OK) { AAudioStream_close(stream); stream = nullptr; }
    AAudioStreamBuilder_delete(b);
    return stream != nullptr;
}

void closeAudio() { if (stream) { AAudioStream_requestStop(stream); AAudioStream_close(stream); stream = nullptr; } }
#else
std::atomic<int64_t> audioFramesOut{0};
int audioOpens = 0;            // how often the host tried to open the sound (for the checks)
bool audioFails = false;       // the checks can make it fail
bool openAudio() { audioOpens++; return !audioFails; }
void closeAudio() {}
/** Desktop: pretend a sound card took everything that was queued. */
void drainAudio() { int64_t h = rHead.load(); if (flushAudio.exchange(false)) rTail.store(h); audioFramesOut += h - rTail.load(); rTail.store(h); }
#endif

// The output stream is wanted while the game is on screen (not in the background). When it breaks or won't open, the
// first try to get it back is at once; after that the wait doubles from one second to ten, so a TV with no sound
// output for the moment plays on silently instead of stuttering.
bool audioWanted = false, audioOpen = false;
double audioClock = 0, audioNext = 0, audioWait = 0, audioSince = 0;
void tryAudio() {
    if (!audioWanted || audioOpen || audioClock < audioNext) return;
    if (openAudio()) { audioOpen = true; audioSince = audioClock; return; }
    audioWait = audioWait > 0 ? std::min(audioWait * 2, 10.0) : 1;
    audioNext = audioClock + audioWait;
}
void startAudio() { audioWanted = true; audioWait = 0; audioNext = 0; tryAudio(); }
void stopAudio() { audioWanted = false; if (audioOpen) { closeAudio(); audioOpen = false; } audioBroken.store(false); }
void keepAudio(double dt) {
    audioClock += dt;
    if (audioBroken.exchange(false) && audioOpen) {
        closeAudio(); audioOpen = false;
        // One that breaks as soon as it opens counts as not opening.
        if (audioClock - audioSince > 2) { audioWait = 0; audioNext = 0; }
        else { audioWait = audioWait > 0 ? std::min(audioWait * 2, 10.0) : 1; audioNext = audioClock + audioWait; }
    }
    tryAudio();
}

// ------------------------------------------------------------------ input callbacks
void input_poll() {}
int16_t input_state(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port > 3) return 0;
    switch (device & RETRO_DEVICE_MASK) {
        case RETRO_DEVICE_JOYPAD:
            if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t)(buttons[port].load() & 0xFFFF);
            return (buttons[port].load() >> id) & 1;
        case RETRO_DEVICE_ANALOG:
            if (index == RETRO_DEVICE_INDEX_ANALOG_BUTTON) {
                return ((buttons[port].load() >> id) & 1) ? 0x7FFF : 0;
            }
            if (index > 1 || id > 1) return 0;
            return axes[port][index * 2 + id].load();
        case RETRO_DEVICE_KEYBOARD:
            return id < KEYS && keyDown[id].load() ? 1 : 0;
        case RETRO_DEVICE_POINTER:
            if (port != 0) return 0;
            if (id == RETRO_DEVICE_ID_POINTER_X) return (int16_t)pointerX.load();
            if (id == RETRO_DEVICE_ID_POINTER_Y) return (int16_t)pointerY.load();
            if (id == RETRO_DEVICE_ID_POINTER_PRESSED) return pointerDown.load() ? 1 : 0;
            return 0;
        default: return 0;
    }
}

// ------------------------------------------------------------------ drawing
const char* VS = R"(attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv; void main(){ vUv = aUv; gl_Position = vec4(aPos, 0.0, 1.0); })";
// Every look keeps its samples inside the picture (uLo..uHi, half a texel in from the edge), so smoothing never
// picks up stale pixels from the unused part of the texture after the game's resolution shrinks.
const char* FS_PLAIN = R"(precision mediump float; varying vec2 vUv; uniform sampler2D uTex; uniform vec2 uLo; uniform vec2 uHi;
void main(){ gl_FragColor = vec4(texture2D(uTex, clamp(vUv, uLo, uHi)).rgb, 1.0); })";
// TV: sharp-bilinear source sampling, soft scanlines that bloom with brightness, an RGB mask and a slight vignette.
const char* FS_CRT = R"(precision highp float; varying vec2 vUv; uniform sampler2D uTex; uniform vec2 uSrc; uniform vec2 uTex2; uniform vec2 uOut; uniform vec2 uLo; uniform vec2 uHi;
void main(){
  vec2 px = clamp(vUv, uLo, uHi) * uTex2;                 // position in source pixels
  vec2 scale = max(floor(uOut / uSrc), vec2(1.0));
  vec2 fr = fract(px); vec2 base = floor(px);
  vec2 region = 0.5 / scale; vec2 f = clamp((fr - (0.5 - region)) / (2.0 * region), 0.0, 1.0);
  vec3 c = texture2D(uTex, clamp((base + 0.5 + vec2(f.x, 0.5) - 0.5) / uTex2, uLo, uHi)).rgb;
  vec3 c2 = texture2D(uTex, clamp((base + 0.5 + vec2(f.x, 1.5) - 0.5) / uTex2, uLo, uHi)).rgb;
  float y = fr.y; c = mix(c, c2, smoothstep(0.75, 1.0, y) * 0.35);
  float lum = dot(c, vec3(0.3, 0.6, 0.1));
  float width = mix(0.45, 0.22, lum);
  float scan = exp(-pow((y - 0.5) / width, 2.0) * 1.6);
  c *= mix(0.55, 1.15, scan);
  float mx = mod(gl_FragCoord.x, 3.0);
  vec3 mask = mx < 1.0 ? vec3(1.06, 0.94, 0.94) : (mx < 2.0 ? vec3(0.94, 1.06, 0.94) : vec3(0.94, 0.94, 1.06));
  c *= mask;
  vec2 q = vUv * uTex2 / uSrc; float vig = 16.0 * q.x * q.y * (1.0 - q.x) * (1.0 - q.y); c *= mix(0.78, 1.0, pow(clamp(vig, 0.0, 1.0), 0.25));
  gl_FragColor = vec4(pow(c, vec3(0.95)) * 1.08, 1.0);
})";
// Handheld: each pixel a slightly rounded cell with a thin dark gap, like the real screens.
const char* FS_LCD = R"(precision highp float; varying vec2 vUv; uniform sampler2D uTex; uniform vec2 uSrc; uniform vec2 uTex2; uniform vec2 uOut; uniform vec2 uLo; uniform vec2 uHi;
void main(){
  vec2 px = clamp(vUv, uLo, uHi) * uTex2; vec2 fr = fract(px);
  vec3 c = texture2D(uTex, (floor(px) + 0.5) / uTex2).rgb;
  vec2 cellPx = uOut / uSrc;
  float gap = cellPx.x > 3.0 ? 0.11 : 0.0;
  float gx = smoothstep(0.0, gap, fr.x) * smoothstep(0.0, gap, 1.0 - fr.x);
  float gy = smoothstep(0.0, gap, fr.y) * smoothstep(0.0, gap, 1.0 - fr.y);
  c = mix(c * 0.72, c, gx * gy);
  gl_FragColor = vec4(c * 1.04 + 0.015, 1.0);
})";

GLuint compile(GLenum type, const char* src) {
    GLuint s = glCreateShader(type); glShaderSource(s, 1, &src, nullptr); glCompileShader(s);
    GLint ok = 0; glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) { char log[1024]; glGetShaderInfoLog(s, sizeof log, nullptr, log); LOGE("shader: %s", log); }
    return s;
}
GLuint link(const char* fs) {
    GLuint p = glCreateProgram();
    glAttachShader(p, compile(GL_VERTEX_SHADER, VS)); glAttachShader(p, compile(GL_FRAGMENT_SHADER, fs));
    glBindAttribLocation(p, 0, "aPos"); glBindAttribLocation(p, 1, "aUv"); glLinkProgram(p);
    return p;
}

void draw() {
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindVertexArray(0);
    glViewport(0, 0, viewW, viewH);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glDisable(GL_DEPTH_TEST); glDisable(GL_STENCIL_TEST); glDisable(GL_BLEND); glDisable(GL_SCISSOR_TEST); glDisable(GL_CULL_FACE);
    glClearColor(0, 0, 0, 1); glClear(GL_COLOR_BUFFER_BIT);
    if (!haveFrame || frameW == 0) return;
    GLuint tex = frameFromHw ? hw.tex : srcTex;
    float tw = frameFromHw ? (float)hw.w : (float)texW, th = frameFromHw ? (float)hw.h : (float)texH;
    if (!tex || tw == 0) return;
    // Fit the picture, keeping the engine's shape.
    float aspect = userAspect > 0 ? userAspect : (av.geometry.aspect_ratio > 0 ? av.geometry.aspect_ratio : (float)frameW / (float)frameH);
    if (rotation & 1) aspect = 1.0f / aspect;
    float vw = (float)viewW, vh = (float)viewH;
    float w = vw, h = vw / aspect;
    if (h > vh) { h = vh; w = vh * aspect; }
    float sx = w / vw, sy = h / vh;
    float u1 = frameW / tw, v1 = frameH / th;
    bool flip = frameFromHw && hw.cb.bottom_left_origin;
    float vTop = flip ? v1 : 0.0f, vBot = flip ? 0.0f : v1;
    // Texture corners in screen order (bottom-left, bottom-right, top-left, top-right), turned for engines that
    // ask for the picture rotated (libretro: 90 degree steps anticlockwise).
    float uv[4][2] = { {0, vBot}, {u1, vBot}, {0, vTop}, {u1, vTop} };
    static const int turn[4][4] = { {0, 1, 2, 3}, {2, 0, 3, 1}, {3, 2, 1, 0}, {1, 3, 0, 2} };
    const int* t = turn[rotation & 3];
    float quad[16] = { -sx, -sy, uv[t[0]][0], uv[t[0]][1],  sx, -sy, uv[t[1]][0], uv[t[1]][1],
                       -sx, sy, uv[t[2]][0], uv[t[2]][1],   sx, sy, uv[t[3]][0], uv[t[3]][1] };
    int mode = look;
    if (mode == 2 && (((rotation & 1) ? w : h) / (float)frameH) < 2.0f) mode = 1; // too few screen pixels for scanlines
    GLuint p = prog[mode];
    glUseProgram(p);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex);
    bool linear = mode == 1 || mode == 2;
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, linear ? GL_LINEAR : GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, linear ? GL_LINEAR : GL_NEAREST);
    glUniform1i(glGetUniformLocation(p, "uTex"), 0);
    glUniform2f(glGetUniformLocation(p, "uSrc"), (float)frameW, (float)frameH);
    glUniform2f(glGetUniformLocation(p, "uTex2"), tw, th);
    glUniform2f(glGetUniformLocation(p, "uOut"), (rotation & 1) ? h : w, (rotation & 1) ? w : h);
    glUniform2f(glGetUniformLocation(p, "uLo"), 0.5f / tw, 0.5f / th);
    glUniform2f(glGetUniformLocation(p, "uHi"), ((float)frameW - 0.5f) / tw, ((float)frameH - 0.5f) / th);
    glBindBuffer(GL_ARRAY_BUFFER, vbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof quad, quad, GL_STREAM_DRAW);
    glEnableVertexAttribArray(0); glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 16, (void*)0);
    glEnableVertexAttribArray(1); glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 16, (void*)8);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray(0); glDisableVertexAttribArray(1);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

// ------------------------------------------------------------------ rewind
void clearRewind() { rw.frames.clear(); rw.current.clear(); rw.current.shrink_to_fit(); rw.bytes = 0; rw.counter = 0; }

// Scratch buffers reused every capture, so working memory stays at a few states however long the session.
std::vector<uint8_t> rwNow, rwDelta, rwZip;

void rewindCapture() {
    if (!rw.enabled || !core.serialize_size) return;
    if (++rw.counter < rw.interval) return;
    rw.counter = 0;
    size_t n = core.serialize_size();
    if (!n) return;
    rwNow.resize(n);
    if (!core.serialize(rwNow.data(), n)) return;
    if (rw.current.size() == n) {
        // store the previous state as a compressed difference from the new one
        rwDelta.resize(n);
        for (size_t i = 0; i < n; i++) rwDelta[i] = rw.current[i] ^ rwNow[i];
        uLongf zlen = compressBound(n);
        rwZip.resize(zlen + sizeof(size_t));
        memcpy(rwZip.data(), &n, sizeof(size_t));
        if (compress2(rwZip.data() + sizeof(size_t), &zlen, rwDelta.data(), n, 1) == Z_OK) {
            // A block exactly the compressed size, so what's counted is what's really held.
            std::vector<uint8_t> z(rwZip.begin(), rwZip.begin() + (long)(zlen + sizeof(size_t)));
            rw.bytes += z.capacity();
            rw.frames.push_back(std::move(z));
            while (rw.bytes > rw.cap && !rw.frames.empty()) { rw.bytes -= rw.frames.front().capacity(); rw.frames.pop_front(); }
        }
    } else if (!rw.current.empty()) {
        // The state changed size (a different mode or game): older history can't be applied any more.
        rw.frames.clear(); rw.bytes = 0;
    }
    if (rw.current.size() != n) { rw.current.assign(rwNow.begin(), rwNow.end()); rw.current.shrink_to_fit(); }
    else rw.current.swap(rwNow);
}

/** One stored state back. False when there's nothing left, or the engine refused it (then history is dropped). */
bool rewindStep() {
    if (rw.frames.empty() || rw.current.empty()) return false;
    auto z = std::move(rw.frames.back()); rw.frames.pop_back(); rw.bytes -= z.capacity();
    size_t n; memcpy(&n, z.data(), sizeof(size_t));
    if (n != rw.current.size()) { clearRewind(); return false; }
    std::vector<uint8_t> back(rw.current);
    rwDelta.resize(n); uLongf dl = n;
    if (uncompress(rwDelta.data(), &dl, z.data() + sizeof(size_t), z.size() - sizeof(size_t)) != Z_OK || dl != n) { clearRewind(); return false; }
    for (size_t i = 0; i < n; i++) back[i] ^= rwDelta[i];
    if (!core.unserialize(back.data(), n)) { clearRewind(); post("Rewind stopped: this moment couldn't be restored."); return false; }
    rw.current.swap(back);
    return true;
}

void runFrame() {
    if (runAhead && core.serialize_size && !hw.on) {
        // Run-ahead: run one frame in the dark, remember it, show the next, then go back.
        // Inputs show up a frame sooner, which is what makes the game feel sharper.
        core.run();
        size_t n = core.serialize_size();
        static std::vector<uint8_t> st;
        if (n && st.size() != n) st.resize(n);
        if (n && core.serialize(st.data(), n)) {
            discardAudio = true; core.run(); discardAudio = false;
            if (!core.unserialize(st.data(), n)) {
                // Going back failed, so the game is now a frame ahead of itself: stop doing this for this game.
                runAhead = false;
                post("Low-latency mode is off for this game: it can't step back reliably.");
            }
        }
    } else core.run();
}

template <typename T> bool sym(T& f, const char* name) { f = (T)dlsym(core.lib, name); if (!f) LOGE("missing %s", name); return f != nullptr; }


} // namespace

// ================================================================== host API (used by the JNI layer and the desktop checks)
namespace host {

void close();

bool open(const std::string& corePath, const std::string& sys, const std::string& save, const std::map<std::string, std::string>& opts) {
    if (loaded) close(); // never two engines at once, whatever state the last game was left in
    systemDir = sys; saveDir = save; options = opts;
    coreName = corePath.substr(corePath.find_last_of('/') + 1);
    core.lib = dlopen(corePath.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!core.lib) { LOGE("dlopen: %s", dlerror()); return false; }
    bool ok = sym(core.init, "retro_init") && sym(core.deinit, "retro_deinit") && sym(core.set_environment, "retro_set_environment") &&
        sym(core.set_video_refresh, "retro_set_video_refresh") && sym(core.set_audio_sample, "retro_set_audio_sample") &&
        sym(core.set_audio_sample_batch, "retro_set_audio_sample_batch") && sym(core.set_input_poll, "retro_set_input_poll") &&
        sym(core.set_input_state, "retro_set_input_state") && sym(core.get_system_info, "retro_get_system_info") &&
        sym(core.get_system_av_info, "retro_get_system_av_info") && sym(core.set_controller_port_device, "retro_set_controller_port_device") &&
        sym(core.reset, "retro_reset") && sym(core.run, "retro_run") && sym(core.serialize_size, "retro_serialize_size") &&
        sym(core.serialize, "retro_serialize") && sym(core.unserialize, "retro_unserialize") && sym(core.load_game, "retro_load_game") &&
        sym(core.unload_game, "retro_unload_game") && sym(core.get_memory_data, "retro_get_memory_data") && sym(core.get_memory_size, "retro_get_memory_size");
    if (!ok) return false;
    core.set_environment(environment);
    core.init();
    core.set_video_refresh(video_cb);
    core.set_audio_sample(audio_sample);
    core.set_audio_sample_batch(audio_batch);
    core.set_input_poll(input_poll);
    core.set_input_state(input_state);
    loaded = true;
    return true;
}

void glInit() {
    prog[0] = link(FS_PLAIN); prog[1] = link(FS_PLAIN); prog[2] = link(FS_CRT); prog[3] = link(FS_LCD);
    glGenBuffers(1, &vbo);
    srcTex = 0; texW = texH = 0; hw.fbo = 0; hw.w = hw.h = 0;
    glReady = true;
}

void resize(int w, int h) { viewW = w; viewH = h; }

/** Returns an error text, or empty when the game is running. */
std::string load(const std::string& path) {
    if (!loaded) return "The engine didn't start.";
    gamePath = path;
    retro_system_info si{}; core.get_system_info(&si);
    retro_game_info gi{}; gi.path = gamePath.c_str();
    if (!si.need_fullpath) {
        FILE* f = fopen(gamePath.c_str(), "rb");
        if (!f) return "The game file couldn't be opened.";
        fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
        gameData.resize(n > 0 ? (size_t)n : 0);
        if (n > 0 && fread(gameData.data(), 1, (size_t)n, f) != (size_t)n) { fclose(f); return "The game file couldn't be read."; }
        fclose(f);
        gi.data = gameData.data(); gi.size = gameData.size();
    }
    if (!core.load_game(&gi)) return "The engine couldn't start this game. The file may be damaged, or a different version may work.";
    gameLoaded = true;
    core.get_system_av_info(&av);
    srcRate = av.timing.sample_rate > 0 ? av.timing.sample_rate : 44100;
    // Each port gets the controller type asked for by name (a DualShock, a multi-player adapter), if the engine offers it.
    for (unsigned p = 0; p < 4; p++) {
        unsigned dev = RETRO_DEVICE_JOYPAD;
        if (!deviceHints[p].empty() && p < portTypes.size()) for (auto& t : portTypes[p]) {
            std::string d = t.first; for (auto& ch : d) ch = (char)tolower(ch);
            if (d.find(deviceHints[p]) != std::string::npos) { dev = t.second; break; }
        }
        core.set_controller_port_device(p, dev);
    }
    if (hw.on) {
        makeHwFbo(std::max(av.geometry.max_width, 640u), std::max(av.geometry.max_height, 480u));
        if (hw.cb.context_reset) hw.cb.context_reset();
    }
    startAudio();
    lastTick = std::chrono::steady_clock::now();
    acc = 0;
    return "";
}

void step(double dt) {
    if (!gameLoaded) { draw(); return; }
    keepAudio(dt);
    const double real = dt;
    if (dt > 0.25) dt = 0.25;
    if (!pendingState.empty()) {
        if (core.unserialize(pendingState.data(), pendingState.size())) { pendingState.clear(); pendingState.shrink_to_fit(); loadResult.store(1); dropQueuedAudio(); }
        else if (!paused && (pendingLeft -= real) <= 0) { pendingState.clear(); pendingState.shrink_to_fit(); loadResult.store(-2); }
    }
    if (!paused) {
        double fps = av.timing.fps > 1 ? av.timing.fps : 60.0;
        if (rewinding) {
            // By the clock, not the display: states are [interval] frames apart, so that many frames' time per step.
            rwAcc += dt * fps / rw.interval;
            int steps = std::min((int)rwAcc, 2); rwAcc -= steps; if (rwAcc > 2) rwAcc = 0;
            bool any = false;
            for (int i = 0; i < steps; i++) any |= rewindStep();
            if (any) { discardAudio = true; core.run(); discardAudio = false; }
            acc = 0; ffAcc = 0;
        } else if (ffSpeed > 1) {
            // Fast-forward runs [ffSpeed] times the game's own rate whatever the TV refreshes at, with a cap per refresh.
            ffAcc += dt * fps * ffSpeed;
            int n = (int)ffAcc; int cap = ffSpeed * 3;
            if (n > cap) { n = cap; ffAcc = 0; } else ffAcc -= n;
            for (int i = 0; i < n; i++) { runFrame(); rewindCapture(); }
            acc = 0; rwAcc = 0;
        } else {
            acc += dt * fps;
            int n = (int)acc;
            // Displays a touch faster or slower than the game: allow a frame either way, never a burst (a TV left at
            // 24 or 25 Hz needs three per refresh to keep up). After a stall, what couldn't be caught up is dropped
            // (keeping the remainder never below zero, so the next frame still runs).
            const int most = std::max(2, (int)std::ceil(fps / displayHz));
            if (n > most) { n = most; acc = 0; } else acc -= n;
            for (int i = 0; i < n; i++) { runFrame(); rewindCapture(); }
            ffAcc = 0; rwAcc = 0;
        }
    }
    draw();
#ifndef __ANDROID__
    drainAudio();
#endif
}

/** One display refresh: run as many frames as the clock says, then draw. */
void frame() {
    auto now = std::chrono::steady_clock::now();
    double dt = std::chrono::duration<double>(now - lastTick).count();
    lastTick = now;
    step(dt);
}

void setButtons(int port, int mask) { if (port >= 0 && port < 4) buttons[port].store((uint32_t)mask); }
void setAxis(int port, int axis, int value) { if (port >= 0 && port < 4 && axis >= 0 && axis < 4) axes[port][axis].store((int16_t)value); }
/** A typing key: kept as held (for engines that poll the keyboard) and passed on (for engines that listen). */
void key(bool down, int retroKey, int ch, int mods) {
    if (retroKey > 0 && (unsigned)retroKey < KEYS) keyDown[retroKey].store(down);
    if (keyboardCb) keyboardCb(down, (unsigned)retroKey, (uint32_t)ch, (uint16_t)mods);
}
/** Lets go of every typing key still held (focus lost, pause menu, Home). */
void releaseKeys() {
    for (unsigned k = 1; k < KEYS; k++) if (keyDown[k].exchange(false) && keyboardCb) keyboardCb(false, k, 0, 0);
}
void setPaused(bool p) { paused = p; muted.store(p); if (!p) lastTick = std::chrono::steady_clock::now(); }
void setFastForward(int speed) { ffSpeed = speed < 1 ? 1 : speed; ffAcc = 0; }
void setRewinding(bool r) { bool now = r && rw.enabled; if (now != rewinding) dropQueuedAudio(); rewinding = now; rwAcc = 0; }
void setDisplayRate(double hz) { if (hz > 20 && hz < 400) displayHz = hz; }
/** The controller type for one port (0 to 3), by part of the engine's own name for it, in lower case. */
void setDeviceHint(int port, const std::string& h) { if (port >= 0 && port < 4) deviceHints[port] = h; }
/** The game has gone into the background (or come back): the sound output is given up, not just silent. */
void background(bool away) { if (away) stopAudio(); else if (gameLoaded) startAudio(); }
void configure(int lk, bool rewind, bool ahead, float aspect) {
    look = lk; userAspect = aspect; runAhead = ahead;
    if (rw.enabled != rewind) { rw.enabled = rewind; clearRewind(); }
}
/** Restart: a new timeline, so nothing from the old one (a waiting restore, rewind history, queued sound) carries over. */
void reset() {
    if (!gameLoaded) return;
    pendingState.clear(); pendingState.shrink_to_fit(); loadResult.store(0);
    core.reset();
    clearRewind(); dropQueuedAudio();
}

bool saveState(std::vector<uint8_t>& out) {
    if (!gameLoaded) return false;
    size_t n = core.serialize_size();
    if (!n) return false;
    out.resize(n);
    return core.serialize(out.data(), n);
}

/**
 * Puts a saved game in. 1 = in, -1 = the engine refused it, 2 = waiting for the engine to finish starting (watch
 * [loadResult], which ends as 1, -1 or, when the engine never finished starting in time, -2).
 * A new load always replaces one still waiting, so an older choice can never land on top of a newer one.
 */
int loadState(const uint8_t* data, size_t n) {
    if (!gameLoaded) return -1;
    pendingState.clear(); pendingState.shrink_to_fit(); loadResult.store(0);
    // A frame first, so engines that clear their buffers when a game opens are fully up before the state goes in.
    if (!haveFrame) { discardAudio = true; core.run(); discardAudio = false; }
    bool ok = core.unserialize(data, n);
    if (ok) { clearRewind(); dropQueuedAudio(); loadResult.store(1); return 1; }
    if (!haveFrame) {
        // Some engines (PSP) finish starting the game over the first few seconds; try again each frame until then.
        pendingState.assign(data, data + n); pendingLeft = PENDING_LIMIT;
        loadResult.store(2);
        return 2;
    }
    loadResult.store(-1);
    return -1;
}

bool getMemory(unsigned id, std::vector<uint8_t>& out) {
    if (!gameLoaded) return false;
    void* d = core.get_memory_data(id); size_t n = core.get_memory_size(id);
    if (!d || !n) return false;
    out.assign((uint8_t*)d, (uint8_t*)d + n);
    return true;
}
bool getSram(std::vector<uint8_t>& out) { return getMemory(RETRO_MEMORY_SAVE_RAM, out); }

/**
 * Puts saved memory back (in-game saves, a cartridge's clock). 1 = in, 0 = this game has none, -1 = refused.
 * An in-game save is allowed to be shorter than the memory: Genesis Plus GX and mGBA report their largest size until
 * the game has run, then the real one, so the file they gave us is smaller than what they ask for at the start. The
 * rest is filled with 0xFF, which is what unwritten cartridge memory reads as. Files are only ever swapped in whole
 * (Saves.writeSafely), so a short one isn't a cut-off one. A clock has one fixed size and must be complete.
 */
int setMemory(unsigned id, const uint8_t* data, size_t len) {
    if (!gameLoaded) return 0;
    void* d = core.get_memory_data(id); size_t n = core.get_memory_size(id);
    if (!d || !n) return 0;
    if (!len) return -1;
    if (len < n) {
        if (id != RETRO_MEMORY_SAVE_RAM) return -1;
        memset(d, 0xFF, n);
    }
    memcpy(d, data, std::min(n, len));
    return 1;
}
int setSram(const uint8_t* data, size_t len) { return setMemory(RETRO_MEMORY_SAVE_RAM, data, len); }

/** The picture on screen now as ARGB pixels. */
bool screenshot(std::vector<uint32_t>& out, unsigned& w, unsigned& h) {
    if (!haveFrame || frameW == 0) return false;
    w = frameW; h = frameH;
    std::vector<uint32_t> px((size_t)w * h);
    if (frameFromHw) {
        glBindFramebuffer(GL_FRAMEBUFFER, hw.fbo);
        glReadPixels(0, 0, (GLsizei)w, (GLsizei)h, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        if (hw.cb.bottom_left_origin) for (unsigned y = 0; y < h / 2; y++) std::swap_ranges(px.begin() + y * w, px.begin() + (y + 1) * w, px.begin() + (h - 1 - y) * w);
    } else {
        if (lastFrame.size() < px.size()) return false;
        std::copy(lastFrame.begin(), lastFrame.begin() + px.size(), px.begin());
    }
    for (auto& c : px) c = 0xFF000000u | ((c & 0xFF) << 16) | (c & 0xFF00) | ((c >> 16) & 0xFF);
    // Pictures (pause menu, save slots) turned the same way as the screen.
    unsigned r = rotation & 3;
    if (r == 0) { out.swap(px); return true; }
    unsigned ow = (r & 1) ? h : w, oh = (r & 1) ? w : h;
    out.assign((size_t)ow * oh, 0);
    for (unsigned y = 0; y < h; y++) for (unsigned x = 0; x < w; x++) {
        unsigned nx, ny;
        if (r == 1) { nx = y; ny = w - 1 - x; }            // 90 anticlockwise
        else if (r == 2) { nx = w - 1 - x; ny = h - 1 - y; }
        else { nx = h - 1 - y; ny = x; }                    // 270 anticlockwise
        out[(size_t)ny * ow + nx] = px[(size_t)y * w + x];
    }
    w = ow; h = oh;
    return true;
}

int discCount() { return haveDisk && disk.get_num_images ? (int)disk.get_num_images() : 0; }
int discIndex() { return haveDisk && disk.get_image_index ? (int)disk.get_image_index() : 0; }
/** Open the tray, swap, close it. Only true when every step worked and the engine reports the disc asked for. */
bool setDisc(int i) {
    if (!haveDisk || !disk.set_eject_state || !disk.set_image_index) return false;
    if (disk.get_eject_state && disk.get_eject_state()) { /* already open */ }
    else if (!disk.set_eject_state(true)) return false;
    bool swapped = disk.set_image_index((unsigned)i);
    bool closed = disk.set_eject_state(false);
    if (!swapped || !closed) return false;
    return !disk.get_image_index || (int)disk.get_image_index() == i;
}
/** The next message for the player, or empty. */
std::string message() { std::lock_guard<std::mutex> g(msgLock); if (messages.empty()) return ""; auto m = messages.front(); messages.pop_front(); return m; }
int lastLoad() { return loadResult.load(); }
double fps() { return av.timing.fps; }
bool usesGpu() { return hw.on; }
int64_t audioQueued() { return rHead.load(); }

void close() {
    stopAudio();
    if (gameLoaded) { if (hw.on && hw.cb.context_destroy) hw.cb.context_destroy(); core.unload_game(); gameLoaded = false; }
    if (loaded) { core.deinit(); loaded = false; }
    // Nothing of this game is left for the next one.
    pendingState.clear(); loadResult.store(0); clearRewind();
    haveFrame = false; frameW = frameH = 0; frameFromHw = false; hw = HW{}; rotation = 0; av = {};
    keyboardCb = nullptr; haveDisk = false; disk = Disk{}; portTypes.clear(); optionDefaults.clear(); optionsChanged = true;
    pixFmt = RETRO_PIXEL_FORMAT_0RGB1555; paused = false; rewinding = false; ffSpeed = 1;
}

} // namespace host

#ifdef __ANDROID__
// ================================================================== JNI
namespace {
/** Java text as ordinary UTF-8. (GetStringUTFChars writes emoji its own way, which no file name on a drive matches.) */
std::string jstr(JNIEnv* e, jstring s) {
    if (!s) return "";
    jsize n = e->GetStringLength(s); std::vector<jchar> u((size_t)n + 1); e->GetStringRegion(s, 0, n, u.data());
    std::string r;
    for (jsize i = 0; i < n; i++) {
        uint32_t c = u[i];
        if (c >= 0xD800 && c < 0xDC00 && i + 1 < n && u[i + 1] >= 0xDC00 && u[i + 1] < 0xE000) c = 0x10000 + ((c - 0xD800) << 10) + (u[++i] - 0xDC00);
        if (c < 0x80) r += (char)c;
        else if (c < 0x800) { r += (char)(0xC0 | c >> 6); r += (char)(0x80 | (c & 63)); }
        else if (c < 0x10000) { r += (char)(0xE0 | c >> 12); r += (char)(0x80 | (c >> 6 & 63)); r += (char)(0x80 | (c & 63)); }
        else { r += (char)(0xF0 | c >> 18); r += (char)(0x80 | (c >> 12 & 63)); r += (char)(0x80 | (c >> 6 & 63)); r += (char)(0x80 | (c & 63)); }
    }
    return r;
}
/** Text from an engine as Java text, whatever bytes are in it (anything that isn't UTF-8 becomes a question mark). */
jstring text(JNIEnv* e, const std::string& s) {
    std::vector<jchar> u;
    for (size_t i = 0; i < s.size();) {
        auto b = (uint8_t)s[i]; int more = b < 0x80 ? 0 : (b >> 5) == 6 ? 1 : (b >> 4) == 14 ? 2 : (b >> 3) == 30 ? 3 : -1;
        uint32_t c = more == 1 ? b & 31 : more == 2 ? b & 15 : more == 3 ? b & 7 : b;
        bool good = more >= 0 && i + (size_t)more < s.size();
        for (int k = 1; good && k <= more; k++) { auto x = (uint8_t)s[i + (size_t)k]; if ((x & 0xC0) != 0x80) good = false; c = c << 6 | (x & 63); }
        if (!good) { u.push_back('?'); i++; continue; }
        i += (size_t)more + 1;
        if (c >= 0x10000) { c -= 0x10000; u.push_back((jchar)(0xD800 + (c >> 10))); u.push_back((jchar)(0xDC00 + (c & 0x3FF))); } else u.push_back((jchar)c);
    }
    return e->NewString(u.data(), (jsize)u.size());
}
jbyteArray bytes(JNIEnv* e, const std::vector<uint8_t>& v) { jbyteArray a = e->NewByteArray((jsize)v.size()); e->SetByteArrayRegion(a, 0, (jsize)v.size(), (const jbyte*)v.data()); return a; }
std::vector<uint8_t> vec(JNIEnv* e, jbyteArray a) { std::vector<uint8_t> v((size_t)e->GetArrayLength(a)); e->GetByteArrayRegion(a, 0, (jsize)v.size(), (jbyte*)v.data()); return v; }
}
#define FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_uk_jj_torusretrotv_emu_Native_##name
FN(jint, version)(JNIEnv*, jclass) { return 4; }
FN(jboolean, open)(JNIEnv* e, jclass, jstring core, jstring sys, jstring save, jobjectArray keys, jobjectArray vals) {
    std::map<std::string, std::string> o;
    for (jsize i = 0; i < e->GetArrayLength(keys); i++) o[jstr(e, (jstring)e->GetObjectArrayElement(keys, i))] = jstr(e, (jstring)e->GetObjectArrayElement(vals, i));
    return host::open(jstr(e, core), jstr(e, sys), jstr(e, save), o);
}
FN(void, glInit)(JNIEnv*, jclass) { host::glInit(); }
FN(void, resize)(JNIEnv*, jclass, jint w, jint h) { host::resize(w, h); }
FN(jstring, load)(JNIEnv* e, jclass, jstring p) { auto r = host::load(jstr(e, p)); return r.empty() ? nullptr : text(e, r); }
FN(void, frame)(JNIEnv*, jclass) { host::frame(); }
FN(void, setButtons)(JNIEnv*, jclass, jint p, jint m) { host::setButtons(p, m); }
FN(void, setAxis)(JNIEnv*, jclass, jint p, jint a, jint v) { host::setAxis(p, a, v); }
FN(void, key)(JNIEnv*, jclass, jboolean d, jint k, jint c, jint m) { host::key(d, k, c, m); }
FN(void, releaseKeys)(JNIEnv*, jclass) { host::releaseKeys(); }
FN(void, setPaused)(JNIEnv*, jclass, jboolean p) { host::setPaused(p); }
FN(void, setFastForward)(JNIEnv*, jclass, jint s) { host::setFastForward(s); }
FN(void, setRewinding)(JNIEnv*, jclass, jboolean r) { host::setRewinding(r); }
FN(void, configure)(JNIEnv*, jclass, jint l, jboolean r, jboolean a, jfloat asp) { host::configure(l, r, a, asp); }
FN(void, reset)(JNIEnv*, jclass) { host::reset(); }
FN(jbyteArray, saveState)(JNIEnv* e, jclass) { std::vector<uint8_t> v; return host::saveState(v) ? bytes(e, v) : nullptr; }
FN(jint, loadState)(JNIEnv* e, jclass, jbyteArray a) { if (!a) return -1; auto v = vec(e, a); return host::loadState(v.data(), v.size()); }
FN(jint, lastLoad)(JNIEnv*, jclass) { return host::lastLoad(); }
FN(jbyteArray, getSram)(JNIEnv* e, jclass) { std::vector<uint8_t> v; return host::getSram(v) ? bytes(e, v) : nullptr; }
FN(jint, setSram)(JNIEnv* e, jclass, jbyteArray a) { if (!a) return 0; auto v = vec(e, a); return host::setSram(v.data(), v.size()); }
FN(jbyteArray, getMemory)(JNIEnv* e, jclass, jint id) { std::vector<uint8_t> v; return host::getMemory((unsigned)id, v) ? bytes(e, v) : nullptr; }
FN(jint, setMemory)(JNIEnv* e, jclass, jint id, jbyteArray a) { if (!a) return 0; auto v = vec(e, a); return host::setMemory((unsigned)id, v.data(), v.size()); }
FN(jintArray, screenshot)(JNIEnv* e, jclass) {
    std::vector<uint32_t> px; unsigned w = 0, h = 0;
    if (!host::screenshot(px, w, h)) return nullptr;
    px.push_back(w); px.push_back(h);
    jintArray a = e->NewIntArray((jsize)px.size());
    e->SetIntArrayRegion(a, 0, (jsize)px.size(), (const jint*)px.data());
    return a;
}
FN(jint, discCount)(JNIEnv*, jclass) { return host::discCount(); }
FN(jint, discIndex)(JNIEnv*, jclass) { return host::discIndex(); }
FN(jboolean, setDisc)(JNIEnv*, jclass, jint i) { return host::setDisc(i); }
FN(jfloat, fps)(JNIEnv*, jclass) { return (jfloat)host::fps(); }
FN(void, setDisplayRate)(JNIEnv*, jclass, jfloat hz) { host::setDisplayRate(hz); }
FN(void, setDeviceHint)(JNIEnv* e, jclass, jint p, jstring h) { host::setDeviceHint(p, jstr(e, h)); }
FN(void, background)(JNIEnv*, jclass, jboolean away) { host::background(away); }
FN(jstring, message)(JNIEnv* e, jclass) { auto m = host::message(); return m.empty() ? nullptr : text(e, m); }
FN(void, close)(JNIEnv*, jclass) { host::close(); }
#endif
