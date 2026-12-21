// SPDX-License-Identifier: AGPL-3.0-or-later
#include "viterbi.h"

namespace rtldab {

// State = the last six bits, newest in bit 0. Both generators' ends (delay 0 and delay 6) are tapped in all four
// outputs, so state i (bit 5 clear) and i + 32 lead to 2i and 2i + 1 with branch metrics +m, -m / -m, +m.
// Path metrics are 16 bits and compared by the sign of their difference, so they may wrap around: their spread stays
// far below 32768 (six steps of at most 4 x 127), and nothing ever has to be renormalised. The sums are unsigned:
// only those are allowed to wrap in C++.
void Viterbi::decode(const int8_t* soft, int bits, uint8_t* out) {
    const int steps = bits + 6;
    if ((int)decisions_.size() < steps) decisions_.resize(steps);
    // signs of the outputs for states 0..7 (bits 0..2 = delays 1..3): taps {2,3}, {1,2,3} and {1}
    static const I8 SIGN0 = {1, 1, -1, -1, -1, -1, 1, 1};
    static const I8 SIGN1 = {1, -1, -1, 1, -1, 1, 1, -1};
    static const I8 SIGN2 = {1, -1, 1, -1, 1, -1, 1, -1};
    static const I8 EVEN[4] = {I8{} + 1, I8{} + 2, I8{} + 4, I8{} + 8};
    static const I8 ODD[4] = {I8{} + 16, I8{} + 32, I8{} + 64, I8{} + 128};
    U8 metric[2][8];
    for (auto& v : metric[0]) v = U8{} + 30000;
    metric[0][0][0] = 36000;                                   // the encoder starts at state 0
    U8* from = metric[0];
    U8* to = metric[1];
    for (int n = 0; n < steps; n++, soft += 4) {
        const I8 a = SIGN0 * (int16_t)(soft[0] + soft[3]);
        const I8 b = SIGN1 * (int16_t)soft[1];
        const I8 c = SIGN2 * (int16_t)soft[2];
        const I8 s = a + b, d = b - a;
        const U8 m[4] = {(U8)(s + c), (U8)(s - c), (U8)(d + c), (U8)(d - c)};          // delay 4 flips output 2, delay 5 flips outputs 0 and 3
        I8 won = {};
        for (int v = 0; v < 4; v++) {
            const U8 lo = from[v], hi = from[v + 4];
            const U8 p = lo + m[v], q = hi - m[v], r = lo - m[v], t = hi + m[v];
            const I8 dq = (I8)(q - p) > 0, dt = (I8)(t - r) > 0;   // all ones where the path from i + 32 wins
            const U8 even = (q & (U8)dq) | (p & (U8)~dq), odd = (t & (U8)dt) | (r & (U8)~dt);
            won |= (dq & EVEN[v]) | (dt & ODD[v]);
            to[2 * v] = __builtin_shufflevector(even, odd, 0, 8, 1, 9, 2, 10, 3, 11);
            to[2 * v + 1] = __builtin_shufflevector(even, odd, 4, 12, 5, 13, 6, 14, 7, 15);
        }
        decisions_[n] = won;
        std::swap(from, to);
    }
    // Back from state 0, where the tail bits leave the encoder
    const int16_t* won = reinterpret_cast<const int16_t*>(decisions_.data());
    unsigned state = 0;
    unsigned byte = 0;
    for (int n = steps - 1; n >= 0; n--) {
        const unsigned bit = state & 1, i = state >> 1;
        if (n < bits) {
            byte |= bit << (7 - (n & 7));
            if ((n & 7) == 0) { out[n >> 3] = (uint8_t)byte; byte = 0; }
        }
        const unsigned high = ((uint16_t)won[8 * n + (i & 7)] >> ((i >> 3) + 4 * bit)) & 1u;
        state = i | (high << 5);
    }
}

}  // namespace rtldab
