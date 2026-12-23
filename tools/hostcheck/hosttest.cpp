// Fault tests for the game host against the fake engine. One test per run: ./hosttest <name>
#include "../../app/src/main/cpp/host.cpp"
#include <EGL/eglext.h>
#include <cassert>
static uint32_t ctr() { static auto f = (uint32_t(*)())dlsym(core.lib, "fake_counter"); return f(); }
static int fkey() { return *(int*)dlsym(core.lib, "fake_key"); }
static int fails = 0;
#define CHECK(c, ...) do { if (c) printf("PASS "); else { printf("FAIL "); fails++; } printf(__VA_ARGS__); printf("\n"); } while (0)
static void gl() {
    auto getPlat = (PFNEGLGETPLATFORMDISPLAYEXTPROC)eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDisplay d = getPlat(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr); eglInitialize(d, nullptr, nullptr); eglBindAPI(EGL_OPENGL_ES_API);
    EGLint ca[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE};
    EGLConfig cfg; EGLint n = 0; eglChooseConfig(d, ca, &cfg, 1, &n);
    EGLint cx[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE}; EGLContext c = eglCreateContext(d, cfg, EGL_NO_CONTEXT, cx);
    EGLint pa[] = {EGL_WIDTH, 320, EGL_HEIGHT, 240, EGL_NONE}; EGLSurface s = eglCreatePbufferSurface(d, cfg, pa); eglMakeCurrent(d, s, s, c);
}
static void start() { gl(); host::open("./fakecore.so", "/tmp", "/tmp", {}); host::glInit(); host::resize(320, 240); auto e = host::load("x"); assert(e.empty()); }
static std::vector<uint32_t> readTv() { std::vector<uint32_t> w(320 * 240); glReadPixels(0, 0, 320, 240, GL_RGBA, GL_UNSIGNED_BYTE, w.data()); return w; }
int main(int argc, char** argv) {
    std::string t = argv[1];
    start();
    const double f = 1.0 / 60;
    if (t == "reject") { // 003, TRT-19: a restore the engine never takes is given a minute, then reported as out of time (not as refused, not as loaded)
        std::vector<uint8_t> st(128 * 1024, 0); uint32_t v = 500; memcpy(st.data(), &v, 4);
        int r = host::loadState(st.data(), st.size());
        CHECK(r == 2, "load before first frame reports pending (%d), not success", r);
        for (int i = 0; i < 601; i++) host::step(f);
        CHECK(host::lastLoad() == 2, "still waiting after 10 seconds: lastLoad = %d (want 2)", host::lastLoad());
        host::setPaused(true); for (int i = 0; i < 6000; i++) host::step(f); host::setPaused(false);
        CHECK(host::lastLoad() == 2, "time in the pause menu doesn't count: lastLoad = %d (want 2)", host::lastLoad());
        for (int i = 0; i < 3000; i++) host::step(f);
        CHECK(host::lastLoad() == -2 && pendingState.empty(), "after a minute lastLoad = %d (want -2, out of time)", host::lastLoad());
    }
    if (t == "late") { // TRT-19: an engine that takes 900 tries (7.5 s at 120 Hz) still gets the save
        std::vector<uint8_t> st(128 * 1024, 0); uint32_t v = 5000; memcpy(st.data(), &v, 4);
        int r = host::loadState(st.data(), st.size());
        for (int i = 0; i < 1000; i++) host::step(1.0 / 120);
        CHECK(r == 2 && host::lastLoad() == 1 && ctr() >= 5000, "loaded late at 120 Hz: lastLoad = %d, counter %u", host::lastLoad(), ctr());
    }
    if (t == "slowtv") { // TRT-37: full speed on a TV left at 24 or 25 Hz, unchanged at 30, 50, 60 and 120
        for (double hz : {24.0, 25.0, 30.0, 50.0, 60.0, 120.0}) {
            host::setDisplayRate(hz); double fps = av.timing.fps > 1 ? av.timing.fps : 60; acc = 0;
            uint32_t c0 = ctr(); for (int i = 0; i < (int)hz * 4; i++) host::step(1.0 / hz);
            double got = (ctr() - c0) / 4.0;
            CHECK(std::fabs(got - fps) < 1, "%g Hz: %.1f frames a second (want %.1f)", hz, got, fps);
        }
        host::setDisplayRate(60); uint32_t c0 = ctr(); host::step(0.25); CHECK(ctr() - c0 <= 2, "a stall at 60 Hz still catches up by 2 at most (%u)", ctr() - c0);
    }
    if (t == "noaudio") { // TRT-24, TRT-23: no sound output: a few spaced tries, not one per frame; none in the background
        audioFails = true; audioBroken.store(true); int o0 = audioOpens;
        for (int i = 0; i < 300; i++) host::step(f);
        CHECK(audioOpens - o0 >= 2 && audioOpens - o0 <= 4, "%d tries in 5 seconds (first one at once)", audioOpens - o0);
        audioFails = false; for (int i = 0; i < 600; i++) host::step(f);
        CHECK(audioOpen, "sound comes back by itself");
        host::background(true); int o1 = audioOpens; bool shut = !audioOpen; for (int i = 0; i < 300; i++) host::step(f);
        CHECK(shut && audioOpens == o1, "in the background the output is closed and left alone");
        host::background(false); CHECK(audioOpen && audioOpens == o1 + 1, "back in front: sound at once");
        for (int i = 0; i < 300; i++) host::step(f);
        int o2 = audioOpens; audioBroken.store(true); host::step(f); CHECK(audioOpen && audioOpens == o2 + 1, "HDMI or Bluetooth change: reopened on the next frame");
        o2 = audioOpens; for (int i = 0; i < 300; i++) { audioBroken.store(true); host::step(f); }
        CHECK(audioOpens - o2 <= 4, "an output that breaks as soon as it opens isn't retried every frame (%d in 5 seconds)", audioOpens - o2);
    }
    if (t == "again") { // TRT-04: opening a second time closes the first engine and leaves nothing of it behind
        for (int i = 0; i < 30; i++) host::step(f);
        host::configure(0, true, false, 0); for (int i = 0; i < 60; i++) host::step(f);
        bool ok = host::open("./fakecore.so", "/tmp", "/tmp", {}); host::glInit(); auto e = host::load("x");
        CHECK(ok && e.empty() && !haveFrame && rw.frames.empty(), "opened again cleanly");
        for (int i = 0; i < 5; i++) host::step(f);
        CHECK(haveFrame && gameLoaded, "and runs");
    }
    if (t == "older") { // 004: a newer load replaces a waiting older one
        std::vector<uint8_t> a(128 * 1024, 0), b(128 * 1024, 0); uint32_t va = 55, vb = 99; memcpy(a.data(), &va, 4); memcpy(b.data(), &vb, 4);
        int ra = host::loadState(a.data(), a.size());   // first restore refused -> waiting
        int r = host::loadState(b.data(), b.size());     // B goes straight in
        for (int i = 0; i < 3; i++) host::step(f);
        CHECK(ra == 2 && r == 1 && ctr() >= 99 && ctr() < 120, "after loading B the counter is %u (from B=99, not A=55)", ctr());
        host::loadState(a.data(), a.size()); host::reset(); host::step(f);
        CHECK(pendingState.empty(), "reset leaves nothing pending");
    }
    if (t == "rewindmem") { // 021: retained memory = counted memory, under the cap
        host::configure(0, true, false, 0);
        for (int i = 0; i < 1200; i++) host::step(f);
        size_t cap = 0; for (auto& z : rw.frames) cap += z.capacity();
        CHECK(cap == rw.bytes, "counted %zu = retained %zu", rw.bytes, cap);
        CHECK(cap < (48u << 20), "retained %.2f MiB under 48 MiB (%zu states)", cap / 1048576.0, rw.frames.size());
    }
    if (t == "runahead") { // 022: refused restores don't double the game speed
        host::configure(0, false, true, 0);
        uint32_t c0 = ctr(); for (int i = 0; i < 60; i++) host::step(f);
        uint32_t d = ctr() - c0;
        CHECK(d <= 62, "60 ticks advanced %u frames (run-ahead switched itself off: %d)", d, (int)runAhead);
        auto m = host::message(); CHECK(!m.empty(), "player told: %s", m.c_str());
    }
    if (t == "rewindbad") { // 023: refused rewind doesn't move forwards; restart drops history
        host::configure(0, true, false, 0);
        for (int i = 0; i < 1200; i++) host::step(f);
        uint32_t c0 = ctr(); host::setRewinding(true); host::step(f); host::step(f);
        CHECK(ctr() <= c0, "rewind with refused restores: %u -> %u (never forwards)", c0, ctr());
        host::setRewinding(false);
    }
    if (t == "rewindreset") {
        host::configure(0, true, false, 0);
        for (int i = 0; i < 1200; i++) host::step(f);
        host::reset();
        CHECK(rw.frames.empty(), "reset clears %zu rewind states", rw.frames.size());
        host::setRewinding(true); for (int i = 0; i < 10; i++) host::step(f);
        CHECK(ctr() < 20, "rewind after restart stays in the new game (counter %u)", ctr());
    }
    if (t == "disc") { // 024/025
        int n = host::discCount();
        CHECK(n == 3, "%s disc interface: %d discs", getenv("FAKE_DISC"), n);
        CHECK(host::setDisc(2) && host::discIndex() == 2, "change to disc 3: index %d", host::discIndex());
        CHECK(!host::setDisc(7), "a disc that isn't there is refused");
    }
    if (t == "stall") { // 026
        for (int i = 0; i < 10; i++) host::step(f);
        host::step(0.05); uint32_t c0 = ctr(); host::step(f);
        CHECK(ctr() - c0 >= 1, "after a 50 ms stall the next ordinary tick runs %u frame(s)", ctr() - c0);
    }
    if (t == "ff") { // 027
        for (double hz : {30.0, 50.0, 60.0, 120.0}) {
            host::setFastForward(3); uint32_t c0 = ctr();
            for (int i = 0; i < (int)hz; i++) host::step(1.0 / hz);
            host::setFastForward(1);
            uint32_t d = ctr() - c0;
            CHECK(d >= 175 && d <= 185, "3x at %.0f Hz: %u frames in a second (want ~180)", hz, d);
        }
    }
    if (t == "shrink") { // 029
        host::configure(1, false, false, 0);
        for (int i = 0; i < 8; i++) host::step(f);
        auto w = readTv(); bool blue = false;
        for (auto c : w) { int r = c & 0xFF, g = (c >> 8) & 0xFF, b = (c >> 16) & 0xFF; if (b > r + 40 && b > 80) blue = true; }
        CHECK(!blue, "smooth picture after the frame shrank shows no old blue pixels");
        host::configure(2, false, false, 0); host::step(f); w = readTv(); blue = false;
        for (auto c : w) { int r = c & 0xFF, b = (c >> 16) & 0xFF; if (b > r + 40 && b > 80) blue = true; }
        CHECK(!blue, "TV look after the frame shrank shows no old blue pixels");
    }
    if (t == "rotate") { // 028
        host::step(f); std::vector<uint32_t> px; unsigned w, h; host::screenshot(px, w, h);
        printf("rotation %u -> screenshot %ux%u, top-left %06X\n", rotation, w, h, px[0] & 0xFFFFFF);
        uint32_t want[4] = {0xFF0000, 0x00FF00, 0xFFFF00, 0x0000FF}; // what lands top-left after 0/90/180/270 anticlockwise (ARGB, R in high byte)
        uint32_t tl = px[0] & 0xFFFFFF;
        // screenshot is ARGB: red corner = 0xFF0000
        uint32_t exp0[4] = {0xFF0000, 0x00FF00, 0xFFFF00, 0x0000FF};
        CHECK(tl == exp0[rotation & 3], "rotation %u puts the right corner top-left (%06X)", rotation, tl);
        CHECK(((rotation & 1) ? (w == 24 && h == 32) : (w == 32 && h == 24)), "size turned too");
        (void)want;
    }
    if (t == "audio") { // 030
        host::setPaused(true); for (int i = 0; i < 3; i++) host::step(f);
        host::setPaused(false); for (int i = 0; i < 5; i++) { pushAudio((const int16_t*)std::vector<int16_t>(1600, 1).data(), 800); }
        int64_t queued = rHead.load() - rTail.load();
        host::reset();
        drainAudio();
        CHECK(rTail.load() == rHead.load(), "reset dropped %lld queued frames", (long long)queued);
    }
    if (t == "keys") { // 036/038
        host::key(true, RETROK_a, 'a', 0); host::step(f);
        CHECK(fkey() == 1, "keyboard poll sees A held");
        host::releaseKeys(); host::step(f);
        CHECK(fkey() == 0, "release-all lets go of A");
    }
    if (t == "rumble") CHECK(fkey() == 0, "the engine isn't told vibration works");
    if (t == "memory") { // 032/006
        host::step(f);
        std::vector<uint8_t> r; CHECK(host::getMemory(RETRO_MEMORY_RTC, r) && r.size() == 48, "clock memory readable (%zu bytes)", r.size());
        std::vector<uint8_t> shortRtc(10, 1);
        CHECK(host::setMemory(RETRO_MEMORY_RTC, shortRtc.data(), shortRtc.size()) == -1, "a cut-off clock is refused");
        CHECK(host::setSram(nullptr, 0) == -1, "an empty in-game save is refused");
    }
    if (t == "shortsave") { // TRT-01: a save written after the game ran goes back in at the next start, although the engine asks for more
        std::vector<uint8_t> save(10); for (int i = 0; i < 10; i++) save[i] = (uint8_t)(i + 1);
        CHECK(host::setSram(save.data(), save.size()) == 1, "a save shorter than the engine's first size is loaded");
        for (int i = 0; i < 5; i++) host::step(f);
        std::vector<uint8_t> back; host::getSram(back);
        CHECK(back == save, "after 5 frames the game's memory is the file again (%zu bytes)", back.size());
    }
    if (t == "msg") { // 033
        auto a = host::message(), b = host::message();
        CHECK(a == "Firmware missing" && b.empty(), "engine notice reaches the player once (%s)", a.c_str());
    }
    host::close();
    return fails ? 1 : 0;
}
