// SPDX-License-Identifier: AGPL-3.0-or-later
#include "ofdm.h"
#include <algorithm>
#include <cmath>
#include <vector>

namespace rtldab {

namespace {
constexpr int BLOCK = 32;                                      // samples per step of the null symbol search
constexpr int CENTRE = GUARD / 2;                              // the FFT window starts in the middle of the guard interval
constexpr float QUIET = 0.80f;                                 // null symbol against average level: above, no DAB here
constexpr float FOUND = 0.45f;                                 // share of the impulse response in one guard interval; noise: 0.25 to 0.3
constexpr int MISSES = 10;                                     // frames, about a second
constexpr float SLOPE_MAX = 1.6e-3f;                           // 200 ppm
constexpr int LAST_HIGH = 768, FIRST_LOW = FFT_N - 768;
}

Demodulator::Demodulator() {
    phaseReference(refRe_, refIm_);
    carrierMap(map_);
    for (int k = 0; k < FFT_N; k++) {
        const int n = (k + 1) & (FFT_N - 1);
        stepRe_[k] = refRe_[k] * refRe_[n] + refIm_[k] * refIm_[n];
        stepIm_[k] = refRe_[k] * refIm_[n] - refIm_[k] * refRe_[n];
    }
    updateSlope();
}

void Demodulator::reset(int64_t from) {
    tracking_ = false;
    search_ = from;
    missed_ = 0;
    snr_ = 0;
}

float Demodulator::clockPpm() const { return slope_ * FFT_N / (2.f * (float)M_PI * SYMBOL) * 1e6f; }

Demodulator::Result Demodulator::step(const Ring& ring, uint32_t cifSymbols, Sink& sink) {
    if (!tracking_) {
        const Result r = search(ring);
        if (!tracking_) return r;
    }
    const int64_t available = ring.written();
    // Up to the last wanted symbol, and never beyond what is there
    int last = FIC_SYMBOLS;
    if (cifSymbols != 0) last = 1 + FIC_SYMBOLS + (CIFS - 1) * CIF_SYMBOLS + (31 - __builtin_clz(cifSymbols));
    if (available < next_ + (int64_t)(last + 1) * SYMBOL + CENTRE) return Result::NEED_DATA;

    // The phase reference: where the frame really is, and whether it is there at all
    convert(ring, next_, 0);
    auto guard = guardCorrelation();
    transform(0);
    Impulse h = impulse(0);
    if (h.share < FOUND) {
        // a whole carrier off (fast fading, a jump of the oscillator)? Otherwise keep the timing and hope
        const int off = carrierError(0, 3);
        if (off != 0) {
            const float before = frequency_;
            frequency_ += (float)off;
            convert(ring, next_, 0); guard = guardCorrelation(); transform(0);
            h = impulse(0);
            if (h.share < FOUND) frequency_ = before;
        }
    }
    const bool present = h.share >= FOUND;
    int offset = 0;
    if (present) {
        missed_ = 0;
        snr_ += (h.snr - snr_) * (snr_ == 0 ? 1.f : 0.2f);
        offset = h.offset;
        if (std::abs(offset) > 32) {                           // too far for this frame's symbols: move now
            next_ += offset; offset = 0;
            if (available < next_ + (int64_t)(last + 1) * SYMBOL + CENTRE) return Result::NEED_DATA;
            convert(ring, next_, 0); guard = guardCorrelation(); transform(0);
        }
    } else if (++missed_ > MISSES) {
        reset(next_);
        return Result::LOST;
    }

    // The symbols somebody wants, each against the one before it
    int8_t soft[SYMBOL_BITS];
    int slot = 0, have = 0;
    lowRe_ = lowIm_ = highRe_ = highIm_ = 0;
    for (int l = 1; l <= last; l++) {
        const bool wanted = l <= FIC_SYMBOLS || (cifSymbols >> ((l - 1 - FIC_SYMBOLS) % CIF_SYMBOLS) & 1u);
        if (!wanted) continue;
        for (int s = std::max(have + 1, l - 1); s <= l; s++) {
            convert(ring, next_ + (int64_t)s * SYMBOL, s);
            const auto g = guardCorrelation();
            guard.first += g.first; guard.second += g.second;
            slot ^= 1;
            transform(slot);
            have = s;
        }
        demodulate(slot, slot ^ 1, soft);
        sink.onSymbol(l, soft);
    }

    if (present) {
        // What is left of the frequency error turns the guard interval against the end of its symbol, 1 ms later
        frequency_ += 0.5f * std::atan2(guard.second, guard.first) / (2.f * (float)M_PI);
        const float low = std::atan2(lowIm_, lowRe_), high = std::atan2(highIm_, highRe_);
        slope_ = std::clamp(slope_ + 0.3f * (high - low) / 768.f, -SLOPE_MAX, SLOPE_MAX);
        if (std::fabs(slope_ - slopeUsed_) > 2e-6f) updateSlope();
    }
    next_ += FRAME + offset;
    return Result::FRAME;
}

/** Looks for the null symbol in one frame's worth of samples: the quietest 1.3 ms. */
Demodulator::Result Demodulator::search(const Ring& ring) {
    constexpr int WINDOW = NULL_LEN / BLOCK, BLOCKS = FRAME / BLOCK + WINDOW + 1;
    // plus the phase reference and the three symbols after it, for the first estimate
    if (ring.written() < search_ + (int64_t)BLOCKS * BLOCK + 5 * SYMBOL) return Result::NEED_DATA;
    std::vector<int> level(BLOCKS);
    int64_t total = 0, sumRe = 0, sumIm = 0;
    const int dcRe = (int)std::lround(dcRe_), dcIm = (int)std::lround(dcIm_);
    for (int b = 0; b < BLOCKS; b++) {
        const uint8_t* p = ring.at(search_ + (int64_t)b * BLOCK);
        int sum = 0, re = 0, im = 0;
        for (int i = 0; i < 2 * BLOCK; i += 2) {
            sum += std::abs(p[i] - dcRe) + std::abs(p[i + 1] - dcIm);
            re += p[i]; im += p[i + 1];
        }
        level[b] = sum; total += sum; sumRe += re; sumIm += im;
    }
    dcRe_ = (float)sumRe / (float)(BLOCKS * BLOCK);
    dcIm_ = (float)sumIm / (float)(BLOCKS * BLOCK);
    int window = 0;
    for (int b = 0; b < WINDOW; b++) window += level[b];
    int best = window, at = 0;
    for (int b = 1; b + WINDOW <= BLOCKS; b++) {
        window += level[b + WINDOW - 1] - level[b - 1];
        if (window < best) { best = window; at = b; }
    }
    const float average = (float)total / (float)BLOCKS * (float)WINDOW;
    if ((float)best < QUIET * average && acquire(ring, search_ + (int64_t)at * BLOCK + NULL_LEN)) return Result::FRAME;
    search_ += FRAME;
    return Result::NO_SIGNAL;
}

/** [reference]: about where the phase reference symbol starts (a few dozen samples off). */
bool Demodulator::acquire(const Ring& ring, int64_t reference) {
    // Fraction of a carrier first, from the guard intervals of four symbols …
    frequency_ = 0;
    float re = 0, im = 0;
    for (int s = 0; s < 4; s++) {
        convert(ring, reference + (int64_t)s * SYMBOL, 0);
        const auto g = guardCorrelation();
        re += g.first; im += g.second;
    }
    frequency_ = std::atan2(im, re) / (2.f * (float)M_PI);
    // … then whole carriers, from the pattern of the phase steps (it doesn't mind the timing error) …
    convert(ring, reference, 0);
    transform(0);
    frequency_ += (float)carrierError(0, 48);                  // 48 kHz: 200 ppm at 240 MHz
    // … and with the frequency right, the timing
    for (int pass = 0; pass < 2; pass++) {
        convert(ring, reference, 0);
        transform(0);
        const Impulse h = impulse(0);
        if (h.share < FOUND) return false;
        reference += h.offset;
        snr_ = h.snr;
        if (std::abs(h.offset) <= 8) break;
    }
    tracking_ = true;
    missed_ = 0;
    next_ = reference;
    return true;
}

/** One symbol, frequency corrected, to timeRe_ / timeIm_. [symbol]: its number in the frame, for a steady phase. */
void Demodulator::convert(const Ring& ring, int64_t start, int symbol) {
    const uint8_t* p = ring.at(start);
    const double step = -2.0 * M_PI * frequency_ / FFT_N;
    const double phase = std::fmod(step * symbol * SYMBOL, 2.0 * M_PI);
    F4 c, s;
    for (int i = 0; i < 4; i++) { c[i] = (float)std::cos(phase + step * i); s[i] = (float)std::sin(phase + step * i); }
    const float stepC = (float)std::cos(4 * step), stepS = (float)std::sin(4 * step);
    const float dcRe = dcRe_, dcIm = dcIm_;
    for (int n = 0; n < SYMBOL; n += 4) {
        const U8x8 v = load<U8x8>(p + 2 * n);
        const F4 re = __builtin_convertvector(__builtin_shufflevector(v, v, 0, 2, 4, 6), F4) - dcRe;
        const F4 im = __builtin_convertvector(__builtin_shufflevector(v, v, 1, 3, 5, 7), F4) - dcIm;
        store(timeRe_ + n, re * c - im * s);
        store(timeIm_ + n, re * s + im * c);
        const F4 turned = c * stepC - s * stepS;
        s = c * stepS + s * stepC;
        c = turned;
    }
}

/** The guard interval repeats the end of the symbol: the phase between them is 2 pi x the frequency error in carriers. */
std::pair<float, float> Demodulator::guardCorrelation() const {
    F4 re = {}, im = {};
    for (int n = 0; n < GUARD; n += 4) {
        const F4 ar = load<F4>(timeRe_ + n), ai = load<F4>(timeIm_ + n);
        const F4 br = load<F4>(timeRe_ + n + FFT_N), bi = load<F4>(timeIm_ + n + FFT_N);
        re += ar * br + ai * bi;
        im += ar * bi - ai * br;
    }
    return {hsum(re), hsum(im)};
}

void Demodulator::transform(int slot) { fft_.run(timeRe_ + CENTRE, timeIm_ + CENTRE, bins_[slot].re, bins_[slot].im); }

/** By how many carriers the phase reference in [slot] is shifted, within +-[range]. */
int Demodulator::carrierError(int slot, int range) const {
    const Split<FFT_N>& x = bins_[slot];
    std::vector<float> re(FFT_N), im(FFT_N);
    for (int k = 0; k < FFT_N; k++) {
        const int n = (k + 1) & (FFT_N - 1);
        re[k] = x.re[k] * x.re[n] + x.im[k] * x.im[n];
        im[k] = x.re[k] * x.im[n] - x.im[k] * x.re[n];
    }
    float best = -1;
    int at = 0;
    for (int shift = -range; shift <= range; shift++) {
        float sr = 0, si = 0;
        for (int k = -768; k < 768; k++) {
            const int a = k & (FFT_N - 1), b = (k + shift) & (FFT_N - 1);
            sr += re[b] * stepRe_[a] + im[b] * stepIm_[a];
            si += im[b] * stepRe_[a] - re[b] * stepIm_[a];
        }
        const float power = sr * sr + si * si;
        if (power > best) { best = power; at = shift; }
    }
    return at;
}

/**
 * The channel's impulse response from the phase reference in [slot]: the guard-interval-long stretch with the most
 * energy holds the paths that help; [offset] is how far the symbol start has to move to put it in the middle.
 */
Demodulator::Impulse Demodulator::impulse(int slot) {
    const Split<FFT_N>& x = bins_[slot];
    for (int k = 0; k < FFT_N; k += 4) {
        const F4 ar = load<F4>(x.re + k), ai = load<F4>(x.im + k), br = load<F4>(refRe_ + k), bi = load<F4>(refIm_ + k);
        store(work_.re + k, ar * br + ai * bi);
        store(work_.im + k, ai * br - ar * bi);
    }
    fft_.run(work_.im, work_.re, response_.im, response_.re);  // inverse
    float* power = work_.re;
    F4 sum = {};
    for (int k = 0; k < FFT_N; k += 4) {
        const F4 r = load<F4>(response_.re + k), i = load<F4>(response_.im + k), e = r * r + i * i;
        store(power + k, e);
        sum += e;
    }
    const float total = hsum(sum);
    if (!(total > 0)) return {0, 0, -20};
    float* energy = work_.im;                                  // energy[t]: delays t .. t + GUARD - 1, circular
    float window = 0;
    for (int d = 0; d < GUARD; d++) window += power[d];
    int top = 0;
    for (int t = 0; t < FFT_N; t++) {
        energy[t] = window;
        if (window > energy[top]) top = t;
        window += power[(t + GUARD) & (FFT_N - 1)] - power[t];
    }
    const float best = energy[top];
    int left = 0, right = 0;                                   // a lone path fits in many places: take the middle
    while (left < GUARD && energy[(top - left - 1) & (FFT_N - 1)] > 0.985f * best) left++;
    while (right < GUARD && energy[(top + right + 1) & (FFT_N - 1)] > 0.985f * best) right++;
    int offset = (top + (right - left) / 2) & (FFT_N - 1);
    if (offset >= FFT_N / 2) offset -= FFT_N;
    const float noise = std::max(total - best, 1e-6f * total) / (float)(FFT_N - GUARD);       // per delay
    const float signal = std::max(best - noise * GUARD, 1e-3f * total);
    return {best / total, offset, 10.f * std::log10(signal / (noise * FFT_N))};
}

/** Differential QPSK of the symbol in [slot] against the one in [previous], to 3072 soft bits. */
void Demodulator::demodulate(int slot, int previous, int8_t* soft) {
    const Split<FFT_N>&a = bins_[slot], &b = bins_[previous];
    float level = 0;
    const auto half = [&](int from, int to, float* sumRe, float* sumIm) {
        F4 amount = {}, across = {};
        for (int k = from; k < to; k += 4) {
            const F4 ar = load<F4>(a.re + k), ai = load<F4>(a.im + k), br = load<F4>(b.re + k), bi = load<F4>(b.im + k);
            const F4 c = load<F4>(slopeRe_ + k), s = load<F4>(slopeIm_ + k);
            const F4 r = ar * br + ai * bi, i = ai * br - ar * bi;
            const F4 re = r * c - i * s, im = r * s + i * c;
            store(work_.re + k, re);
            store(work_.im + k, im);
            // distance from the nearest of the four phases: along |re| + |im|, across sign(re) im - sign(im) re
            const I4 sr = (I4)re & INT32_MIN, si = (I4)im & INT32_MIN;
            amount += (F4)((I4)re ^ sr) + (F4)((I4)im ^ si);
            across += (F4)((I4)im ^ sr) - (F4)((I4)re ^ si);
        }
        const float sum = hsum(amount);
        level += sum;
        *sumRe += sum;
        *sumIm += hsum(across);
    };
    bins_[slot].re[0] = bins_[slot].im[0] = 0;                 // no carrier at the centre
    half(0, LAST_HIGH + 4, &highRe_, &highIm_);
    half(FIRST_LOW, FFT_N, &lowRe_, &lowIm_);

    // A carrier's amplitude says how much its bits can be trusted, so all keep the same scale
    const F4 scale = (level > 0 ? 40.f * 2 * CARRIERS / level : 0.f) - F4{};
    const auto quantise = [&](const float* from, int8_t* to, int begin, int end) {
        for (int k = begin; k < end; k += 4) {
            F4 v = load<F4>(from + k) * scale;
            const I4 high = v > 127.f, low = v < -127.f;
            v = (F4)(((I4)v & ~high) | ((I4)(127.f - F4{}) & high));
            v = (F4)(((I4)v & ~low) | ((I4)(-127.f - F4{}) & low));
            const I4 n = __builtin_convertvector(v, I4);
            for (int i = 0; i < 4; i++) to[k + i] = (int8_t)n[i];
        }
    };
    quantise(work_.re, softRe_, 0, LAST_HIGH + 4); quantise(work_.re, softRe_, FIRST_LOW, FFT_N);
    quantise(work_.im, softIm_, 0, LAST_HIGH + 4); quantise(work_.im, softIm_, FIRST_LOW, FFT_N);
    for (int n = 0; n < CARRIERS; n++) { soft[n] = softRe_[map_[n]]; soft[n + CARRIERS] = softIm_[map_[n]]; }
}

/** The sampling clock's error turns carrier k by k x slope from one symbol to the next: the correction per bin. */
void Demodulator::updateSlope() {
    slopeUsed_ = slope_;
    const double c = std::cos(slope_), s = -std::sin(slope_);
    double r = 1, i = 0;
    for (int k = 0; k <= FFT_N / 2; k++) {
        slopeRe_[k] = (float)r; slopeIm_[k] = (float)i;
        slopeRe_[(FFT_N - k) & (FFT_N - 1)] = (float)r;
        if (k > 0) slopeIm_[FFT_N - k] = (float)-i;
        const double t = r * c - i * s;
        i = r * s + i * c;
        r = t;
    }
}

}  // namespace rtldab
