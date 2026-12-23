// Engine check: opens an engine through the host, runs a game, tests states, rewind, run-ahead, SRAM, and saves pictures.
#include "../../app/src/main/cpp/host.cpp"
#include <EGL/eglext.h>
#include <cstdlib>
#include <unistd.h>
static void png(const char* path, const std::vector<uint32_t>& px, unsigned w, unsigned h) {
    std::string ppm = std::string(path) + ".ppm";
    FILE* f = fopen(ppm.c_str(), "wb"); fprintf(f, "P6\n%u %u\n255\n", w, h);
    for (auto c : px) { unsigned char rgb[3] = {(unsigned char)(c >> 16), (unsigned char)(c >> 8), (unsigned char)c}; fwrite(rgb, 1, 3, f); }
    fclose(f);
}
static double variety(const std::vector<uint32_t>& px) { std::map<uint32_t,int> m; for (size_t i = 0; i < px.size(); i += 7) m[px[i]]++; return m.size(); }
int main(int argc, char** argv) {
    if (argc < 5) { fprintf(stderr, "check core game out frames [k=v...]\n"); return 2; }
    const char* corePath = argv[1]; const char* game = argv[2]; std::string out = argv[3]; int frames = atoi(argv[4]);
    std::map<std::string, std::string> opts;
    for (int i = 5; i < argc; i++) { std::string s = argv[i]; auto e = s.find('='); opts[s.substr(0, e)] = s.substr(e + 1); }
    // GL context without a window
    auto getPlat = (PFNEGLGETPLATFORMDISPLAYEXTPROC)eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDisplay d = getPlat(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr);
    if (!eglInitialize(d, nullptr, nullptr)) { fprintf(stderr, "egl init failed\n"); return 3; }
    eglBindAPI(EGL_OPENGL_ES_API);
    EGLint ca[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE};
    EGLConfig cfg; EGLint n = 0; eglChooseConfig(d, ca, &cfg, 1, &n);
    EGLint cx[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLContext c = eglCreateContext(d, n ? cfg : nullptr, EGL_NO_CONTEXT, cx);
    EGLint pa[] = {EGL_WIDTH, 1280, EGL_HEIGHT, 720, EGL_NONE};
    EGLSurface s = n ? eglCreatePbufferSurface(d, cfg, pa) : EGL_NO_SURFACE;
    if (!eglMakeCurrent(d, s, s, c)) { fprintf(stderr, "makecurrent failed %x\n", eglGetError()); return 3; }
    fprintf(stderr, "GL: %s\n", glGetString(GL_RENDERER));
    std::string sys = out + "_sys", save = out + "_save";
    system(("mkdir -p " + sys + " " + save).c_str());
    if (getenv("SYSDIR")) sys = getenv("SYSDIR");
    if (!host::open(corePath, sys, save, opts)) { printf("RESULT open FAIL\n"); return 1; }
    host::glInit(); host::resize(1280, 720);
    auto err = host::load(game);
    if (!err.empty()) { printf("RESULT load FAIL %s\n", err.c_str()); return 1; }
    int look = getenv("LOOK") ? atoi(getenv("LOOK")) : 0;
    bool wantRw = getenv("REWIND") != nullptr, ahead = getenv("AHEAD") != nullptr;
    host::configure(look, wantRw, ahead, 0);
    if (getenv("RESUME")) {
        FILE* f = fopen(getenv("RESUME"), "rb"); std::vector<uint8_t> v; if (f) { fseek(f, 0, SEEK_END); v.resize(ftell(f)); fseek(f, 0, SEEK_SET); fread(v.data(), 1, v.size(), f); fclose(f); }
        printf("resume queued %d (%zu bytes)\n", host::loadState(v.data(), v.size()), v.size());
    }
    double fps = host::fps(); printf("fps %.3f gpu %d\n", fps, host::usesGpu());
    auto t0 = std::chrono::steady_clock::now();
    for (int i = 0; i < frames; i++) { if (i % 60 == 30) host::setButtons(0, 1 << 3); if (i % 60 == 35) host::setButtons(0, 0); host::step(1.0 / fps); if (getenv("SLOW")) usleep(16000); }
    double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    printf("speed %.1f frames/s audio %lld samples (%.2fs)\n", frames / secs, (long long)host::audioQueued(), host::audioQueued() / (double)srcRate);
    std::vector<uint32_t> px; unsigned w, h;
    bool shot = host::screenshot(px, w, h);
    printf("screenshot %d %ux%u colours %.0f\n", shot, w, h, shot ? variety(px) : 0.0);
    if (shot) png((out + "_a").c_str(), px, w, h);
    // window picture (what the TV shows)
    std::vector<uint32_t> win(1280 * 720); glBindFramebuffer(GL_FRAMEBUFFER, 0); glReadPixels(0, 0, 1280, 720, GL_RGBA, GL_UNSIGNED_BYTE, win.data());
    for (auto& v : win) v = ((v & 0xFF) << 16) | (v & 0xFF00) | ((v >> 16) & 0xFF);
    std::vector<uint32_t> flip(win.size()); for (int y = 0; y < 720; y++) memcpy(&flip[y * 1280], &win[(719 - y) * 1280], 1280 * 4);
    png((out + "_tv").c_str(), flip, 1280, 720);
    // state round trip
    std::vector<uint8_t> st; bool sv = host::saveState(st);
    std::vector<uint32_t> before = px;
    for (int i = 0; i < 120; i++) { host::step(1.0 / fps); if (getenv("SLOW")) usleep(16000); }
    bool ld = sv && host::loadState(st.data(), st.size()) == 1;
    host::step(0); // redraw only
    for (int i = 0; i < 1; i++) host::step(1.0 / fps);
    std::vector<uint32_t> after; host::screenshot(after, w, h);
    std::vector<uint8_t> st2; host::saveState(st2);
    if (getenv("STATEOUT") && sv) { FILE* f = fopen(getenv("STATEOUT"), "wb"); fwrite(st.data(), 1, st.size(), f); fclose(f); }
    printf("state save %d (%zu bytes) load %d\n", sv, st.size(), ld);
    if (wantRw) {
        for (int i = 0; i < 180; i++) host::step(1.0 / fps);
        printf("rewind buffer %zu frames %zu KB\n", rw.frames.size(), rw.bytes / 1024);
        host::setRewinding(true); for (int i = 0; i < 60; i++) host::step(1.0 / fps); host::setRewinding(false);
        printf("rewind after 60 steps: %zu frames left\n", rw.frames.size());
    }
    host::setFastForward(4); auto t1 = std::chrono::steady_clock::now();
    for (int i = 0; i < 30; i++) host::step(1.0 / fps);
    host::setFastForward(1);
    printf("fast forward 120 frames in %.2fs\n", std::chrono::duration<double>(std::chrono::steady_clock::now() - t1).count());
    std::vector<uint8_t> sram; bool hasSram = host::getSram(sram); printf("sram %d %zu\n", hasSram, sram.size());
    printf("discs %d\n", host::discCount());
    host::close();
    printf("RESULT ok\n");
    return 0;
}
