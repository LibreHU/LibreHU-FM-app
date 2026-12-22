// SPDX-License-Identifier: AGPL-3.0-or-later
// org.librehu.dab.rtlsdr.HdNative. Handles are HdReceiver pointers; the Kotlin side never calls after close().
#include <jni.h>
#include <algorithm>
#include "hd_receiver.h"

using rtldab::HdReceiver;

namespace {
HdReceiver* receiver(jlong handle) { return reinterpret_cast<HdReceiver*>((uintptr_t)handle); }
}  // namespace

#define HD_JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_org_librehu_dab_rtlsdr_HdNative_##name

/** The handle; 0: failed, -1: not a dongle this driver can use. */
HD_JNI(jlong, open)(JNIEnv*, jobject, jint fd) {
    bool unsupported;
    auto r = HdReceiver::open(fd, &unsupported);
    if (!r) return unsupported ? -1 : 0;
    return (jlong)reinterpret_cast<uintptr_t>(r.release());
}
HD_JNI(void, close)(JNIEnv*, jobject, jlong handle) { delete receiver(handle); }
HD_JNI(jstring, description)(JNIEnv* env, jobject, jlong handle) {
    // from the dongle's own USB strings: only plain characters may reach NewStringUTF
    std::string s = receiver(handle)->description();
    std::replace_if(s.begin(), s.end(), [](char c) { return c < ' ' || c > '~'; }, '?');
    return env->NewStringUTF(s.c_str());
}
HD_JNI(jboolean, tune)(JNIEnv*, jobject, jlong handle, jint khz) { return receiver(handle)->tune(khz); }
HD_JNI(void, pause)(JNIEnv*, jobject, jlong handle) { receiver(handle)->pause(); }
HD_JNI(void, play)(JNIEnv*, jobject, jlong handle, jint program) { receiver(handle)->play(program); }
HD_JNI(jboolean, await)(JNIEnv*, jobject, jlong handle, jint timeoutMs) { return receiver(handle)->wait(timeoutMs); }
/** Whole lines (HdReceiver::readEvents), as bytes: the text is the station's, not always valid UTF-8. */
HD_JNI(jint, events)(JNIEnv* env, jobject, jlong handle, jbyteArray out) {
    uint8_t data[8192];
    const int n = receiver(handle)->readEvents(data, std::min<int>(env->GetArrayLength(out), sizeof data));
    if (n > 0) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte*>(data));
    return n;
}
/** Sound as bytes, little endian: 44.1 kHz, stereo, 16 bits. */
HD_JNI(jint, audio)(JNIEnv* env, jobject, jlong handle, jbyteArray out) {
    int16_t data[8192];
    const int n = 2 * receiver(handle)->readAudio(data, std::min<int>(env->GetArrayLength(out) / 2, 8192));
    if (n > 0) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte*>(data));
    return n;
}
/** [0] synced, [1] MER of the lower and [2] of the upper sideband in 0.1 dB, [3] wrong bits per 100 000, [4] overruns. */
HD_JNI(void, signal)(JNIEnv* env, jobject, jlong handle, jintArray out) {
    const HdReceiver::Signal s = receiver(handle)->signal();
    const jint v[5] = {s.synced, (jint)(s.merLower * 10), (jint)(s.merUpper * 10), (jint)(s.ber * 1e5f), s.overruns};
    if (env->GetArrayLength(out) >= 5) env->SetIntArrayRegion(out, 0, 5, v);
}
