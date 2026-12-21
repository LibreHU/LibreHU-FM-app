// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once
#include "simd.h"

namespace rtldab {

/**
 * Forward FFT of 2048 complex points (radix-4 Stockham, split real/imaginary), not normalised.
 * The inverse is the same call with real and imaginary parts swapped on both sides.
 */
class Fft2048 {
public:
    static constexpr int N = 2048;
    Fft2048();
    void run(const float* inRe, const float* inIm, float* outRe, float* outIm);

private:
    struct alignas(16) Twiddle { float r1[4], i1[4], r2[4], i2[4], r3[4], i3[4]; };
    Twiddle first_[N / 16];             // first pass: four butterflies at a time
    float later_[(128 + 32 + 8 + 2) * 6];   // other passes: one set of factors per block
    Split<N> tmp_[2];
};

}  // namespace rtldab
