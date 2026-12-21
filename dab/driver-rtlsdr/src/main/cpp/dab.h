// SPDX-License-Identifier: AGPL-3.0-or-later
// DAB transmission mode I (ETSI EN 300 401): frame layout, tables, and the channel decoder (depuncturing, Viterbi,
// energy dispersal, time de-interleaving) for the FIC and for one sub-channel.
#pragma once
#include <cstdint>
#include <vector>
#include "viterbi.h"

namespace rtldab {

constexpr int SAMPLE_RATE = 2048000;
constexpr int FFT_N = 2048;            // useful part of a symbol, 1 ms: carriers 1 kHz apart
constexpr int GUARD = 504;
constexpr int SYMBOL = FFT_N + GUARD;
constexpr int NULL_LEN = 2656;
constexpr int SYMBOLS = 76;            // phase reference, 3 FIC, 72 MSC
constexpr int FRAME = NULL_LEN + SYMBOLS * SYMBOL;   // 196608 samples, 96 ms
constexpr int CARRIERS = 1536;
constexpr int SYMBOL_BITS = 2 * CARRIERS;
constexpr int FIC_SYMBOLS = 3;
constexpr int CIFS = 4;                // common interleaved frames (24 ms) per transmission frame
constexpr int CIF_SYMBOLS = 18;
constexpr int CIF_CU = 864;            // capacity units of 64 bits
constexpr int CU_BITS = 64;
constexpr int FIC_GROUPS = 4;          // the frame's 12 FIBs are coded three by three
constexpr int FIC_GROUP_BYTES = 96;
constexpr int FIB = 32;

/** The phase reference symbol (clause 14.3.2) as FFT bins; zero where there is no carrier. */
void phaseReference(float* re, float* im);

/** Frequency interleaving (clause 14.6): the FFT bin that carries QPSK symbol n. */
void carrierMap(uint16_t* bins);

/** A convolutional code word: up to four runs of [blocks] x 128 coded bits, each with its puncturing vector (1..24). */
struct Protection {
    struct Run { int blocks, pi; } run[4];
    int bits;                          // data bits (without tail)
    int codedBits;                     // after puncturing, tail included, padding not
};

/** Equal protection: [option] 0 = A, 1 = B; [level] 0..3 = 1..4. False when the size doesn't fit the profile. */
bool equalProtection(int option, int level, int sizeCu, Protection* out);
/** Unequal protection: [index] into table 8 / 15. False when out of range or [sizeCu] isn't the table's. */
bool unequalProtection(int index, int sizeCu, Protection* out);

/** Undoes puncturing, convolutional coding and energy dispersal of one code word. */
class ChannelDecoder {
public:
    /** [soft]: protection.codedBits values; [out]: protection.bits / 8 bytes. */
    void decode(const Protection& protection, const int8_t* soft, uint8_t* out);
    /** After decode() of the same code word: coded bits received with the wrong sign, out of those sent. */
    void countErrors(const Protection& protection, const uint8_t* decoded, int* wrong, int* sent) const;

private:
    Viterbi viterbi_;
    std::vector<int8_t> full_;         // depunctured
};

/** The FIC of one frame. */
class FicDecoder {
public:
    FicDecoder();
    /** [soft]: the three FIC symbols; [fibs]: room for 12 FIBs. Returns how many had a good CRC (kept, in order). */
    int decode(const int8_t* soft, uint8_t* fibs);
    int wrong = 0, sent = 0;           // channel errors of the last frame's code words that decoded correctly
    int checked = 0;                   // code words of that frame that did

private:
    Protection protection_;
    ChannelDecoder decoder_;
};

/** One sub-channel: collects its bits CIF by CIF, undoes the time interleaving (16 CIFs) and decodes. */
class SubchannelDecoder {
public:
    SubchannelDecoder(int startCu, int sizeCu, const Protection& protection);
    /** The 18-bit set of CIF symbols this sub-channel lies in. */
    uint32_t symbols() const { return symbols_; }
    int frameBytes() const { return protection_.bits / 8; }
    /** One wanted symbol of the current CIF. */
    void symbol(int index, const int8_t* soft);
    /** The current CIF is complete. True when [out] (frameBytes()) got a logical frame: from the 16th CIF on. */
    bool endCif(uint8_t* out);
    /** After a gap in the reception. */
    void reset() { filled_ = 0; }

private:
    const int first_, bits_;
    const Protection protection_;
    uint32_t symbols_ = 0;
    ChannelDecoder decoder_;
    std::vector<int8_t> history_;      // 16 CIFs
    std::vector<int8_t> word_;
    int slot_ = 0;
    int filled_ = 0;
};

uint16_t crc16(const uint8_t* data, int length);
static inline bool fibOk(const uint8_t* fib) { return (uint16_t)~crc16(fib, 30) == (uint16_t)((fib[30] << 8) | fib[31]); }

}  // namespace rtldab
