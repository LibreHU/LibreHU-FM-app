// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once
#include <cstdint>
#include <vector>
#include "simd.h"

namespace rtldab {

/**
 * The DAB mother code (ETSI EN 300 401, clause 11.1): constraint length 7, rate 1/4, generators 133, 171, 145, 133
 * (octal), six zero tail bits. Soft bits are int8: positive = 0, negative = 1, 0 = erased (punctured).
 */
class Viterbi {
public:
    /** [soft]: 4 values per bit for [bits] data bits plus the 6 tail bits. [out]: bits / 8 bytes, first bit = MSB. */
    void decode(const int8_t* soft, int bits, uint8_t* out);

    /** The coded bit [j] (0..3) of every step for the data in [data], as the transmitter makes them: for error counts. */
    template <class F> static void encode(const uint8_t* data, int bits, F&& each) {
        unsigned r = 0;                                        // newest bit = LSB, delay 6 = bit 6
        for (int i = 0; i < bits + 6; i++) {
            const unsigned b = i < bits ? (data[i >> 3] >> (7 - (i & 7))) & 1u : 0u;
            r = ((r << 1) | b) & 0x7F;
            const int x0 = __builtin_parity(r & 0x6D), x1 = __builtin_parity(r & 0x4F), x2 = __builtin_parity(r & 0x53);
            each(4 * i, x0); each(4 * i + 1, x1); each(4 * i + 2, x2); each(4 * i + 3, x0);
        }
    }

private:
    std::vector<I8> decisions_;
};

}  // namespace rtldab
