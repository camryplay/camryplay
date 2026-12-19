/*
 * 加解密的转接层：算法全部用系统自带的 libcrypto（BoringSSL），这里不带任何算法实现。
 * 库在运行时按名字打开、按名字找函数，缺哪个函数就报哪个，不会因为缺一个符号整个加载失败。
 * 加解密都在原地做（输出覆盖输入），每帧视频走这条路时不分配内存。
 */
#include <dlfcn.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define TAG 16
#define NONCE 12

typedef int (*aead_fn)(const void *ctx, uint8_t *out, size_t *out_len, size_t max_out, const uint8_t *nonce,
                       size_t nonce_len, const uint8_t *in, size_t in_len, const uint8_t *ad, size_t ad_len);

static const void *(*f_chacha)(void);
static int (*f_init)(void *ctx, const void *aead, const uint8_t *key, size_t key_len, size_t tag_len, void *engine);
static void (*f_cleanup)(void *ctx);
static aead_fn f_seal, f_open;
static int (*f_x25519)(uint8_t out[32], const uint8_t priv[32], const uint8_t peer[32]);
static int (*f_sign)(uint8_t *sig, const uint8_t *msg, size_t len, const uint8_t priv[64]);
static int (*f_verify)(const uint8_t *msg, size_t len, const uint8_t sig[64], const uint8_t pub[32]);
static void (*f_from_seed)(uint8_t pub[32], uint8_t priv[64], const uint8_t seed[32]); /* 可以没有 */
static void (*f_keypair)(uint8_t pub[32], uint8_t priv[64]);                            /* 可以没有 */

/* 库里的上下文结构由调用方分配，不同版本大小不同，留足。 */
typedef struct {
    _Alignas(16) uint8_t ctx[1024];
} aead_t;

/* 打开系统加密库，找齐要用的函数。成功返回 null，否则返回缺的那个名字。 */
JNIEXPORT jstring JNICALL Java_com_camry_play_carplay_Crypto_open0(JNIEnv *env, jclass c, jstring jpath) {
    (void)c;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (!path) return NULL;
    void *lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if (!lib) return (*env)->NewStringUTF(env, "libcrypto");
    const char *missing = NULL;
#define NEED(var, name) \
    if (!missing && !(*(void **)&var = dlsym(lib, name))) missing = name
    NEED(f_chacha, "EVP_aead_chacha20_poly1305");
    NEED(f_init, "EVP_AEAD_CTX_init");
    NEED(f_cleanup, "EVP_AEAD_CTX_cleanup");
    NEED(f_seal, "EVP_AEAD_CTX_seal");
    NEED(f_open, "EVP_AEAD_CTX_open");
    NEED(f_x25519, "X25519");
    NEED(f_sign, "ED25519_sign");
    NEED(f_verify, "ED25519_verify");
#undef NEED
    *(void **)&f_from_seed = dlsym(lib, "ED25519_keypair_from_seed");
    *(void **)&f_keypair = dlsym(lib, "ED25519_keypair");
    if (!missing && !f_from_seed && !f_keypair) missing = "ED25519_keypair";
    return missing ? (*env)->NewStringUTF(env, missing) : NULL;
}

JNIEXPORT jlong JNICALL Java_com_camry_play_carplay_Crypto_aeadNew(JNIEnv *env, jclass c, jbyteArray jkey) {
    (void)c;
    uint8_t key[32];
    if (!f_init || (*env)->GetArrayLength(env, jkey) != 32) return 0;
    (*env)->GetByteArrayRegion(env, jkey, 0, 32, (jbyte *)key);
    aead_t *a = NULL;
    if (posix_memalign((void **)&a, 16, sizeof *a) != 0) return 0;
    memset(a, 0, sizeof *a);
    int ok = f_init(a->ctx, f_chacha(), key, 32, TAG, NULL);
    memset(key, 0, sizeof key);
    if (!ok) {
        free(a);
        return 0;
    }
    return (jlong)(intptr_t)a;
}

