// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once
#include <cstdint>
#include "dab.h"
#include "fft.h"
#include "ring.h"

namespace rtldab {

/**
 * OFDM demodulator for DAB mode I at 2.048 MS/s. It only transforms the symbols somebody wants (the phase reference,
 * the FIC and those that carry the chosen sub-channel, each with its predecessor), which is what makes DAB affordable
 * on the head unit's slow cores: about 20 of a frame's 76 symbols for a usual station.
 *
 * Finds the frame by its null symbol, then follows it with the phase reference symbol: timing from the channel's
 * impulse response, whole carriers of frequency error from the reference's phase pattern, fractions from the guard
 * intervals, and the sampling clock's error from the phase slope over the carriers.
 */
class Demodulator {
public:
    enum class Result {
        NEED_DATA,      // nothing done: more samples have to arrive first
        NO_SIGNAL,      // searched one frame's worth of samples in vain
        FRAME,          // one frame done, its symbols went to the sink
        LOST,           // the ensemble is gone after a second without phase reference: searching again
    };

    class Sink {
    public:
        virtual ~Sink() = default;
        /** [symbol] 1..75 of the frame, 3072 soft bits in sending order (positive = 0). */
        virtual void onSymbol(int symbol, const int8_t* soft) = 0;
    };

    Demodulator();
    /** Forget everything and search from sample [from] on; [keepClock]: the frequency errors stay (same dongle). */
    void reset(int64_t from);
    /** [cifSymbols]: the wanted symbols of each CIF, bit 0 = the first of 18. */
    Result step(const Ring& ring, uint32_t cifSymbols, Sink& sink);

    bool tracking() const { return tracking_; }
    int64_t position() const { return tracking_ ? next_ : search_; }
    /** Carrier frequency error in Hz, sampling clock error in ppm, signal to noise ratio in dB. */
    float frequencyHz() const { return frequency_ * 1000.f; }
    float clockPpm() const;
    float snrDb() const { return snr_; }

private:
    struct Impulse { float share; int offset; float snr; };

    Result search(const Ring& ring);
    bool acquire(const Ring& ring, int64_t reference);
    void convert(const Ring& ring, int64_t start, int symbol);
    std::pair<float, float> guardCorrelation() const;
    void transform(int slot);
    int carrierError(int slot, int range) const;
    Impulse impulse(int slot);
    void demodulate(int slot, int previous, int8_t* soft);
    void updateSlope();

    Fft2048 fft_;
    alignas(16) float refRe_[FFT_N], refIm_[FFT_N];            // phase reference
    alignas(16) float stepRe_[FFT_N], stepIm_[FFT_N];          // its phase steps from carrier to carrier
    uint16_t map_[CARRIERS];
    alignas(16) float timeRe_[SYMBOL], timeIm_[SYMBOL];
    Split<FFT_N> bins_[2];
    Split<FFT_N> work_, response_;
    alignas(16) float slopeRe_[FFT_N], slopeIm_[FFT_N];
    alignas(16) int8_t softRe_[FFT_N], softIm_[FFT_N];

    bool tracking_ = false;
    int64_t search_ = 0;               // where the next search starts
    int64_t next_ = 0;                 // first sample of the next frame's phase reference symbol
    int missed_ = 0;                   // frames in a row without a usable phase reference
    float frequency_ = 0;              // carriers (kHz)
    float slope_ = 0;                  // radians per carrier and symbol
    float slopeUsed_ = 1;
    float dcRe_ = 127.4f, dcIm_ = 127.4f;
    float snr_ = 0;
    // sums over a frame, for the slope
    float lowRe_ = 0, lowIm_ = 0, highRe_ = 0, highIm_ = 0;
};

}  // namespace rtldab
