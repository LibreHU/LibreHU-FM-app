// SPDX-License-Identifier: AGPL-3.0-or-later
// Runs the demodulator over a recording (unsigned 8-bit I/Q, 2.048 MS/s), without threads or a dongle.
// decode_iq <file.u8.iq> <start CU> <size CU> <option 0 A / 1 B | 2 UEP> <level | index> <out.fic> <out.msc> [seconds]
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <vector>
#include "../src/main/cpp/ofdm.h"

using namespace rtldab;

namespace {
struct Decoder : Demodulator::Sink {
    FicDecoder fic;
    std::unique_ptr<SubchannelDecoder> sub;
    int8_t ficSoft[FIC_SYMBOLS * SYMBOL_BITS];
    FILE *ficOut = nullptr, *mscOut = nullptr;
    int fibs = 0, wrong = 0, sent = 0, frames = 0, skip = 0;

    void onSymbol(int symbol, const int8_t* soft) override {
        if (symbol <= FIC_SYMBOLS) {
            std::copy(soft, soft + SYMBOL_BITS, ficSoft + (symbol - 1) * SYMBOL_BITS);
            if (symbol < FIC_SYMBOLS) return;
            uint8_t out[FIC_GROUPS * FIC_GROUP_BYTES];
            const int n = fic.decode(ficSoft, out);
            fwrite(out, FIB, n, ficOut);
            fibs += n; wrong += fic.wrong; sent += fic.sent;
        } else if (sub) sub->symbol((symbol - 1 - FIC_SYMBOLS) % CIF_SYMBOLS, soft);
        if (sub && symbol > FIC_SYMBOLS && !(sub->symbols() >> (((symbol - 1 - FIC_SYMBOLS) % CIF_SYMBOLS) + 1))) {
            std::vector<uint8_t> f(sub->frameBytes());
            if (sub->endCif(f.data())) { fwrite(f.data(), 1, f.size(), mscOut); frames++; }
        }
    }
};
}  // namespace

int main(int argc, char** argv) {
    if (argc < 8) { fprintf(stderr, "decode_iq file start size option level out.fic out.msc [seconds]\n"); return 2; }
    FILE* in = fopen(argv[1], "rb");
    Decoder d;
    Protection p;
    const int start = atoi(argv[2]), size = atoi(argv[3]), option = atoi(argv[4]), level = atoi(argv[5]);
    if (size > 0) {
        if (!(option == 2 ? unequalProtection(level, size, &p) : equalProtection(option, level, size, &p))) { fprintf(stderr, "bad protection\n"); return 2; }
        d.sub = std::make_unique<SubchannelDecoder>(start, size, p);
    }
    d.ficOut = fopen(argv[6], "wb"); d.mscOut = fopen(argv[7], "wb");
    if (!in || !d.ficOut || !d.mscOut) { perror("open"); return 2; }
    int64_t limit = argc > 8 ? (int64_t)(atof(argv[8]) * SAMPLE_RATE) : INT64_MAX;
    auto ring = std::make_unique<Ring>();
    auto demod = std::make_unique<Demodulator>();
    std::vector<uint8_t> buf(32768);
    int frames = 0, lost = 0, none = 0, firstFrame = -1;
    const auto t0 = std::chrono::steady_clock::now();
    while (limit > 0) {
        const size_t n = fread(buf.data(), 1, buf.size(), in) / 2;
        if (n == 0) break;
        ring->write(buf.data(), (int64_t)n);
        limit -= (int64_t)n;
        for (;;) {
            const auto r = demod->step(*ring, d.sub ? d.sub->symbols() : 0, d);
            if (r == Demodulator::Result::NEED_DATA) break;
            if (r == Demodulator::Result::FRAME) {
                if (frames++ == 0) firstFrame = (int)(ring->written() * 1000 / SAMPLE_RATE);
                if (getenv("TRACE")) printf("%lld f=%.1f Hz clk=%.1f ppm snr=%.1f dB\n", (long long)demod->position(), demod->frequencyHz(), demod->clockPpm(), demod->snrDb());
            }
            if (r == Demodulator::Result::LOST) lost++;
            if (r == Demodulator::Result::NO_SIGNAL) none++;
        }
    }
    const double cpu = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    const double seconds = (double)ring->written() / SAMPLE_RATE;
    printf("%.2f s, first frame after %d ms, %d frames, lost %d, none %d, %d FIBs, FIC channel errors %.2e, %d logical frames, "
           "f %.0f Hz, clock %.1f ppm, SNR %.1f dB, %.2f %% of one core\n",
           seconds, firstFrame, frames, lost, none, d.fibs, d.sent ? (double)d.wrong / d.sent : -1, d.frames,
           demod->frequencyHz(), demod->clockPpm(), demod->snrDb(), 100 * cpu / seconds);
    return 0;
}
