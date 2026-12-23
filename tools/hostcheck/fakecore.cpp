// A tiny libretro engine for testing the game host: its "game" is a frame counter, so every behaviour is predictable.
// FAKE_STATE=bytes (state size), FAKE_REJECT=1 (refuses every restore), FAKE_REJECT_UNTIL=n (refuses restores until frame n),
// FAKE_DISC=legacy|ext, FAKE_W/H (picture size), FAKE_SHRINK=frame (picture shrinks then), FAKE_ROT=r, FAKE_MSG=1.
#include "libretro.h"
#include <cstdlib>
#include <cstring>
#include <vector>
#include <cstdint>
static retro_environment_t env; static retro_video_refresh_t video; static retro_audio_sample_batch_t audio; static retro_input_state_t input;
static uint32_t counter = 0; static size_t stateSize = 128 * 1024; static int rejectAll = 0, rejectUntil = -1, rejectFirst = 0;
static unsigned disc = 0, ejected = 0; static int shrinkAt = -1; static unsigned W = 32, H = 24;
static uint8_t sram[64]; static uint8_t rtc[48];
static int envi(const char* k, int d) { const char* v = getenv(k); return v ? atoi(v) : d; }
extern "C" {
uint32_t fake_counter() { return counter; }
int fake_key = 0;
static bool set_eject(bool e) { ejected = e; return true; }
static bool get_eject() { return ejected; }
static unsigned get_index() { return disc; }
static bool set_index(unsigned i) { if (!ejected || i > 2) return false; disc = i; return true; }
static unsigned num_images() { return 3; }
void retro_set_environment(retro_environment_t e) { env = e; }
void retro_set_video_refresh(retro_video_refresh_t v) { video = v; }
void retro_set_audio_sample(retro_audio_sample_t) {}
void retro_set_audio_sample_batch(retro_audio_sample_batch_t a) { audio = a; }
void retro_set_input_poll(retro_input_poll_t) {}
void retro_set_input_state(retro_input_state_t i) { input = i; }
void retro_init() { stateSize = envi("FAKE_STATE", 128 * 1024); rejectAll = envi("FAKE_REJECT", 0); rejectUntil = envi("FAKE_REJECT_UNTIL", -1); rejectFirst = envi("FAKE_REJECT_FIRST", 0);
    W = envi("FAKE_W", 32); H = envi("FAKE_H", 24); shrinkAt = envi("FAKE_SHRINK", -1); }
void retro_deinit() {}
unsigned retro_api_version() { return RETRO_API_VERSION; }
void retro_get_system_info(retro_system_info* i) { memset(i, 0, sizeof *i); i->library_name = "fake"; i->need_fullpath = true; }
void retro_get_system_av_info(retro_system_av_info* a) { memset(a, 0, sizeof *a); a->timing.fps = 60; a->timing.sample_rate = 48000;
    a->geometry.base_width = W; a->geometry.base_height = H; a->geometry.max_width = W; a->geometry.max_height = H; a->geometry.aspect_ratio = 4.0f / 3.0f; }
void retro_set_controller_port_device(unsigned, unsigned) {}
void retro_reset() { counter = 0; }
void retro_run() {
    counter++;
    if (getenv("FAKE_KEYPOLL")) fake_key = input(0, RETRO_DEVICE_KEYBOARD, 0, RETROK_a);
    unsigned w = W, h = H; uint32_t colour = 0x0000FF; // blue
    if (shrinkAt >= 0 && (int)counter >= shrinkAt) { w = W / 2; h = H / 2; colour = 0xFFFFFF; }
    static std::vector<uint32_t> px; px.assign(W * H, colour);
    if (getenv("FAKE_CORNERS")) { px[0] = 0xFF0000; px[w - 1] = 0x00FF00; px[(h - 1) * W] = 0x0000FF; px[(h - 1) * W + w - 1] = 0xFFFF00; }
    if ((int)counter > envi("FAKE_NOVIDEO", 0)) video(px.data(), w, h, W * 4);
    int16_t s[1600]; for (int i = 0; i < 1600; i++) s[i] = (int16_t)(counter * 7);
    audio(s, 800);
}
size_t retro_serialize_size() { return stateSize; }
bool retro_serialize(void* d, size_t n) { memset(d, 0, n); memcpy(d, &counter, 4); return true; }
bool retro_unserialize(const void* d, size_t n) {
    if (rejectFirst > 0) { rejectFirst--; return false; }
    if (rejectAll || (int)counter < rejectUntil || n != stateSize) return false;
    memcpy(&counter, d, 4); return true;
}
void retro_cheat_reset() {} void retro_cheat_set(unsigned, bool, const char*) {}
bool retro_load_game(const retro_game_info*) {
    unsigned fmt = RETRO_PIXEL_FORMAT_XRGB8888; env(RETRO_ENVIRONMENT_SET_PIXEL_FORMAT, &fmt);
    const char* d = getenv("FAKE_DISC");
    if (d && !strcmp(d, "ext")) { retro_disk_control_ext_callback c{}; c.set_eject_state = set_eject; c.get_eject_state = get_eject; c.get_image_index = get_index;
        c.set_image_index = set_index; c.get_num_images = num_images; env(RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE, &c); }
    if (d && !strcmp(d, "legacy")) { retro_disk_control_callback c{}; c.set_eject_state = set_eject; c.get_eject_state = get_eject; c.get_image_index = get_index;
        c.set_image_index = set_index; c.get_num_images = num_images; env(RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE, &c); }
    unsigned r = envi("FAKE_ROT", 0); if (r) env(RETRO_ENVIRONMENT_SET_ROTATION, &r);
    if (getenv("FAKE_MSG")) { retro_message m{"Firmware missing", 180}; env(RETRO_ENVIRONMENT_SET_MESSAGE, &m); env(RETRO_ENVIRONMENT_SET_MESSAGE, &m); }
    retro_rumble_interface ri{}; fake_key = env(RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE, &ri) ? 100 : 0;
    return true;
}
bool retro_load_game_special(unsigned, const retro_game_info*, size_t) { return false; }
void retro_unload_game() {}
unsigned retro_get_region() { return 0; }
void* retro_get_memory_data(unsigned id) { return id == RETRO_MEMORY_SAVE_RAM ? sram : id == RETRO_MEMORY_RTC ? rtc : nullptr; }
// FAKE_TRIM=1: like Genesis Plus GX, the whole save memory until the first frame, then only up to the last byte that isn't 0xFF.
static size_t sramSize() { if (!getenv("FAKE_TRIM") || counter == 0) return sizeof sram; size_t n = sizeof sram; while (n && sram[n - 1] == 0xFF) n--; return n; }
size_t retro_get_memory_size(unsigned id) { return id == RETRO_MEMORY_SAVE_RAM ? sramSize() : id == RETRO_MEMORY_RTC ? sizeof rtc : 0; }
}
