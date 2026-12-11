// SPDX-License-Identifier: GPL-3.0+
// JNI for com.armsx2.translate.LocalVlm (MatePad fork on-device translator).
#include <jni.h>
#include <atomic>
#include <string>
#include <vector>

#include "qwen_translate.h"

static std::atomic<bool> g_cancel{false};

static std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

// Java strings are modified UTF-8; build the result from bytes so any Thai/emoji survives.
static jstring utf8(JNIEnv* env, const std::string& s) {
    jbyteArray bytes = env->NewByteArray((jsize)s.size());
    env->SetByteArrayRegion(bytes, 0, (jsize)s.size(), reinterpret_cast<const jbyte*>(s.data()));
    jclass strCls = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(strCls, "<init>", "([BLjava/lang/String;)V");
    jstring cs = env->NewStringUTF("UTF-8");
    auto out = (jstring)env->NewObject(strCls, ctor, bytes, cs);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(cs);
    env->DeleteLocalRef(strCls);
    return out;
}

static void throwIo(JNIEnv* env, const std::string& msg) {
    jclass ex = env->FindClass("java/io/IOException");
    if (ex) env->ThrowNew(ex, msg.c_str());
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_armsx2_translate_LocalVlm_nativeLoad(JNIEnv* env, jclass, jstring model, jstring mmproj, jint threads) {
    std::string err;
    qwenvl::Engine* e = qwenvl::load(jstr(env, model), jstr(env, mmproj), threads, err);
    if (!e) { throwIo(env, err); return 0; }
    return reinterpret_cast<jlong>(e);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_armsx2_translate_LocalVlm_nativeRun(JNIEnv* env, jclass, jlong handle, jbyteArray rgb, jint w, jint h,
                                             jstring system, jstring user, jint maxTokens) {
    g_cancel = false;
    std::vector<uint8_t> px((size_t)env->GetArrayLength(rgb));
    env->GetByteArrayRegion(rgb, 0, (jsize)px.size(), reinterpret_cast<jbyte*>(px.data()));
    if (px.size() < (size_t)w * (size_t)h * 3) { throwIo(env, "bad image"); return nullptr; }
    std::string err;
    std::string out = qwenvl::run(reinterpret_cast<qwenvl::Engine*>(handle), px.data(), w, h, jstr(env, system),
                                  jstr(env, user), maxTokens, &g_cancel, err);
    if (!err.empty()) { throwIo(env, err); return nullptr; }
    return utf8(env, out);
}

extern "C" JNIEXPORT void JNICALL
Java_com_armsx2_translate_LocalVlm_nativeCancel(JNIEnv*, jclass) { g_cancel = true; }

extern "C" JNIEXPORT void JNICALL
Java_com_armsx2_translate_LocalVlm_nativeFree(JNIEnv*, jclass, jlong handle) {
    qwenvl::unload(reinterpret_cast<qwenvl::Engine*>(handle));
}
