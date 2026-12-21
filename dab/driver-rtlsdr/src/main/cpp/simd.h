// SPDX-License-Identifier: AGPL-3.0-or-later
// 128-bit vectors through the compiler's vector extensions: NEON on ARM, SSE on x86 (host tests), same source.
#pragma once
#include <cstdint>
#include <cstring>

namespace rtldab {

typedef float F4 __attribute__((vector_size(16)));
typedef int32_t I4 __attribute__((vector_size(16)));
typedef int16_t I8 __attribute__((vector_size(16)));
typedef uint16_t U8 __attribute__((vector_size(16)));
typedef uint8_t U8x8 __attribute__((vector_size(8)));

template <class V, class T> static inline V load(const T* p) { V v; std::memcpy(&v, p, sizeof v); return v; }
template <class V, class T> static inline void store(T* p, V v) { std::memcpy(p, &v, sizeof v); }
static inline float hsum(F4 v) { return (v[0] + v[1]) + (v[2] + v[3]); }

/** A complex vector as two float arrays, 16-byte aligned. */
template <int N> struct Split {
    alignas(16) float re[N];
    alignas(16) float im[N];
};

}  // namespace rtldab
