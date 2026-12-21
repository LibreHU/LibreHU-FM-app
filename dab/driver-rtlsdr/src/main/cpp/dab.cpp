// SPDX-License-Identifier: AGPL-3.0-or-later
#include "dab.h"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace rtldab {

void phaseReference(float* re, float* im) {
    // Table 24 (h, period 16) and table 23 (i, n per run of 32 carriers from k = -768; the DC carrier is skipped)
    static const uint8_t H[4][16] = {
        {0, 2, 0, 0, 0, 0, 1, 1, 2, 0, 0, 0, 2, 2, 1, 1}, {0, 3, 2, 3, 0, 1, 3, 0, 2, 1, 2, 3, 2, 3, 3, 0},
        {0, 0, 0, 2, 0, 2, 1, 3, 2, 2, 0, 2, 2, 0, 1, 3}, {0, 1, 2, 1, 0, 3, 3, 2, 2, 3, 2, 1, 2, 1, 3, 2}};
    static const uint8_t OFFSET[48] = {1, 2, 0, 1, 3, 2, 2, 3, 2, 1, 2, 3, 1, 2, 3, 3, 2, 2, 2, 1, 1, 3, 1, 2,
                                       3, 1, 1, 1, 2, 2, 1, 0, 2, 2, 3, 3, 0, 2, 1, 3, 3, 3, 3, 0, 3, 0, 1, 1};
    static const float COS[4] = {1, 0, -1, 0}, SIN[4] = {0, 1, 0, -1};
    std::fill_n(re, FFT_N, 0.f); std::fill_n(im, FFT_N, 0.f);
    for (int run = 0; run < 48; run++) {
        const bool positive = run >= 24;
        const int row = positive ? (4 - run % 4) % 4 : run % 4;
        for (int j = 0; j < 32; j++) {
            const int k = positive ? 1 + 32 * (run - 24) + j : -768 + 32 * run + j;
            const int phase = (H[row][j % 16] + OFFSET[run]) & 3;
            re[k & (FFT_N - 1)] = COS[phase]; im[k & (FFT_N - 1)] = SIN[phase];
        }
    }
}

void carrierMap(uint16_t* bins) {
    int n = 0;
    for (int i = 0, v = 0; i < FFT_N; i++) {
        if (i > 0) v = (13 * v + 511) % FFT_N;
        if (v >= 256 && v <= 1792 && v != 1024) bins[n++] = (uint16_t)((v - 1024) & (FFT_N - 1));
    }
}

// Clause 11.1.2: every puncturing vector keeps the first bits of each group of four; how many, per group of 32 bits
static const uint8_t KEPT[24][8] = {
    {2, 1, 1, 1, 1, 1, 1, 1}, {2, 1, 1, 1, 2, 1, 1, 1}, {2, 1, 2, 1, 2, 1, 1, 1}, {2, 1, 2, 1, 2, 1, 2, 1},
    {2, 2, 2, 1, 2, 1, 2, 1}, {2, 2, 2, 1, 2, 2, 2, 1}, {2, 2, 2, 2, 2, 2, 2, 1}, {2, 2, 2, 2, 2, 2, 2, 2},
    {3, 2, 2, 2, 2, 2, 2, 2}, {3, 2, 2, 2, 3, 2, 2, 2}, {3, 2, 3, 2, 3, 2, 2, 2}, {3, 2, 3, 2, 3, 2, 3, 2},
    {3, 3, 3, 2, 3, 2, 3, 2}, {3, 3, 3, 2, 3, 3, 3, 2}, {3, 3, 3, 3, 3, 3, 3, 2}, {3, 3, 3, 3, 3, 3, 3, 3},
    {4, 3, 3, 3, 3, 3, 3, 3}, {4, 3, 3, 3, 4, 3, 3, 3}, {4, 3, 4, 3, 4, 3, 3, 3}, {4, 3, 4, 3, 4, 3, 4, 3},
    {4, 4, 4, 3, 4, 3, 4, 3}, {4, 4, 4, 3, 4, 4, 4, 3}, {4, 4, 4, 4, 4, 4, 4, 3}, {4, 4, 4, 4, 4, 4, 4, 4}};