JNIEXPORT void JNICALL Java_com_camry_play_carplay_Crypto_aeadFree(JNIEnv *env, jclass c, jlong h) {
    (void)env, (void)c;
    aead_t *a = (aead_t *)(intptr_t)h;
    if (!a) return;
    f_cleanup(a->ctx);
    free(a);
}

/* 在 p[0..len) 上原地加密或解密。加密后多出 16 字节校验，解密后少 16 字节。返回新长度，失败返回 -1。 */
static jint run(JNIEnv *env, int seal, jlong h, jbyteArray jnonce, jbyteArray jad, jint ad_off, jint ad_len, uint8_t *p,
                jint len, jint room) {
    aead_t *a = (aead_t *)(intptr_t)h;
    uint8_t nonce[NONCE], ad[160];
    if (!a || !p || len < 0 || (*env)->GetArrayLength(env, jnonce) != NONCE) return -1;
    if (seal ? len > room - TAG : (len < TAG || len > room)) return -1;
    if (ad_len < 0 || ad_len > (jint)sizeof ad || ad_off < 0) return -1;
    if (ad_len > 0 && (!jad || ad_len > (*env)->GetArrayLength(env, jad) - ad_off)) return -1;
    (*env)->GetByteArrayRegion(env, jnonce, 0, NONCE, (jbyte *)nonce);
    if (ad_len > 0) (*env)->GetByteArrayRegion(env, jad, ad_off, ad_len, (jbyte *)ad);
    size_t out = 0;
    int ok = (seal ? f_seal : f_open)(a->ctx, p, &out, seal ? (size_t)len + TAG : (size_t)len, nonce, NONCE, p,
                                      (size_t)len, ad, (size_t)ad_len);
    return ok ? (jint)out : -1;
}

static jint array(JNIEnv *env, int seal, jlong h, jbyteArray n, jbyteArray ad, jint ad_off, jint ad_len, jbyteArray buf,
                  jint off, jint len) {
    jint size = (*env)->GetArrayLength(env, buf);
    if (off < 0 || len < 0 || off > size || len > size - off) return -1;
    /* 这里不用「临界」取数组：中间还要调别的 JNI 函数。数组是原地改，写回一次。 */
    jbyte *p = (*env)->GetByteArrayElements(env, buf, NULL);
    if (!p) return -1;
    jint r = run(env, seal, h, n, ad, ad_off, ad_len, (uint8_t *)p + off, len, size - off);
    (*env)->ReleaseByteArrayElements(env, buf, p, r < 0 ? JNI_ABORT : 0);
    return r;
}

JNIEXPORT jint JNICALL Java_com_camry_play_carplay_Crypto_seal(JNIEnv *env, jclass c, jlong h, jbyteArray n, jbyteArray ad,
                                                               jint ad_off, jint ad_len, jbyteArray buf, jint off, jint len) {
    (void)c;
    return array(env, 1, h, n, ad, ad_off, ad_len, buf, off, len);
}

JNIEXPORT jint JNICALL Java_com_camry_play_carplay_Crypto_open(JNIEnv *env, jclass c, jlong h, jbyteArray n, jbyteArray ad,
                                                               jint ad_off, jint ad_len, jbyteArray buf, jint off, jint len) {
    (void)c;
    return array(env, 0, h, n, ad, ad_off, ad_len, buf, off, len);
}

/* 直接缓冲区上的解密：视频帧读进解码器的输入缓冲区后原地解，不经过 Java 数组。 */
JNIEXPORT jint JNICALL Java_com_camry_play_carplay_Crypto_openDirect(JNIEnv *env, jclass c, jlong h, jbyteArray n,
                                                                     jbyteArray ad, jint ad_off, jint ad_len, jobject buf,
                                                                     jint off, jint len) {
    (void)c;
    uint8_t *p = (*env)->GetDirectBufferAddress(env, buf);
    jlong size = (*env)->GetDirectBufferCapacity(env, buf);
    if (!p || off < 0 || len < 0 || off > size || len > size - off) return -1;
    return run(env, 0, h, n, ad, ad_off, ad_len, p + off, len, (jint)(size - off));
}

