#include <jni.h>
#include <climits>
#include "yuma123_mobile.h"

static JavaVM *vm;
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *jvm, void *) {
    vm = jvm;
    return JNI_VERSION_1_6;
}

// yuma123's ietf-yang-library module-set-id uses SHA-1.
extern "C" unsigned char *SHA1(const void *bytes, size_t n, unsigned char *out) {
    if (n > INT_MAX) return nullptr;
    JNIEnv *env = nullptr;
    bool attach = vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_EDETACHED;
    if (attach && vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return nullptr;
    if (!env || env->PushLocalFrame(8) != JNI_OK) {
        if (attach) vm->DetachCurrentThread();
        return nullptr;
    }
    auto cls = env->FindClass("java/security/MessageDigest");
    auto factory = env->GetStaticMethodID(cls, "getInstance", "(Ljava/lang/String;)Ljava/security/MessageDigest;");
    auto digest = env->GetMethodID(cls, "digest", "([B)[B");
    auto md = env->CallStaticObjectMethod(cls, factory, env->NewStringUTF("SHA-1"));
    auto data = env->NewByteArray(n);
    if (md && data) {
        env->SetByteArrayRegion(data, 0, n, static_cast<const jbyte *>(bytes));
        auto hash = static_cast<jbyteArray>(env->CallObjectMethod(md, digest, data));
        if (hash) env->GetByteArrayRegion(hash, 0, 20, reinterpret_cast<jbyte *>(out));
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        out = nullptr;
    }
    env->PopLocalFrame(nullptr);
    if (attach) vm->DetachCurrentThread();
    return out;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_lsi_netconfd_MainActivity_startAgent(JNIEnv *env, jobject, jstring modules, jstring dir, jstring key, jint port) {
    const char *m = env->GetStringUTFChars(modules, nullptr);
    if (!m) return -1;
    const char *d = env->GetStringUTFChars(dir, nullptr);
    const char *k = d ? env->GetStringUTFChars(key, nullptr) : nullptr;
    int result = k ? ym_start_ssh(m, d, k, port) : -1;
    if (k) env->ReleaseStringUTFChars(key, k);
    if (d) env->ReleaseStringUTFChars(dir, d);
    env->ReleaseStringUTFChars(modules, m);
    return result;
}
extern "C" JNIEXPORT void JNICALL
Java_com_lsi_netconfd_MainActivity_stopAgent(JNIEnv *, jobject) { ym_stop(); }
extern "C" JNIEXPORT jint JNICALL
Java_com_lsi_netconfd_MainActivity_agentStatus(JNIEnv *, jobject) { return ym_status(); }

extern "C" JNIEXPORT jint JNICALL
Java_com_lsi_netconfd_MainActivity_agentPort(JNIEnv *, jobject) { return ym_port(); }
extern "C" JNIEXPORT jstring JNICALL
Java_com_lsi_netconfd_MainActivity_hostFingerprint(JNIEnv *env, jobject) {
    return env->NewStringUTF(ym_fingerprint());
}
