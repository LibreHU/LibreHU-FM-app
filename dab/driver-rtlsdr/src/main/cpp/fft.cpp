// SPDX-License-Identifier: AGPL-3.0-or-later
#include "fft.h"
#include <cmath>
#include <utility>

namespace rtldab {

Fft2048::Fft2048() {
    auto w = [](int p, int n, float* r, float* i) {
        const double a = -2.0 * M_PI * p / n;
        *r = (float)std::cos(a); *i = (float)std::sin(a);
    };
    for (int p = 0; p < N / 4; p++) {
        Twiddle& t = first_[p / 4];
        const int k = p % 4;
        w(p, N, &t.r1[k], &t.i1[k]); w(2 * p, N, &t.r2[k], &t.i2[k]); w(3 * p, N, &t.r3[k], &t.i3[k]);
    }
    float* f = later_;
    for (int n = N / 4; n >= 8; n /= 4)
        for (int p = 0; p < n / 4; p++, f += 6) { w(p, n, f, f + 1); w(2 * p, n, f + 2, f + 3); w(3 * p, n, f + 4, f + 5); }
}

void Fft2048::run(const float* xr, const float* xi, float* outRe, float* outIm) {
    // Pass 1 (stride 1): the four results of each butterfly are neighbours, hence the 4x4 transposes
    float* yr = tmp_[0].re; float* yi = tmp_[0].im;
    constexpr int M = N / 4;
    for (int p = 0; p < M; p += 4) {
        const Twiddle& t = first_[p / 4];
        const F4 ar = load<F4>(xr + p), ai = load<F4>(xi + p), br = load<F4>(xr + p + M), bi = load<F4>(xi + p + M);
        const F4 cr = load<F4>(xr + p + 2 * M), ci = load<F4>(xi + p + 2 * M);
        const F4 dr = load<F4>(xr + p + 3 * M), di = load<F4>(xi + p + 3 * M);
        const F4 sr = ar + cr, si = ai + ci, tr = ar - cr, ti = ai - ci;
        const F4 ur = br + dr, ui = bi + di, vr = br - dr, vi = bi - di;
        const F4 e1r = tr + vi, e1i = ti - vr, e2r = sr - ur, e2i = si - ui, e3r = tr - vi, e3i = ti + vr;
        const F4 w1r = load<F4>(t.r1), w1i = load<F4>(t.i1), w2r = load<F4>(t.r2), w2i = load<F4>(t.i2);
        const F4 w3r = load<F4>(t.r3), w3i = load<F4>(t.i3);
        const F4 r[4] = {sr + ur, e1r * w1r - e1i * w1i, e2r * w2r - e2i * w2i, e3r * w3r - e3i * w3i};
        const F4 i[4] = {si + ui, e1r * w1i + e1i * w1r, e2r * w2i + e2i * w2r, e3r * w3i + e3i * w3r};
        const auto transpose = [p](const F4* v, float* y) {
            const F4 a = __builtin_shufflevector(v[0], v[1], 0, 4, 1, 5), b = __builtin_shufflevector(v[0], v[1], 2, 6, 3, 7);
            const F4 c = __builtin_shufflevector(v[2], v[3], 0, 4, 1, 5), d = __builtin_shufflevector(v[2], v[3], 2, 6, 3, 7);
            store(y + 4 * p, (F4)__builtin_shufflevector(a, c, 0, 1, 4, 5));
            store(y + 4 * p + 4, (F4)__builtin_shufflevector(a, c, 2, 3, 6, 7));
            store(y + 4 * p + 8, (F4)__builtin_shufflevector(b, d, 0, 1, 4, 5));
            store(y + 4 * p + 12, (F4)__builtin_shufflevector(b, d, 2, 3, 6, 7));
        };
        transpose(r, yr); transpose(i, yi);
    }
    // Passes 2 to 5 (strides 4, 16, 64, 256)
    const float* f = later_;
    float* sr0 = tmp_[0].re; float* si0 = tmp_[0].im; float* dr0 = tmp_[1].re; float* di0 = tmp_[1].im;
    for (int n = N / 4, s = 4; n >= 8; n /= 4, s *= 4) {
        const int m = n / 4;
        for (int p = 0; p < m; p++, f += 6) {
            const float *ar_ = sr0 + s * p, *ai_ = si0 + s * p;
            float *or_ = dr0 + s * 4 * p, *oi_ = di0 + s * 4 * p;
            const F4 w1r = f[0] - F4{}, w1i = f[1] - F4{}, w2r = f[2] - F4{}, w2i = f[3] - F4{}, w3r = f[4] - F4{}, w3i = f[5] - F4{};
            const int sm = s * m;
            for (int q = 0; q < s; q += 4) {
                const F4 ar = load<F4>(ar_ + q), ai = load<F4>(ai_ + q), br = load<F4>(ar_ + q + sm), bi = load<F4>(ai_ + q + sm);
                const F4 cr = load<F4>(ar_ + q + 2 * sm), ci = load<F4>(ai_ + q + 2 * sm);
                const F4 dr = load<F4>(ar_ + q + 3 * sm), di = load<F4>(ai_ + q + 3 * sm);
                const F4 pr = ar + cr, pi = ai + ci, tr = ar - cr, ti = ai - ci;
                const F4 ur = br + dr, ui = bi + di, vr = br - dr, vi = bi - di;
                const F4 e1r = tr + vi, e1i = ti - vr, e2r = pr - ur, e2i = pi - ui, e3r = tr - vi, e3i = ti + vr;
                store(or_ + q, pr + ur); store(oi_ + q, pi + ui);
                store(or_ + q + s, e1r * w1r - e1i * w1i); store(oi_ + q + s, e1r * w1i + e1i * w1r);
                store(or_ + q + 2 * s, e2r * w2r - e2i * w2i); store(oi_ + q + 2 * s, e2r * w2i + e2i * w2r);
                store(or_ + q + 3 * s, e3r * w3r - e3i * w3i); store(oi_ + q + 3 * s, e3r * w3i + e3i * w3r);
            }
        }
        std::swap(sr0, dr0); std::swap(si0, di0);
    }
    // Last pass: radix 2, stride 1024
    for (int q = 0; q < N / 2; q += 4) {
        const F4 ar = load<F4>(sr0 + q), ai = load<F4>(si0 + q), br = load<F4>(sr0 + q + N / 2), bi = load<F4>(si0 + q + N / 2);
        store(outRe + q, ar + br); store(outIm + q, ai + bi);
        store(outRe + q + N / 2, ar - br); store(outIm + q + N / 2, ai - bi);
    }
}

}  // namespace rtldab