static int bytes(JNIEnv *env, jbyteArray a, uint8_t *out, jint n) {
    if (!a || (*env)->GetArrayLength(env, a) != n) return 0;
    (*env)->GetByteArrayRegion(env, a, 0, n, (jbyte *)out);
    return 1;
}

/* out = X25519(私钥, 对方公钥)。算自己的公钥时，对方公钥传基点（9 后面 31 个 0）。 */
JNIEXPORT jboolean JNICALL Java_com_camry_play_carplay_Crypto_x25519(JNIEnv *env, jclass c, jbyteArray jout, jbyteArray jpriv,
                                                                     jbyteArray jpeer) {
    (void)c;
    uint8_t priv[32], peer[32], out[32];
    if (!f_x25519 || !bytes(env, jpriv, priv, 32) || !bytes(env, jpeer, peer, 32)) return JNI_FALSE;
    if ((*env)->GetArrayLength(env, jout) != 32) return JNI_FALSE;
    int ok = f_x25519(out, priv, peer);
    memset(priv, 0, sizeof priv);
    if (!ok) return JNI_FALSE;
    (*env)->SetByteArrayRegion(env, jout, 0, 32, (jbyte *)out);
    return JNI_TRUE;
}

/* 由 32 字节种子生成签名密钥：公钥 32 字节，私钥 64 字节（种子接公钥）。 */
JNIEXPORT jboolean JNICALL Java_com_camry_play_carplay_Crypto_edKeypair(JNIEnv *env, jclass c, jbyteArray jseed,
                                                                        jbyteArray jpub, jbyteArray jpriv) {
    (void)c;
    uint8_t seed[32], pub[32], priv[64];
    if (!bytes(env, jseed, seed, 32) || (*env)->GetArrayLength(env, jpub) != 32 || (*env)->GetArrayLength(env, jpriv) != 64)
        return JNI_FALSE;
    if (f_from_seed) f_from_seed(pub, priv, seed);
    else if (f_keypair) f_keypair(pub, priv); /* 老版本没有按种子生成的函数：用库自己的随机数 */
    else return JNI_FALSE;
    (*env)->SetByteArrayRegion(env, jpub, 0, 32, (jbyte *)pub);
    (*env)->SetByteArrayRegion(env, jpriv, 0, 64, (jbyte *)priv);
    memset(seed, 0, sizeof seed);
    memset(priv, 0, sizeof priv);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_com_camry_play_carplay_Crypto_edSign(JNIEnv *env, jclass c, jbyteArray jmsg, jbyteArray jpriv,
                                                                     jbyteArray jsig) {
    (void)c;
    uint8_t priv[64], sig[64];
    if (!f_sign || !jmsg || !bytes(env, jpriv, priv, 64) || (*env)->GetArrayLength(env, jsig) != 64) return JNI_FALSE;
    jint n = (*env)->GetArrayLength(env, jmsg);
    jbyte *m = (*env)->GetByteArrayElements(env, jmsg, NULL);
    if (!m) return JNI_FALSE;
    int ok = f_sign(sig, (const uint8_t *)m, (size_t)n, priv);
    (*env)->ReleaseByteArrayElements(env, jmsg, m, JNI_ABORT);
    memset(priv, 0, sizeof priv);
    if (!ok) return JNI_FALSE;
    (*env)->SetByteArrayRegion(env, jsig, 0, 64, (jbyte *)sig);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_com_camry_play_carplay_Crypto_edVerify(JNIEnv *env, jclass c, jbyteArray jmsg, jbyteArray jsig,
                                                                       jbyteArray jpub) {
    (void)c;
    uint8_t sig[64], pub[32];
    if (!f_verify || !jmsg || !bytes(env, jsig, sig, 64) || !bytes(env, jpub, pub, 32)) return JNI_FALSE;
    jint n = (*env)->GetArrayLength(env, jmsg);
    jbyte *m = (*env)->GetByteArrayElements(env, jmsg, NULL);
    if (!m) return JNI_FALSE;
    int ok = f_verify((const uint8_t *)m, (size_t)n, sig, pub);
    (*env)->ReleaseByteArrayElements(env, jmsg, m, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}