static void finish(Protection* p) {
    int blocks = 0, coded = 12;                                // the tail: 24 coded bits, half of them sent
    for (const auto& r : p->run) if (r.blocks > 0) { blocks += r.blocks; coded += r.blocks * 4 * (8 + r.pi); }
    p->bits = 32 * blocks;
    p->codedBits = coded;
}

bool equalProtection(int option, int level, int sizeCu, Protection* out) {
    // Tables 9 / 18 (A) and 10 / 20 (B): capacity units per step n, block counts L = m n + b, puncturing vectors
    static const struct { int cu, m1, b1, m2, b2, pi1, pi2; } A[4] = {
        {12, 6, -3, 0, 3, 24, 23}, {8, 2, -3, 4, 3, 14, 13}, {6, 6, -3, 0, 3, 8, 7}, {4, 4, -3, 2, 3, 3, 2}},
        B[4] = {{27, 24, -3, 0, 3, 10, 9}, {21, 24, -3, 0, 3, 6, 5}, {18, 24, -3, 0, 3, 4, 3}, {15, 24, -3, 0, 3, 2, 1}};
    if (option < 0 || option > 1 || level < 0 || level > 3) return false;
    const auto& t = (option ? B : A)[level];
    const int n = sizeCu / t.cu;
    if (n < 1 || n * t.cu != sizeCu) return false;
    *out = {{{t.m1 * n + t.b1, t.pi1}, {t.m2 * n + t.b2, t.pi2}, {0, 0}, {0, 0}}, 0, 0};
    if (option == 0 && level == 1 && n == 1) { out->run[0] = {5, 13}; out->run[1] = {1, 12}; }   // 8 kbit/s 2-A
    finish(out);
    return out->codedBits <= sizeCu * CU_BITS;
}

