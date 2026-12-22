// AirPlay receiver: UxPlay's library ↔ AirPlay.kt. One receiver at a time.
#include <android/log.h>
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <openssl/evp.h>
#include "dnssd.h"
#include "logger.h"
#include "raop.h"

void pk_to_base64(const unsigned char *pk, int n, char *out, int len) {
    memset(out, 0, len);
    if (len > 4 * ((n + 2) / 3)) EVP_EncodeBlock((unsigned char *) out, pk, n);
}

static JavaVM *vm;
static pthread_key_t attached;
static jobject target;
static jmethodID mVideo, mSize, mAudioFormat, mAudio, mClient, mReset, mStopped, mVolume;
static raop_t *raop;
static dnssd_t *dnssd;

static void detach(void *p) { if (p) (*vm)->DetachCurrentThread(vm); }
JNIEXPORT jint JNI_OnLoad(JavaVM *v, void *r) { vm = v; pthread_key_create(&attached, detach); return JNI_VERSION_1_6; }

/** The library calls from its own threads; each is attached once and detached when it ends. */
static JNIEnv *env(void) {
    JNIEnv *e = NULL;
    if ((*vm)->GetEnv(vm, (void **) &e, JNI_VERSION_1_6) == JNI_OK) return e;
    if ((*vm)->AttachCurrentThread(vm, &e, NULL) != JNI_OK) return NULL;
    pthread_setspecific(attached, e);
    return e;
}
static void ok(JNIEnv *e) { if ((*e)->ExceptionCheck(e)) { (*e)->ExceptionDescribe(e); (*e)->ExceptionClear(e); } }
static jbyteArray bytes(JNIEnv *e, const unsigned char *d, int n) {
    jbyteArray a = (*e)->NewByteArray(e, n);
    if (a) (*e)->SetByteArrayRegion(e, a, 0, n, (const jbyte *) d); else (*e)->ExceptionClear(e);
    return a;
}

static void video_process(void *c, raop_ntp_t *n, video_decode_struct *d) {
    JNIEnv *e = env(); jbyteArray a;
    if (!e || d->data_len <= 0 || !(a = bytes(e, d->data, d->data_len))) return;
    (*e)->CallVoidMethod(e, target, mVideo, a, (jlong) (d->ntp_time_remote / 1000)); ok(e);
    (*e)->DeleteLocalRef(e, a);
}
static void audio_process(void *c, raop_ntp_t *n, audio_decode_struct *d) {
    JNIEnv *e = env(); jbyteArray a;
    if (!e || d->data_len <= 0 || !(a = bytes(e, d->data, d->data_len))) return;
    (*e)->CallVoidMethod(e, target, mAudio, a, (jlong) (d->ntp_time_remote / 1000)); ok(e);
    (*e)->DeleteLocalRef(e, a);
}
static int video_set_codec_and_size(void *c, video_codec_t codec, unsigned short ws, unsigned short hs,
                                    unsigned short x, unsigned short y, unsigned short w, unsigned short h) {
    JNIEnv *e = env();
    if (e) { (*e)->CallVoidMethod(e, target, mSize, (jboolean) (codec == VIDEO_CODEC_H265), (jint) ws, (jint) hs, (jint) w, (jint) h); ok(e); }
    return 0;
}
static void audio_get_format(void *c, unsigned char *ct, unsigned short *spf, bool *scr, bool *media, uint64_t *f) {
    JNIEnv *e = env(); if (e) { (*e)->CallVoidMethod(e, target, mAudioFormat, (jint) *ct); ok(e); }
}
static void report_client_request(void *c, char *id, char *model, char *name, bool *admit) {
    JNIEnv *e = env(); *admit = true;
    if (!e) return;
    // Names can hold characters NewStringUTF rejects (emoji): sent as bytes.
    jbyteArray n = bytes(e, (unsigned char *) (name ? name : ""), name ? (int) strlen(name) : 0);
    jbyteArray m = bytes(e, (unsigned char *) (model ? model : ""), model ? (int) strlen(model) : 0);
    (*e)->CallVoidMethod(e, target, mClient, n, m); ok(e);
    (*e)->DeleteLocalRef(e, n); (*e)->DeleteLocalRef(e, m);
}
static void conn_reset(void *c, int why) { JNIEnv *e = env(); if (e) { (*e)->CallVoidMethod(e, target, mReset, (jint) why); ok(e); } }
static void video_reset(void *c, reset_type_t t) { JNIEnv *e = env(); if (e) { (*e)->CallVoidMethod(e, target, mStopped); ok(e); } }
static void audio_set_volume(void *c, float v) { JNIEnv *e = env(); if (e) { (*e)->CallVoidMethod(e, target, mVolume, (jfloat) v); ok(e); } }

// The library calls these without checking for NULL.
static void nop(void *c) {}
static double client_volume(void *c) { return 0.0; }
static void nop_buf(void *c, const void *b, int n) {}
static void nop_ids(void *c, const char *a, const char *b) {}
static void nop_progress(void *c, uint32_t *a, uint32_t *b, uint32_t *d) {}
static void nop_pin(void *c, char *p) {}
static void nop_register(void *c, const char *a, const char *b, const char *d) {}
static bool check_register(void *c, const char *pk) { return true; }
static const char *passwd(void *c, int *len) { *len = 0; return NULL; }
static void nop_play(void *c, const char *l, const float s) {}
static void nop_float(void *c, const float f) {}
static float zero(void *c) { return 0; }
static void nop_info(void *c, playback_info_t *p) {}
static void nop_profile(void *c, const char **p) {}
static void running(void *c, bool on) {}

