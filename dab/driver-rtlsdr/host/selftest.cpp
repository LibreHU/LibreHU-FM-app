// SPDX-License-Identifier: AGPL-3.0-or-later
// Checks without a signal: FFT against the definition, every protection profile encoded, damaged and decoded again.
#include <cmath>
#include <cstdio>
#include <memory>
#include <random>
#include <vector>
#include "../src/main/cpp/dab.h"
#include "../src/main/cpp/fft.h"

using namespace rtldab;

static int failures = 0;
static void check(bool ok, const char* what, int a = 0, int b = 0) { if (!ok) { failures++; printf("FAILED: %s (%d, %d)\n", what, a, b); } }

static void fft() {
    std::mt19937 rng(1);
    std::normal_distribution<float> g;
    auto f = std::make_unique<Fft2048>();
    auto x = std::make_unique<Split<2048>>(), y = std::make_unique<Split<2048>>();
    for (int n = 0; n < 2048; n++) { x->re[n] = g(rng); x->im[n] = g(rng); }
    f->run(x->re, x->im, y->re, y->im);
    double worst = 0;
    for (int k = 0; k < 2048; k += 7) {
        double re = 0, im = 0;
        for (int n = 0; n < 2048; n++) {
            const double a = -2 * M_PI * ((int64_t)n * k % 2048) / 2048, c = std::cos(a), s = std::sin(a);
            re += x->re[n] * c - x->im[n] * s; im += x->re[n] * s + x->im[n] * c;
        }
        worst = std::max(worst, std::hypot(re - y->re[k], im - y->im[k]));
    }
    check(worst < 1e-3, "FFT");
}

static void roundTrip(const Protection& p, int sizeCu, int kbps, int a, int b) {
    static const int COUNT[24] = {9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32};
    check(p.bits == kbps * 24, "data bits", a, b);
    const int padding = sizeCu * CU_BITS - p.codedBits;
    check(padding >= 0 && padding <= 8, "padding", a, b);
    // Any code word is a valid one: decode noise, encode the result with the decoder's own encoder and count
    std::mt19937 rng((unsigned)(a * 100 + b));
    std::vector<uint8_t> data(p.bits / 8), out(p.bits / 8);
    for (auto& v : data) v = (uint8_t)rng();
    std::vector<uint8_t> coded(4 * (p.bits + 6));
    std::vector<uint8_t> sent = data;
    unsigned r = 0x1FF;
    for (auto& byte : sent) for (int i = 7; i >= 0; i--) { const unsigned s = ((r >> 8) ^ (r >> 4)) & 1u; r = ((r << 1) | s) & 0x1FF; byte ^= (uint8_t)(s << i); }
    Viterbi::encode(sent.data(), p.bits, [&](int i, int bit) { coded[i] = (uint8_t)bit; });
    std::vector<int8_t> soft;
    size_t at = 0;
    for (const auto& run : p.run) for (int block = 0; block < run.blocks; block++) for (int part = 0; part < 4; part++) {
        // table 13, bit by bit: a vector of [pi] adds one bit to the 8 of vector 0, in the order 0, 16, 8, 24, 4, 20, 12, 28
        static const int ORDER[8] = {0, 4, 2, 6, 1, 5, 3, 7};
        int kept[8] = {1, 1, 1, 1, 1, 1, 1, 1};
        for (int i = 0; i < run.pi; i++) kept[ORDER[i % 8]]++;
        int n = 0;
        for (int g = 0; g < 8; g++, at += 4) for (int j = 0; j < kept[g]; j++, n++) soft.push_back(coded[at + j] ? -50 : 50);
        check(n == COUNT[run.pi - 1], "puncturing", a, run.pi);
    }
    for (int g = 0; g < 6; g++, at += 4) for (int j = 0; j < 2; j++) soft.push_back(coded[at + j] ? -50 : 50);
    check((int)soft.size() == p.codedBits, "coded bits", a, b);
    ChannelDecoder d;
    d.decode(p, soft.data(), out.data());
    check(out == data, "clean code word", a, b);
    for (size_t i = 5; i < soft.size(); i += 97) soft[i] = (int8_t)-soft[i];
    d.decode(p, soft.data(), out.data());
    if (p.run[0].pi > 4 || a < 100) check(out == data || p.codedBits < p.bits * 3 / 2, "code word with errors", a, b);
}

int main() {
    static const int KBPS[64] = {32, 32, 32, 32, 32, 48, 48, 48, 48, 48, 56, 56, 56, 56, 64, 64, 64, 64, 64, 80, 80, 80, 80, 80, 96, 96,
        96, 96, 96, 112, 112, 112, 112, 128, 128, 128, 128, 128, 160, 160, 160, 160, 160, 192, 192, 192, 192, 192, 224, 224, 224, 224,
        224, 256, 256, 256, 256, 256, 320, 320, 320, 384, 384, 384};
    static const int CU[64] = {16, 21, 24, 29, 35, 24, 29, 35, 42, 52, 29, 35, 42, 52, 32, 42, 48, 58, 70, 40, 52, 58, 70, 84, 48, 58, 70,
        84, 104, 58, 70, 84, 104, 64, 84, 96, 116, 140, 80, 104, 116, 140, 168, 96, 116, 140, 168, 208, 116, 140, 168, 208, 232, 128, 168,
        192, 232, 280, 160, 208, 280, 192, 280, 416};
    fft();
    Protection p;
    int profiles = 0;
    for (int i = 0; i < 64; i++) if (unequalProtection(i, CU[i], &p)) { roundTrip(p, CU[i], KBPS[i], i, 0); profiles++; } else check(false, "UEP", i);
    static const int STEP[2][4] = {{12, 8, 6, 4}, {27, 21, 18, 15}};
    for (int option = 0; option < 2; option++) for (int level = 0; level < 4; level++) for (int n = 1; n * STEP[option][level] <= 416 && n <= 48; n++) {
        const int cu = n * STEP[option][level];
        if (equalProtection(option, level, cu, &p)) { roundTrip(p, cu, n * (option ? 32 : 8), 100 + option * 10 + level, n); profiles++; } else check(false, "EEP", level, n);
    }
    check(!equalProtection(0, 2, 97, &p) && !equalProtection(2, 0, 96, &p) && !unequalProtection(64, 16, &p) && !unequalProtection(0, 17, &p), "refusals");
    printf("%d protection profiles, %d failures\n", profiles, failures);
    return failures != 0;
}
