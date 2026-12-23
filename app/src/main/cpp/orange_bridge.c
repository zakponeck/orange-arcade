// Orange Arcade — puente libretro propio hacia MAME 2003-Plus.
#include <jni.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdbool.h>
#include <pthread.h>

struct retro_game_info { const char* path; const void* data; size_t size; const char* meta; };
struct retro_system_info { const char* library_name; const char* library_version; const char* valid_extensions; bool need_fullpath; bool block_extract; };
struct retro_game_geometry { unsigned base_width, base_height, max_width, max_height; float aspect_ratio; };
struct retro_system_timing { double fps; double sample_rate; };
struct retro_system_av_info { struct retro_game_geometry geometry; struct retro_system_timing timing; };
struct retro_variable { const char* key; const char* value; };

#define ENV_GET_CAN_DUPE 3
#define ENV_GET_SYSTEM_DIRECTORY 9
#define ENV_SET_PIXEL_FORMAT 10
#define ENV_GET_VARIABLE 15
#define ENV_GET_VARIABLE_UPDATE 17
#define ENV_GET_CORE_ASSETS_DIRECTORY 30
#define ENV_GET_SAVE_DIRECTORY 31
#define ENV_GET_LANGUAGE 39
#define ENV_GET_CORE_OPTIONS_VERSION 53

typedef bool (*env_t)(unsigned, void*);
typedef void (*video_t)(const void*, unsigned, unsigned, size_t);
typedef void (*audio_t)(int16_t, int16_t);
typedef size_t (*audio_batch_t)(const int16_t*, size_t);
typedef void (*poll_t)(void);
typedef int16_t (*state_t)(unsigned, unsigned, unsigned, unsigned);

static void* handle = NULL;
static struct {
    void (*set_environment)(env_t); void (*set_video_refresh)(video_t);
    void (*set_audio_sample)(audio_t); void (*set_audio_sample_batch)(audio_batch_t);
    void (*set_input_poll)(poll_t); void (*set_input_state)(state_t);
    void (*init)(void); void (*deinit)(void);
    void (*get_system_av_info)(struct retro_system_av_info*);
    void (*set_controller_port_device)(unsigned, unsigned);
    void (*reset)(void); void (*run)(void);
    size_t (*serialize_size)(void); bool (*serialize)(void*, size_t);
    bool (*unserialize)(const void*, size_t);
    bool (*load_game)(const struct retro_game_info*); void (*unload_game)(void);
    void* (*get_memory_data)(unsigned); size_t (*get_memory_size)(unsigned);
    void (*cheat_reset)(void); void (*cheat_set)(unsigned, bool, const char*);
} R;

#define MAX_W 1024
#define MAX_H 768
static uint16_t framebuf[MAX_W * MAX_H];
static unsigned frame_w = 256, frame_h = 240, pixel_format = 2;
static volatile int buttons[4][16]; // puerto 0 = P1, puerto 1 = P2 (multijugador WiFi)
static volatile int analog_state[4][2][2]; // [puerto][stick][eje] -32768..32767 (volante)
static volatile int mouse_delta[4][2]; static volatile int mouse_btn[4][2];
static volatile int gun_pos[4][2]; static volatile int gun_trigger[4];
static char system_dir[1024] = "", save_dir[1024] = "";
static char opt_keys[16][128]; static char opt_vals[16][128]; static int opt_count = 0;
static double sample_rate = 48000;

#define AUDIO_CAP (65536 * 2)
static int16_t audio_buf[AUDIO_CAP];
static volatile size_t audio_head = 0, audio_tail = 0;
static pthread_mutex_t audio_lock = PTHREAD_MUTEX_INITIALIZER;

