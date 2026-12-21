// SPDX-License-Identifier: AGPL-3.0-or-later
// org.librehu.dab.rtlsdr.RtlNative. Handles are Receiver pointers; the Kotlin side calls from one thread and never
// after close().
#include <jni.h>
#include <algorithm>
#include "log.h"
#include "receiver.h"

using rtldab::Receiver;

namespace {
Receiver* receiver(jlong handle) { return reinterpret_cast<Receiver*>((uintptr_t)handle); }

/** What [read] delivers, into the array: its length, 0 when there is nothing, -1 when the dongle is gone. */
template <class F> jint fill(JNIEnv* env, jbyteArray out, F&& read) {
    uint8_t data[8192];
    const int n = read(data, std::min<int>(env->GetArrayLength(out), sizeof data));
    if (n > 0) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte*>(data));
    return n;
}
}  // namespace

#define RTL_JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_org_librehu_dab_rtlsdr_RtlNative_##name

/** The handle; 0: failed, -1: not a dongle this driver can use. */
RTL_JNI(jlong, open)(JNIEnv*, jobject, jint fd) {
    bool unsupported;
    auto r = Receiver::open(fd, &unsupported);
    if (!r) return unsupported ? -1 : 0;
    return (jlong)reinterpret_cast<uintptr_t>(r.release());
}
RTL_JNI(void, close)(JNIEnv*, jobject, jlong handle) { delete receiver(handle); }
RTL_JNI(jstring, description)(JNIEnv* env, jobject, jlong handle) {
    // from the dongle's own USB strings: only plain characters may reach NewStringUTF
    std::string s = receiver(handle)->description();
    std::replace_if(s.begin(), s.end(), [](char c) { return c < ' ' || c > '~'; }, '?');
    return env->NewStringUTF(s.c_str());
}
RTL_JNI(jstring, log)(JNIEnv* env, jobject) {
    std::string s = rtldab::takeLog();
    std::replace_if(s.begin(), s.end(), [](char c) { return c != '\n' && (c < ' ' || c > '~'); }, '?');
    return env->NewStringUTF(s.c_str());
}
/** 1 locked, 0 nothing there, -1 dongle gone. */
RTL_JNI(jint, tune)(JNIEnv*, jobject, jlong handle, jint khz, jint timeoutMs) {
    switch (receiver(handle)->tune(khz, timeoutMs)) {
        case Receiver::Tune::LOCKED: return 1;
        case Receiver::Tune::NOTHING: return 0;
        default: return -1;
    }
}
RTL_JNI(jint, readFic)(JNIEnv* env, jobject, jlong handle, jbyteArray out) {
    return fill(env, out, [&](uint8_t* p, int n) { return receiver(handle)->readFic(p, n); });
}
RTL_JNI(jint, readMsc)(JNIEnv* env, jobject, jlong handle, jbyteArray out) {
    return fill(env, out, [&](uint8_t* p, int n) { return receiver(handle)->readMsc(p, n); });
}
RTL_JNI(jboolean, startAudio)(JNIEnv*, jobject, jlong handle, jint startCu, jint sizeCu, jint option, jint level) {
    return receiver(handle)->startAudio(startCu, sizeCu, option, level);
}
RTL_JNI(void, stopAudio)(JNIEnv*, jobject, jlong handle) { receiver(handle)->stopAudio(); }
RTL_JNI(void, antennaPower)(JNIEnv*, jobject, jlong handle, jboolean on) { receiver(handle)->antennaPower(on); }
/** [0] following an ensemble, [1] wrong bits per 100 000, [2] SNR in 0.1 dB, [3] Hz off, [4] clock in 0.1 ppm, [5] gain in 0.1 dB, [6] overruns. */
RTL_JNI(void, signal)(JNIEnv* env, jobject, jlong handle, jintArray out) {
    const Receiver::Signal s = receiver(handle)->signal();
    const jint v[7] = {s.tracking, s.errors, (jint)(s.snrDb * 10), (jint)s.frequencyHz, (jint)(s.clockPpm * 10), s.gain, s.overruns};
    if (env->GetArrayLength(out) >= 7) env->SetIntArrayRegion(out, 0, 7, v);
}
