// SPDX-License-Identifier: AGPL-3.0-or-later
// org.librehu.dab.rtlsdr.PmrNative. Handles are PmrReceiver pointers; the Kotlin side never calls after close().
#include <jni.h>
#include <algorithm>
#include <cmath>
#include "pmr_receiver.h"

using rtldab::PmrReceiver;

namespace {
PmrReceiver* receiver(jlong handle) { return reinterpret_cast<PmrReceiver*>((uintptr_t)handle); }
}  // namespace

#define PMR_JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_org_librehu_dab_rtlsdr_PmrNative_##name

/** The handle; 0: failed, -1: not a dongle this driver can use. */
PMR_JNI(jlong, open)(JNIEnv*, jobject, jint fd) {
    bool unsupported;
    auto r = PmrReceiver::open(fd, &unsupported);
    if (!r) return unsupported ? -1 : 0;
    return (jlong)reinterpret_cast<uintptr_t>(r.release());
}
PMR_JNI(void, close)(JNIEnv*, jobject, jlong handle) { delete receiver(handle); }
PMR_JNI(jstring, description)(JNIEnv* env, jobject, jlong handle) {
    // from the dongle's own USB strings: only plain characters may reach NewStringUTF
    std::string s = receiver(handle)->description();
    std::replace_if(s.begin(), s.end(), [](char c) { return c < ' ' || c > '~'; }, '?');
    return env->NewStringUTF(s.c_str());
}
/** [channel]: 0..15, -1 for all; [tenths]: the frequency error found last time, 0.1 ppm. */
PMR_JNI(jboolean, play)(JNIEnv*, jobject, jlong handle, jint channel, jint tenths) { return receiver(handle)->play(channel, tenths / 10.0); }
PMR_JNI(void, pause)(JNIEnv*, jobject, jlong handle) { receiver(handle)->pause(); }
PMR_JNI(jboolean, await)(JNIEnv*, jobject, jlong handle, jint timeoutMs) { return receiver(handle)->wait(timeoutMs); }
/** Sound as bytes, little endian: 24 kHz, mono, 16 bits. */
PMR_JNI(jint, audio)(JNIEnv* env, jobject, jlong handle, jbyteArray out) {
    int16_t data[4096];
    const int n = 2 * receiver(handle)->readAudio(data, std::min<int>(env->GetArrayLength(out) / 2, 4096));
    if (n > 0) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte*>(data));
    return n;
}
/**
 * [0] listening, [1] channels somebody transmits on (bits), [2] channel heard (-1: none), [3] its signal over the noise
 * in 0.1 dB, [4] frequency error in 0.1 ppm, [5] broadcast stations it comes from, [6] overruns.
 */
PMR_JNI(void, signal)(JNIEnv* env, jobject, jlong handle, jintArray out) {
    const PmrReceiver::Signal s = receiver(handle)->signal();
    const jint v[7] = {s.listening, (jint)s.busy, s.channel, (jint)std::lround(s.snr * 10), (jint)std::lround(s.ppm * 10), s.stations, s.overruns};
    if (env->GetArrayLength(out) >= 7) env->SetIntArrayRegion(out, 0, 7, v);
}