static bool env_cb(unsigned cmd, void* data) {
    switch (cmd) {
        case ENV_SET_PIXEL_FORMAT: pixel_format = *(unsigned*)data; return pixel_format <= 2;
        case ENV_GET_SYSTEM_DIRECTORY: case ENV_GET_CORE_ASSETS_DIRECTORY:
            *(const char**)data = system_dir; return true;
        case ENV_GET_SAVE_DIRECTORY: *(const char**)data = save_dir; return true;
        case ENV_GET_VARIABLE: {
            struct retro_variable* v = (struct retro_variable*)data;
            // Sin avisos de copyright al cargar y cheats de cheat.dat activos
            if (v->key && (!strcmp(v->key,"mame2003-plus_skip_disclaimer") ||
                           !strcmp(v->key,"mame2003-plus_skip_warnings") ||
                           !strcmp(v->key,"mame2003-plus_cheat_input_ports")))
                { v->value = "enabled"; return true; }
            for (int i = 0; i < opt_count; i++)
                if (v->key && !strcmp(v->key, opt_keys[i])) { v->value = opt_vals[i]; return true; }
            v->value = NULL; return false; }
        case ENV_GET_VARIABLE_UPDATE: *(bool*)data = false; return true;
        case ENV_GET_CAN_DUPE: *(bool*)data = true; return true;
        case ENV_GET_CORE_OPTIONS_VERSION: *(unsigned*)data = 0; return true;
        case ENV_GET_LANGUAGE: *(unsigned*)data = 0; return true;
        default: return false;
    }
}
static uint16_t to565(uint32_t px) {
    if (pixel_format == 2) return (uint16_t)px;
    if (pixel_format == 1) { // XRGB8888
        unsigned r = (px >> 16) & 255, g = (px >> 8) & 255, b = px & 255;
        return (uint16_t)(((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3));
    }
    // 0RGB1555
    unsigned r = (px >> 10) & 31, g = (px >> 5) & 31, b = px & 31;
    return (uint16_t)((r << 11) | ((g << 1) << 5) | b);
}
static void video_cb(const void* data, unsigned w, unsigned h, size_t pitch) {
    if (!data || !w || !h) return;
    if (w > MAX_W) w = MAX_W;
    if (h > MAX_H) h = MAX_H;
    frame_w = w; frame_h = h;
    for (unsigned y = 0; y < h; y++) {
        const uint8_t* row = (const uint8_t*)data + y * pitch;
        for (unsigned x = 0; x < w; x++) {
            uint32_t px = (pixel_format == 1) ? ((const uint32_t*)row)[x] : ((const uint16_t*)row)[x];
            framebuf[y * w + x] = to565(px);
        }
    }
}
static void audio_push(int16_t l, int16_t r) {
    pthread_mutex_lock(&audio_lock);
    size_t next = (audio_head + 2) % AUDIO_CAP;
    if (next != audio_tail) {
        audio_buf[audio_head] = l; audio_buf[audio_head + 1] = r;
        audio_head = next;
    }
    pthread_mutex_unlock(&audio_lock);
}
static void audio_cb(int16_t l, int16_t r) { audio_push(l, r); }
static size_t audio_batch_cb(const int16_t* data, size_t frames) {
    for (size_t i = 0; i < frames; i++) audio_push(data[i * 2], data[i * 2 + 1]);
    return frames;
}
static void poll_cb(void) {}
static int16_t state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port > 3) return 0;
    if (device == 1) return id < 16 && buttons[port][id] ? 1 : 0; // JOYPAD
    if (device == 5) { // ANALOG: index 0/1 stick, id 0=X 1=Y (volante = stick izq X)
        if (index > 1 || id > 1) return 0;
        return (int16_t)analog_state[port][index][id]; }
    if (device == 2) { // MOUSE: id 0=X 1=Y (delta) 2=izq 3=der
        if (id < 2) { int v = mouse_delta[port][id]; mouse_delta[port][id] = 0; return (int16_t)v; }
        if (id < 4) return mouse_btn[port][id - 2] ? 1 : 0;
        return 0; }
    if (device == 4) { // LIGHTGUN: id 0=X 1=Y (-32768..32767) 2=gatillo 6=start 7=select
        if (id < 2) return (int16_t)gun_pos[port][id];
        if (id == 2) return gun_trigger[port] ? 1 : 0;
        if (id == 6) return buttons[port][3] ? 1 : 0;
        if (id == 7) return buttons[port][2] ? 1 : 0;
        return 0; }
    return 0;
}
#define SYM(name) do { R.name = dlsym(handle, "retro_" #name); if (!R.name) return JNI_FALSE; } while (0)