bool unequalProtection(int index, int sizeCu, Protection* out) {
    // Tables 8 and 15: size in CU, block counts L1..L4, puncturing vectors PI1..PI4
    static const uint16_t T[64][9] = {
        {16, 3, 4, 17, 0, 5, 3, 2, 0}, {21, 3, 3, 18, 0, 11, 6, 5, 0}, {24, 3, 4, 14, 3, 15, 9, 6, 8},
        {29, 3, 4, 14, 3, 22, 13, 8, 13}, {35, 3, 5, 13, 3, 24, 17, 12, 17}, {24, 4, 3, 26, 3, 5, 4, 2, 3},
        {29, 3, 4, 26, 3, 9, 6, 4, 6}, {35, 3, 4, 26, 3, 15, 10, 6, 9}, {42, 3, 4, 26, 3, 24, 14, 8, 15},
        {52, 3, 5, 25, 3, 24, 18, 13, 18}, {29, 6, 10, 23, 3, 5, 4, 2, 3}, {35, 6, 10, 23, 3, 9, 6, 4, 5},
        {42, 6, 12, 21, 3, 16, 7, 6, 9}, {52, 6, 10, 23, 3, 23, 13, 8, 13}, {32, 6, 9, 31, 2, 5, 3, 2, 3},
        {42, 6, 9, 33, 0, 11, 6, 5, 0}, {48, 6, 12, 27, 3, 16, 8, 6, 9}, {58, 6, 10, 29, 3, 23, 13, 8, 13},
        {70, 6, 11, 28, 3, 24, 18, 12, 18}, {40, 6, 10, 41, 3, 6, 3, 2, 3}, {52, 6, 10, 41, 3, 11, 6, 5, 6},
        {58, 6, 11, 40, 3, 16, 8, 6, 7}, {70, 6, 10, 41, 3, 23, 13, 8, 13}, {84, 6, 10, 41, 3, 24, 17, 12, 18},
        {48, 7, 9, 53, 3, 5, 4, 2, 4}, {58, 7, 10, 52, 3, 9, 6, 4, 6}, {70, 6, 12, 51, 3, 16, 9, 6, 10},
        {84, 6, 10, 53, 3, 22, 12, 9, 12}, {104, 6, 13, 50, 3, 24, 18, 13, 19}, {58, 14, 17, 50, 3, 5, 4, 2, 5},
        {70, 11, 21, 49, 3, 9, 6, 4, 8}, {84, 11, 23, 47, 3, 16, 8, 6, 9}, {104, 11, 21, 49, 3, 23, 12, 9, 14},
        {64, 12, 19, 62, 3, 5, 3, 2, 4}, {84, 11, 21, 61, 3, 11, 6, 5, 7}, {96, 11, 22, 60, 3, 16, 9, 6, 10},
        {116, 11, 21, 61, 3, 22, 12, 9, 14}, {140, 11, 20, 62, 3, 24, 17, 13, 19}, {80, 11, 19, 87, 3, 5, 4, 2, 4},
        {104, 11, 23, 83, 3, 11, 6, 5, 9}, {116, 11, 24, 82, 3, 16, 8, 6, 11}, {140, 11, 21, 85, 3, 22, 11, 9, 13},
        {168, 11, 22, 84, 3, 24, 18, 12, 19}, {96, 11, 20, 110, 3, 6, 4, 2, 5}, {116, 11, 22, 108, 3, 10, 6, 4, 9},
        {140, 11, 24, 106, 3, 16, 10, 6, 11}, {168, 11, 20, 110, 3, 22, 13, 9, 13},
        {208, 11, 21, 109, 3, 24, 20, 13, 24}, {116, 12, 22, 131, 3, 8, 6, 2, 6}, {140, 12, 26, 127, 3, 12, 8, 4, 11},
        {168, 11, 20, 134, 3, 16, 10, 7, 9}, {208, 11, 22, 132, 3, 24, 16, 10, 15},
        {232, 11, 24, 130, 3, 24, 20, 12, 20}, {128, 11, 24, 154, 3, 6, 5, 2, 5}, {168, 11, 24, 154, 3, 12, 9, 5, 10},
        {192, 11, 27, 151, 3, 16, 10, 7, 10}, {232, 11, 22, 156, 3, 24, 14, 10, 13},
        {280, 11, 26, 152, 3, 24, 19, 14, 18}, {160, 11, 26, 200, 3, 8, 5, 2, 6}, {208, 11, 25, 201, 3, 13, 9, 5, 10},
        {280, 11, 26, 200, 3, 24, 17, 9, 17}, {192, 11, 27, 247, 3, 8, 6, 2, 7}, {280, 11, 24, 250, 3, 16, 9, 7, 10},
        {416, 12, 28, 245, 3, 24, 20, 14, 23}};
    if (index < 0 || index > 63) return false;
    const uint16_t* t = T[index];
    if (t[0] != sizeCu) return false;
    *out = {{{t[1], t[5]}, {t[2], t[6]}, {t[3], t[7]}, {t[4], t[8]}}, 0, 0};
    finish(out);
    return out->codedBits <= sizeCu * CU_BITS;
}

/** Clause 10: x^9 + x^5 + 1 from all ones, restarted for every code word; 511 bits long, so 511 bytes repeat too. */
static void descramble(uint8_t* data, int length) {
    static const std::vector<uint8_t> sequence = [] {
        std::vector<uint8_t> s(511);
        unsigned r = 0x1FF;
        for (auto& byte : s) for (int i = 7; i >= 0; i--) {
            const unsigned b = ((r >> 8) ^ (r >> 4)) & 1u;
            r = ((r << 1) | b) & 0x1FF;
            byte = (uint8_t)(byte | (b << i));
        }
        return s;
    }();
    for (int i = 0; i < length; i++) data[i] ^= sequence[i % 511];
}

