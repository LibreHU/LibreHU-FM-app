// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once
#include <array>
#include <cstdint>
#include <vector>
#include "fft.h"

/** Analogue PMR446 (narrow FM, 16 channels of 12.5 kHz from 446.0 to 446.2 MHz): the signal processing, without threads. */
namespace rtldab {
namespace pmr {

constexpr int CHANNELS = 16;
constexpr double FIRST_HZ = 446006250, SPACING_HZ = 12500;
constexpr int RATE = 960000;                       // samples per second: 28.8 MHz / 30
constexpr int AUDIO_RATE = 24000;
/** Beside the channels, not between them: the RTL2832U's own carrier in the middle is on nobody's channel. */
constexpr double CENTER_HZ = 446350000;
constexpr int PIECE = 4096;                        // samples given at a time (Ring::BLOCK)
constexpr int SLOT = 4 * PIECE;                    // 17 ms: what the watch decides on
constexpr int BINS = Fft2048::N;
constexpr double BIN_HZ = (double)RATE / BINS;

/** Low-pass taps (Kaiser window, about 60 dB), unity gain; [cutoff] at half amplitude, as a share of the sample rate. */
std::vector<float> lowpass(int taps, double cutoff);

/** Low-pass and one sample in [factor], on complex samples given in pieces of any size. */
class Decimator {
public:
    Decimator(std::vector<float> taps, int factor);
    void reset();
    /** Returns how many samples it wrote: at most n / factor + 1. */
    int run(const float* re, const float* im, int n, float* outRe, float* outIm);

private:
    std::vector<float> taps_, re_, im_;
    const int factor_;
    size_t kept_ = 0;
};

/** Shifts a frequency to zero; the phase goes on from one piece to the next. */
class Mixer {
public:
    /** The part of the spectrum around [hz] goes to 0 Hz. */
    void tune(double hz, double rate) { step_ = -hz / rate; }
    void run(const uint8_t* iq, int n, float* re, float* im);

private:
    double step_ = 0, phase_ = 0;                  // turns
};

/** Averaged power spectrum. */
class Spectrum {
public:
    Spectrum();
    void clear();
    /** [n] samples, a multiple of BINS. */
    void add(const uint8_t* iq, int n);
    /** Mean power of the bin [k] away from the centre, -BINS/2 .. BINS/2 - 1. */
    float at(int k) const { return sum_[k & (BINS - 1)] / (float)(count_ > 0 ? count_ : 1); }
    /** The noise between the signals, per bin, over the bins [from, to): most of them must be free of signals. */
    float floor(int from, int to) const;

private:
    Fft2048 fft_;
    alignas(16) float window_[BINS];
    std::array<float, BINS> sum_{};
    int count_ = 0;
    Split<BINS> in_, out_;
    mutable std::vector<float> sorted_;
};

/** What a slot shows of one channel. */
struct Level {
    float snr = 0;                                 // power in the channel over the noise there, minus 1
    float power = 0;
    double offset = 0;                             // where the signal lies, Hz from the channel's middle
    bool narrow = false;                           // a bare carrier: nobody speaks
};

/** The 16 channels in one slot's spectrum; [shift]: the dongle's frequency error at 446 MHz, in Hz. */
std::array<Level, CHANNELS> levels(const Spectrum& spectrum, double shift);

/** One channel's sound: channel filter, FM discriminator, voice filter. */
class Voice {
public:
    Voice();
    /** [hz]: middle of the signal, from the centre of the samples. */
    void start(double hz);
    /** Up to PIECE samples; appends the sound (AUDIO_RATE, full scale 1). */
    void run(const uint8_t* iq, int n, std::vector<float>& out);
    /** Constant envelope as FM has it (1) or not, as noise (0.5); since start(). */
    float purity() const { return parts_ > 0 ? (float)(purity_ / parts_) : 0; }

private:
    struct Biquad {
        double b0, b1, b2, a1, a2, x1 = 0, x2 = 0, y1 = 0, y2 = 0;
        double run(double x) {
            const double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1; x1 = x; y2 = y1; y1 = y;
            return y;
        }
    };
    static Biquad highpass(double hz, double q);
    static Biquad lowpassBiquad(double hz, double q);
    double level(double x);

    Mixer mixer_;
    Decimator coarse_, channel_;
    std::array<Biquad, 4> filters_;
    double re_ = 0, im_ = 0, deemphasis_ = 0, loud_ = 0;
    double m2_ = 0, m4_ = 0, purity_ = 0;
    int inPart_ = 0, parts_ = 0, heard_ = 0;
};

/**
 * The dongle's frequency error from FM broadcast stations, which lie on a 100 kHz grid: a cheap dongle is 50 ppm off,
 * nearly two PMR channels. Windows of samples around window(i) are given one by one until done().
 */
class Calibration {
public:
    static constexpr int WINDOWS = 12;             // tried at most
    static constexpr int SLOTS = 9;                // samples of each: 154 ms
    static double windowHz(int i);
    void begin(int window);
    /** PIECE samples of this window, in order. */
    void add(const uint8_t* iq);
    void end();
    /** Enough stations agree. */
    bool done() const { return stations_ >= 3; }
    /** How many stations agree (0 or 2 and more), and the error they show: measured / true - 1. */
    int stations() const { return stations_ >= 2 ? stations_ : 0; }
    double error() const { return stations_ >= 2 ? error_ : 0; }

private:
    double hz_ = 0;
    Spectrum spectrum_;
    std::vector<uint8_t> samples_;
    std::vector<double> errors_;
    int stations_ = 0;
    double error_ = 0;
};

}  // namespace pmr
}  // namespace rtldab