JNIEXPORT jboolean JNICALL Java_com_zakponeck_orangearcade_Native_loadCore(JNIEnv* env, jclass cls, jstring core, jstring sys, jstring save) {
    (void)cls;
    if (handle) { if (R.deinit) R.deinit(); dlclose(handle); handle = NULL; }
    const char* c = (*env)->GetStringUTFChars(env, core, NULL);
    const char* s = (*env)->GetStringUTFChars(env, sys, NULL);
    const char* v = (*env)->GetStringUTFChars(env, save, NULL);
    snprintf(system_dir, sizeof(system_dir), "%s", s ? s : "");
    snprintf(save_dir, sizeof(save_dir), "%s", v ? v : "");
    handle = dlopen(c, RTLD_NOW | RTLD_LOCAL);
    (*env)->ReleaseStringUTFChars(env, core, c);
    (*env)->ReleaseStringUTFChars(env, sys, s);
    (*env)->ReleaseStringUTFChars(env, save, v);
    if (!handle) return JNI_FALSE;
    memset(&R, 0, sizeof(R));
    SYM(set_environment); SYM(set_video_refresh); SYM(set_audio_sample);
    SYM(set_audio_sample_batch); SYM(set_input_poll); SYM(set_input_state);
    SYM(init); SYM(deinit); SYM(get_system_av_info); SYM(set_controller_port_device);
    SYM(reset); SYM(run); SYM(serialize_size); SYM(serialize); SYM(unserialize);
    SYM(load_game); SYM(unload_game); SYM(get_memory_data); SYM(get_memory_size);
    SYM(cheat_reset); SYM(cheat_set);
    R.set_environment(env_cb); R.set_video_refresh(video_cb);
    R.set_audio_sample(audio_cb); R.set_audio_sample_batch(audio_batch_cb);
    R.set_input_poll(poll_cb); R.set_input_state(state_cb);
    R.init();
    return JNI_TRUE;
}
JNIEXPORT jboolean JNICALL Java_com_zakponeck_orangearcade_Native_loadGame(JNIEnv* env, jclass cls, jstring path) {
    (void)cls; if (!handle) return JNI_FALSE;
    const char* p = (*env)->GetStringUTFChars(env, path, NULL);
    struct retro_game_info info = { p, NULL, 0, NULL };
    bool ok = R.load_game(&info);
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (ok) {
        for (unsigned i=0;i<4;i++) R.set_controller_port_device(i, 1);
        struct retro_system_av_info av; memset(&av, 0, sizeof(av));
        R.get_system_av_info(&av);
        if (av.timing.sample_rate > 8000) sample_rate = av.timing.sample_rate;
        if (av.geometry.base_width) { frame_w = av.geometry.base_width; frame_h = av.geometry.base_height; }
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_runFrame(JNIEnv* env, jclass cls) { (void)env; (void)cls; if (handle) R.run(); }
JNIEXPORT jint JNICALL Java_com_zakponeck_orangearcade_Native_copyFrame(JNIEnv* env, jclass cls, jobject buf) {
    (void)cls;
    void* dst = (*env)->GetDirectBufferAddress(env, buf);
    if (dst) memcpy(dst, framebuf, (size_t)frame_w * frame_h * 2);
    return (jint)(frame_w | (frame_h << 16));
}
JNIEXPORT jint JNICALL Java_com_zakponeck_orangearcade_Native_sampleRate(JNIEnv* env, jclass cls) { (void)env; (void)cls; return (jint)sample_rate; }
JNIEXPORT jint JNICALL Java_com_zakponeck_orangearcade_Native_drainAudio(JNIEnv* env, jclass cls, jshortArray out) {
    (void)cls;
    jsize cap = (*env)->GetArrayLength(env, out);
    int16_t tmp[8192]; int n = 0;
    pthread_mutex_lock(&audio_lock);
    while (audio_tail != audio_head && n < cap && n < 8192) {
        tmp[n++] = audio_buf[audio_tail];
        audio_tail = (audio_tail + 1) % AUDIO_CAP;
    }
    pthread_mutex_unlock(&audio_lock);
    if (n) (*env)->SetShortArrayRegion(env, out, 0, n, tmp);
    return n;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_setButton(JNIEnv* env, jclass cls, jint id, jboolean p) {
    (void)env; (void)cls; if (id >= 0 && id < 16) buttons[0][id] = p ? 1 : 0;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_setButtonPort(JNIEnv* env, jclass cls, jint port, jint id, jboolean p) {
    (void)env; (void)cls; if (port >= 0 && port < 4 && id >= 0 && id < 16) buttons[port][id] = p ? 1 : 0;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_reset(JNIEnv* env, jclass cls) { (void)env; (void)cls; if (handle) R.reset(); }
JNIEXPORT jbyteArray JNICALL Java_com_zakponeck_orangearcade_Native_serialize(JNIEnv* env, jclass cls) {
    (void)cls; if (!handle) return NULL;
    size_t size = R.serialize_size(); if (!size) return NULL;
    void* data = malloc(size); if (!data) return NULL;
    if (!R.serialize(data, size)) { free(data); return NULL; }
    jbyteArray out = (*env)->NewByteArray(env, (jsize)size);
    (*env)->SetByteArrayRegion(env, out, 0, (jsize)size, data);
    free(data); return out;
}
JNIEXPORT jboolean JNICALL Java_com_zakponeck_orangearcade_Native_unserialize(JNIEnv* env, jclass cls, jbyteArray data) {
    (void)cls; if (!handle || !data) return JNI_FALSE;
    jsize size = (*env)->GetArrayLength(env, data);
    void* buf = malloc(size); if (!buf) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, data, 0, size, buf);
    bool ok = R.unserialize(buf, size); free(buf);
    return ok ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jbyteArray JNICALL Java_com_zakponeck_orangearcade_Native_getSaveRam(JNIEnv* env, jclass cls) {
    (void)cls; if (!handle) return NULL;
    size_t size = R.get_memory_size(0); void* data = R.get_memory_data(0);
    if (!size || !data) return NULL;
    jbyteArray out = (*env)->NewByteArray(env, (jsize)size);
    (*env)->SetByteArrayRegion(env, out, 0, (jsize)size, data);
    return out;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_setSaveRam(JNIEnv* env, jclass cls, jbyteArray data) {
    (void)cls; if (!handle || !data) return;
    size_t size = R.get_memory_size(0); void* dst = R.get_memory_data(0);
    jsize n = (*env)->GetArrayLength(env, data);
    if (dst && size) (*env)->GetByteArrayRegion(env, data, 0, n < (jsize)size ? n : (jsize)size, dst);
}
JNIEXPORT jboolean JNICALL Java_com_zakponeck_orangearcade_Native_setCheat(JNIEnv* env, jclass cls, jint i, jboolean on, jstring code) {
    (void)cls; if (!handle) return JNI_FALSE;
    const char* c = (*env)->GetStringUTFChars(env, code, NULL);
    R.cheat_set((unsigned)i, on, c);
    (*env)->ReleaseStringUTFChars(env, code, c);
    return JNI_TRUE;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_resetCheats(JNIEnv* env, jclass cls) { (void)env; (void)cls; if (handle) R.cheat_reset(); }
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_setAnalog(JNIEnv* env, jclass cls, jint port, jint index, jint x, jint y) {
    (void)env; (void)cls; if (port<0||port>3||index<0||index>1) return;
    analog_state[port][index][0]=x<-32768?-32768:(x>32767?32767:x);
    analog_state[port][index][1]=y<-32768?-32768:(y>32767?32767:y);
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_setMouse(JNIEnv* env, jclass cls, jint port, jint dx, jint dy, jboolean l, jboolean r) {
    (void)env; (void)cls; if (port<0||port>3) return;
    mouse_delta[port][0]+=dx; mouse_delta[port][1]+=dy;
    mouse_btn[port][0]=l?1:0; mouse_btn[port][1]=r?1:0;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_setLightgun(JNIEnv* env, jclass cls, jint port, jint x, jint y, jboolean t) {
    (void)env; (void)cls; if (port<0||port>3) return;
    gun_pos[port][0]=x<-32768?-32768:(x>32767?32767:x);
    gun_pos[port][1]=y<-32768?-32768:(y>32767?32767:y);
    gun_trigger[port]=t?1:0;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_setControllerDevice(JNIEnv* env, jclass cls, jint port, jint device) {
    (void)env; (void)cls; if (handle && port>=0 && port<2) R.set_controller_port_device((unsigned)port,(unsigned)device);
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_setCoreOption(JNIEnv* env, jclass cls, jstring k, jstring v) {
    (void)cls; const char* ks = (*env)->GetStringUTFChars(env, k, NULL);
    const char* vs = (*env)->GetStringUTFChars(env, v, NULL);
    int slot = -1;
    for (int i = 0; i < opt_count; i++) if (!strcmp(opt_keys[i], ks)) slot = i;
    if (slot < 0 && opt_count < 16) slot = opt_count++;
    if (slot >= 0) { snprintf(opt_keys[slot],128,"%s",ks); snprintf(opt_vals[slot],128,"%s",vs); }
    (*env)->ReleaseStringUTFChars(env, k, ks); (*env)->ReleaseStringUTFChars(env, v, vs);
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangearcade_Native_unload(JNIEnv* env, jclass cls) {
    (void)env; (void)cls;
    if (handle) { R.unload_game(); R.deinit(); dlclose(handle); handle = NULL; }
    memset(buttons, 0, sizeof(buttons));
}