void ChannelDecoder::decode(const Protection& p, const int8_t* soft, uint8_t* out) {
    full_.assign(4 * (p.bits + 6), 0);
    int8_t* to = full_.data();
    for (const auto& r : p.run) {
        if (r.blocks <= 0) continue;
        const uint8_t* kept = KEPT[r.pi - 1];
        for (int g = 0; g < 32 * r.blocks; g++, to += 4) for (int j = 0; j < kept[g & 7]; j++) to[j] = *soft++;
    }
    for (int g = 0; g < 6; g++, to += 4) { to[0] = *soft++; to[1] = *soft++; }
    viterbi_.decode(full_.data(), p.bits, out);
    descramble(out, p.bits / 8);
}

void ChannelDecoder::countErrors(const Protection& p, const uint8_t* decoded, int* wrong, int* sent) const {
    uint8_t data[FIC_GROUP_BYTES];
    if (p.bits / 8 > (int)sizeof data) return;
    std::memcpy(data, decoded, p.bits / 8);
    descramble(data, p.bits / 8);
    int bad = 0;
    Viterbi::encode(data, p.bits, [&](int i, int bit) { if (bit ? full_[i] > 0 : full_[i] < 0) bad++; });
    *wrong += bad;
    *sent += p.codedBits;
}

uint16_t crc16(const uint8_t* data, int length) {
    uint16_t crc = 0xFFFF;
    for (int i = 0; i < length; i++) {
        crc = (uint16_t)(crc ^ (data[i] << 8));
        for (int b = 0; b < 8; b++) crc = (uint16_t)((crc & 0x8000) ? (crc << 1) ^ 0x1021 : crc << 1);
    }
    return crc;
}

FicDecoder::FicDecoder() {
    protection_ = {{{21, 16}, {3, 15}, {0, 0}, {0, 0}}, 0, 0};   // clause 11.2: 768 data bits, 2304 coded
    finish(&protection_);
}

int FicDecoder::decode(const int8_t* soft, uint8_t* fibs) {
    int good = 0;
    wrong = sent = checked = 0;
    for (int g = 0; g < FIC_GROUPS; g++) {
        uint8_t data[FIC_GROUP_BYTES];
        decoder_.decode(protection_, soft + g * (FIC_SYMBOLS * SYMBOL_BITS / FIC_GROUPS), data);
        int ok = 0;
        for (int i = 0; i < FIC_GROUP_BYTES; i += FIB) if (fibOk(data + i)) { std::memcpy(fibs + FIB * good++, data + i, FIB); ok++; }
        if (ok == FIC_GROUP_BYTES / FIB) { decoder_.countErrors(protection_, data, &wrong, &sent); checked++; }
    }
    return good;
}

SubchannelDecoder::SubchannelDecoder(int startCu, int sizeCu, const Protection& protection)
    : first_(startCu * CU_BITS), bits_(sizeCu * CU_BITS), protection_(protection),
      history_(16 * (size_t)bits_), word_(bits_) {
    for (int s = first_ / SYMBOL_BITS; s <= (first_ + bits_ - 1) / SYMBOL_BITS; s++) symbols_ |= 1u << s;
}

void SubchannelDecoder::symbol(int index, const int8_t* soft) {
    const int begin = std::max(first_, index * SYMBOL_BITS), end = std::min(first_ + bits_, (index + 1) * SYMBOL_BITS);
    if (begin < end) std::memcpy(&history_[(size_t)slot_ * bits_ + (begin - first_)], soft + (begin - index * SYMBOL_BITS), end - begin);
}

bool SubchannelDecoder::endCif(uint8_t* out) {
    // Clause 12: bit i of a logical frame is sent DELAY[i % 16] CIFs late, so the frame is whole 15 CIFs after its first
    static const uint8_t DELAY[16] = {0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15};
    const int newest = slot_;
    slot_ = (slot_ + 1) & 15;
    if (filled_ < 16) filled_++;
    if (filled_ < 16) return false;
    const int8_t* from[16];
    for (int j = 0; j < 16; j++) from[j] = &history_[(size_t)((newest + 1 + DELAY[j]) & 15) * bits_];
    for (int i = 0; i < bits_; i += 16) for (int j = 0; j < 16; j++) word_[i + j] = from[j][i + j];
    decoder_.decode(protection_, word_.data(), out);
    return true;
}

}  // namespace rtldab