static void log_cb(void *c, int level, const char *msg) {
    __android_log_write(level <= LOGGER_ERR ? ANDROID_LOG_ERROR : level <= LOGGER_WARNING ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, "CarHomeCast", msg);
}

static void stop_all(JNIEnv *e) {
    if (dnssd) { dnssd_unregister_raop(dnssd); dnssd_unregister_airplay(dnssd); }
    if (raop) { raop_destroy(raop); raop = NULL; }
    if (dnssd) { dnssd_destroy(dnssd); dnssd = NULL; }
    if (target) { (*e)->DeleteGlobalRef(e, target); target = NULL; }
}

/** 0 = running, else which step failed. */
JNIEXPORT jint JNICALL Java_com_docunest_dock_home_cast_AirPlay_start(JNIEnv *e, jobject self, jstring jname, jbyteArray jmac, jstring jid, jstring jkey, jint w, jint h) {
    if (raop) stop_all(e);
    target = (*e)->NewGlobalRef(e, self);
    jclass k = (*e)->GetObjectClass(e, self);
    mVideo = (*e)->GetMethodID(e, k, "onVideo", "([BJ)V");
    mAudio = (*e)->GetMethodID(e, k, "onAudio", "([BJ)V");
    mSize = (*e)->GetMethodID(e, k, "onSize", "(ZIIII)V");
    mAudioFormat = (*e)->GetMethodID(e, k, "onAudioFormat", "(I)V");
    mClient = (*e)->GetMethodID(e, k, "onClient", "([B[B)V");
    mReset = (*e)->GetMethodID(e, k, "onReset", "(I)V");
    mStopped = (*e)->GetMethodID(e, k, "onStopped", "()V");
    mVolume = (*e)->GetMethodID(e, k, "onVolume", "(F)V");
    if ((*e)->ExceptionCheck(e)) return 1;

    raop_callbacks_t cb; memset(&cb, 0, sizeof cb);
    cb.audio_process = audio_process; cb.video_process = video_process;
    cb.video_pause = nop; cb.video_resume = nop; cb.conn_feedback = nop;
    cb.conn_reset = conn_reset; cb.video_reset = video_reset;
    cb.video_set_codec_and_size = video_set_codec_and_size;
    cb.conn_init = nop; cb.conn_destroy = nop; cb.audio_flush = nop; cb.video_flush = nop;
    cb.audio_set_client_volume = client_volume; cb.audio_set_volume = audio_set_volume;
    cb.audio_set_metadata = nop_buf; cb.audio_set_coverart = nop_buf; cb.audio_stop_coverart_rendering = nop;
    cb.audio_remote_control_id = nop_ids; cb.audio_set_progress = nop_progress; cb.audio_get_format = audio_get_format;
    cb.mirror_video_running = running; cb.report_client_request = report_client_request;
    cb.display_pin = nop_pin; cb.register_client = nop_register; cb.check_register = check_register;
    cb.passwd = passwd; cb.export_dacp = nop_ids;
    cb.on_video_play = nop_play; cb.on_video_scrub = nop_float; cb.on_video_rate = nop_float; cb.on_video_stop = nop;
    cb.on_video_acquire_playback_info = nop_info; cb.on_video_playlist_remove = zero; cb.get_custom_profile = nop_profile;

    const char *name = (*e)->GetStringUTFChars(e, jname, NULL), *id = (*e)->GetStringUTFChars(e, jid, NULL), *key = (*e)->GetStringUTFChars(e, jkey, NULL);
    char mac[6]; (*e)->GetByteArrayRegion(e, jmac, 0, 6, (jbyte *) mac);
    int err = 0, res = 0;
    unsigned short port = 0, none[3] = {0, 0, 0};
    dnssd = dnssd_init(name, (int) strlen(name), mac, 6, 0, &err);
    if (!dnssd || err) { res = 2; goto done; }
    // UxPlay's own choice of features: mirroring and sound, no web video (0, 4), no HEVC (42).
    dnssd_set_airplay_features(dnssd, 0, 0); dnssd_set_airplay_features(dnssd, 3, 0); dnssd_set_airplay_features(dnssd, 4, 0);
    dnssd_set_airplay_features(dnssd, 8, 0); dnssd_set_airplay_features(dnssd, 42, 0);
    raop = raop_init(&cb);
    if (!raop) { res = 3; goto done; }
    raop_set_log_callback(raop, log_cb, NULL);
    raop_set_log_level(raop, LOGGER_INFO);
    if (raop_init2(raop, 1, id, key)) { free(raop); raop = NULL; res = 4; goto done; }
    raop_set_plist(raop, "width", w); raop_set_plist(raop, "height", h);
    raop_set_plist(raop, "refreshRate", 60); raop_set_plist(raop, "maxFPS", 30);
    raop_set_tcp_ports(raop, none); raop_set_udp_ports(raop, none);
    if (raop_start_httpd(raop, &port) < 0) { res = 5; goto done; }
    raop_set_port(raop, port);
    raop_set_dnssd(raop, dnssd);
    if ((err = dnssd_register_raop(dnssd, port)) || (err = dnssd_register_airplay(dnssd, port))) res = 6;
done:
    (*e)->ReleaseStringUTFChars(e, jname, name); (*e)->ReleaseStringUTFChars(e, jid, id); (*e)->ReleaseStringUTFChars(e, jkey, key);
    if (res) { __android_log_print(ANDROID_LOG_ERROR, "CarHomeCast", "start failed at step %d (%d)", res, err); stop_all(e); }
    return res;
}

JNIEXPORT void JNICALL Java_com_docunest_dock_home_cast_AirPlay_stop(JNIEnv *e, jobject self) { stop_all(e); }
