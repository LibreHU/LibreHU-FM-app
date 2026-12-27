// SPDX-License-Identifier: AGPL-3.0-or-later
#include "pmr_dsp.h"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace rtldab {
namespace pmr {

namespace {
constexpr float MIDDLE = 127.4f;                   // of the RTL2832U's unsigned samples

double bessel(double x) {
    double sum = 1, term = 1;
    for (int k = 1; k < 30; k++) { term *= (x / (2 * k)) * (x / (2 * k)); sum += term; }
    return sum;
}

float dot(const float* a, const float* b, int n) {
    F4 sum{};
    int i = 0;
    for (; i + 4 <= n; i += 4) sum += load<F4>(a + i) * load<F4>(b + i);
    float rest = 0;
    for (; i < n; i++) rest += a[i] * b[i];
    return hsum(sum) + rest;
}
}  // namespace

std::vector<float> lowpass(int taps, double cutoff) {
    std::vector<float> h(taps);
    std::vector<double> d(taps);
    constexpr double BETA = 5.65;
    double sum = 0;
    for (int i = 0; i < taps; i++) {
        const double t = i - (taps - 1) / 2.0, u = 2 * t / (taps - 1);
        const double sinc = std::abs(t) < 1e-9 ? 2 * cutoff : std::sin(2 * M_PI * cutoff * t) / (M_PI * t);
        d[i] = sinc * bessel(BETA * std::sqrt(std::max(0.0, 1 - u * u))) / bessel(BETA);
        sum += d[i];
    }
    for (int i = 0; i < taps; i++) h[i] = (float)(d[i] / sum);
    return h;
}

// --- Decimator, Mixer ------------------------------------------------------------------------------------------------

Decimator::Decimator(std::vector<float> taps, int factor) : taps_(std::move(taps)), factor_(factor) { reset(); }

void Decimator::reset() {
    kept_ = taps_.size() - 1;
    re_.assign(kept_, 0.f);
    im_.assign(kept_, 0.f);
}

int Decimator::run(const float* re, const float* im, int n, float* outRe, float* outIm) {
    re_.resize(kept_ + n);
    im_.resize(kept_ + n);
    std::copy_n(re, n, re_.begin() + (std::ptrdiff_t)kept_);
    std::copy_n(im, n, im_.begin() + (std::ptrdiff_t)kept_);
    const size_t all = kept_ + n, taps = taps_.size();
    size_t at = 0;
    int out = 0;
    for (; at + taps <= all; at += factor_, out++) {
        outRe[out] = dot(&re_[at], taps_.data(), (int)taps);
        outIm[out] = dot(&im_[at], taps_.data(), (int)taps);
    }
    // the filter is longer than the step: what is left always starts inside the samples there are
    kept_ = all - at;
    std::copy(re_.begin() + (std::ptrdiff_t)at, re_.end(), re_.begin());
    std::copy(im_.begin() + (std::ptrdiff_t)at, im_.end(), im_.begin());
    return out;
}

void Mixer::run(const uint8_t* iq, int n, float* re, float* im) {
    // four oscillators side by side, each four samples on at a time
    F4 c, s;
    for (int k = 0; k < 4; k++) {
        const double a = 2 * M_PI * (phase_ + k * step_);
        c[k] = (float)std::cos(a); s[k] = (float)std::sin(a);
    }
    const float dc = (float)std::cos(8 * M_PI * step_), ds = (float)std::sin(8 * M_PI * step_);
    int i = 0;
    for (; i + 4 <= n; i += 4) {
        const F4 x = {iq[2 * i] - MIDDLE, iq[2 * i + 2] - MIDDLE, iq[2 * i + 4] - MIDDLE, iq[2 * i + 6] - MIDDLE};
        const F4 y = {iq[2 * i + 1] - MIDDLE, iq[2 * i + 3] - MIDDLE, iq[2 * i + 5] - MIDDLE, iq[2 * i + 7] - MIDDLE};
        store(re + i, x * c - y * s);
        store(im + i, x * s + y * c);
        const F4 next = c * dc - s * ds;
        s = c * ds + s * dc;
        c = next;
    }
    for (int k = 0; i < n; i++, k++) {
        const float x = iq[2 * i] - MIDDLE, y = iq[2 * i + 1] - MIDDLE;
        re[i] = x * c[k] - y * s[k];
        im[i] = x * s[k] + y * c[k];
    }
    phase_ += n * step_;
    phase_ -= std::floor(phase_);
}

// --- Spectrum --------------------------------------------------------------------------------------------------------

Spectrum::Spectrum() {
    for (int i = 0; i < BINS; i++) window_[i] = (float)(0.5 - 0.5 * std::cos(2 * M_PI * i / BINS));
}

void Spectrum::clear() { sum_.fill(0); count_ = 0; }

void Spectrum::add(const uint8_t* iq, int n) {
    for (; n >= BINS; n -= BINS, iq += 2 * BINS) {
        for (int i = 0; i < BINS; i++) {
            in_.re[i] = (iq[2 * i] - MIDDLE) * window_[i];
            in_.im[i] = (iq[2 * i + 1] - MIDDLE) * window_[i];
        }
        fft_.run(in_.re, in_.im, out_.re, out_.im);
        for (int i = 0; i < BINS; i += 4) {
            const F4 r = load<F4>(out_.re + i), m = load<F4>(out_.im + i);
            store(&sum_[i], load<F4>(&sum_[i]) + r * r + m * m);
        }
        count_++;
    }
}

float Spectrum::floor(int from, int to) const {
    sorted_.clear();
    for (int k = from; k < to; k++) sorted_.push_back(at(k));
    if (sorted_.empty()) return 1e-9f;
    // The level that 35 % of the bins stay under: signals on half of them don't move it much. For noise alone, averaged
    // over [count_] spectra (a gamma distribution, taken as normal), it lies this far under the mean.
    const auto third = sorted_.begin() + (std::ptrdiff_t)(sorted_.size() * 35 / 100);
    std::nth_element(sorted_.begin(), third, sorted_.end());
    const float under = 1 - 0.385f / std::sqrt((float)std::max(count_, 1));
    return std::max(*third / under, 1e-9f);
}

// --- the 16 channels -------------------------------------------------------------------------------------------------

std::array<Level, CHANNELS> levels(const Spectrum& spectrum, double shift) {
    constexpr int HALF = 10;                       // +- 4.7 kHz: a channel without the ends of its neighbours
    std::array<Level, CHANNELS> result;
    // around the 16 channels, away from the ends of the band and from the RTL2832U's own carrier
    const int first = (int)std::lround((FIRST_HZ - CENTER_HZ + shift) / BIN_HZ);
    const int last = first + (int)std::lround((CHANNELS - 1) * SPACING_HZ / BIN_HZ);
    const float noise = spectrum.floor(std::max(first - 200, -BINS / 2 + 40), std::min(last + 200, -10));
    for (int c = 0; c < CHANNELS; c++) {
        const double middle = (FIRST_HZ + c * SPACING_HZ - CENTER_HZ + shift) / BIN_HZ;
        const int m = (int)std::lround(middle);
        Level& l = result[c];
        float power = 0, best = 0;
        int peak = m;
        for (int k = m - HALF; k <= m + HALF; k++) {
            const float p = spectrum.at(k);
            power += p;
            if (p > best) { best = p; peak = k; }
        }
        l.power = power;
        l.snr = power / (noise * (2 * HALF + 1)) - 1;
        double weight = 0, moment = 0;
        float near = 0, above = 0;
        for (int k = m - 13; k <= m + 13; k++) {
            const float p = std::max(0.f, spectrum.at(k) - 2 * noise);
            weight += p;
            moment += p * (k - middle);
            above += p;
            if (std::abs(k - peak) <= 2) near += p;
        }
        l.offset = weight > 0 ? moment / weight * BIN_HZ : 0;
        l.narrow = above > 0 && near > 0.97f * above;
    }
    return result;
}

// --- Voice -----------------------------------------------------------------------------------------------------------

namespace {
constexpr double DEVIATION_HZ = 2500;              // the most a 12.5 kHz channel allows
constexpr double DEEMPHASIS_HZ = 300;              // talkies raise the voice by 6 dB per octave
constexpr double LOUD = 0.35;                      // level the voice is brought to (mean, not peak)
constexpr double GAIN_MAX = 4;                     // a quiet microphone, not the noise
constexpr int PART = 48;                           // 2 ms: shorter than a fade in a moving car
}  // namespace

Voice::Biquad Voice::highpass(double hz, double q) {
    const double w = 2 * M_PI * hz / AUDIO_RATE, a = std::sin(w) / (2 * q), c = std::cos(w), a0 = 1 + a;
    return {(1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - a) / a0};
}
Voice::Biquad Voice::lowpassBiquad(double hz, double q) {
    const double w = 2 * M_PI * hz / AUDIO_RATE, a = std::sin(w) / (2 * q), c = std::cos(w), a0 = 1 + a;
    return {(1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - a) / a0};
}

// 960 kHz -> 96 kHz -> 24 kHz; the second filter is the channel's: 5 kHz to each side, the next channel 60 dB down.
Voice::Voice() : coarse_(lowpass(44, 48.0 / 960), 10), channel_(lowpass(140, 5.0 / 96), 4) { start(0); }

void Voice::start(double hz) {
    mixer_ = Mixer();
    mixer_.tune(hz, RATE);
    coarse_.reset();
    channel_.reset();
    // Butterworth, 6th order: away with the calling tones (CTCSS, up to 250 Hz) that open the talkies' squelch
    filters_ = {highpass(310, 0.5176), highpass(310, 0.7071), highpass(310, 1.9319), lowpassBiquad(3400, 0.7071)};
    re_ = im_ = deemphasis_ = loud_ = 0;
    m2_ = m4_ = purity_ = 0;
    inPart_ = parts_ = heard_ = 0;
}

double Voice::level(double x) {
    // Follows the loudness: up in 20 ms, so that a click doesn't count, down in two seconds, so that a quiet voice is
    // raised but the pauses hardly are. The filters' first milliseconds are no voice.
    if (heard_ < AUDIO_RATE / 100) { heard_++; return x; }
    const double a = std::abs(x);
    loud_ += (a - loud_) * (a > loud_ ? 1 / (0.02 * AUDIO_RATE) : 1 / (2.0 * AUDIO_RATE));
    const double y = x * std::min(GAIN_MAX, LOUD / std::max(loud_, 1e-6)), over = std::abs(y) - 0.6;
    return over <= 0 ? y : std::copysign(0.6 + 0.4 * std::tanh(over / 0.4), y);    // peaks rounded off, never clipped
}

void Voice::run(const uint8_t* iq, int n, std::vector<float>& out) {
    alignas(16) float re[PIECE], im[PIECE], re2[PIECE / 10 + 1], im2[PIECE / 10 + 1], re3[PIECE / 40 + 2], im3[PIECE / 40 + 2];
    mixer_.run(iq, n, re, im);
    const int middle = coarse_.run(re, im, n, re2, im2);
    const int count = channel_.run(re2, im2, middle, re3, im3);
    constexpr double SCALE = AUDIO_RATE / (2 * M_PI * DEVIATION_HZ);
    static const double SMOOTH = 1 - std::exp(-2 * M_PI * DEEMPHASIS_HZ / AUDIO_RATE);
    for (int i = 0; i < count; i++) {
        const double r = re3[i], m = im3[i], power = r * r + m * m;
        m2_ += power; m4_ += power * power;
        if (++inPart_ == PART) {
            if (m4_ > 0) { purity_ += m2_ * m2_ / (PART * m4_); parts_++; }
            m2_ = m4_ = 0; inPart_ = 0;
        }
        const double re1 = r * re_ + m * im_, im1 = m * re_ - r * im_;
        re_ = r; im_ = m;
        double x = (re1 == 0 && im1 == 0 ? 0 : std::atan2(im1, re1)) * SCALE;
        for (Biquad& f : filters_) x = f.run(x);
        deemphasis_ += (x - deemphasis_) * SMOOTH;
        out.push_back((float)level(deemphasis_ * 3));
    }
}

// --- Calibration -----------------------------------------------------------------------------------------------------

namespace {
constexpr double GRID_HZ = 100000;
constexpr double WORST = 1.2e-4;                   // 120 ppm: worse than any dongle met
constexpr double AGREE = 4e-6;
constexpr int REACH = 3;                           // grid places looked at to each side of the window's middle

/** The mean frequency of a station: FM without its programme, whose average is zero. */
double carrier(const std::vector<uint8_t>& iq, double hz) {
    Mixer mixer;
    mixer.tune(hz, RATE);
    static const std::vector<float> TAPS = lowpass(44, 110.0 / 960);
    Decimator filter(TAPS, 4);
    const int64_t total = (int64_t)iq.size() / 2, expected = total / 4;
    alignas(16) float re[PIECE], im[PIECE], re2[PIECE / 4 + 1], im2[PIECE / 4 + 1];
    double lastRe = 0, lastIm = 0, sum = 0, weights = 0;
    int64_t at = 0;
    for (int64_t i = 0; i + PIECE <= total; i += PIECE) {
        mixer.run(&iq[2 * i], PIECE, re, im);
        const int n = filter.run(re, im, PIECE, re2, im2);
        for (int k = 0; k < n; k++, at++) {
            const double r = re2[k], m = im2[k], re1 = r * lastRe + m * lastIm, im1 = m * lastRe - r * lastIm;
            lastRe = r; lastIm = m;
            // Weighted by a Hann window: the bass at both ends would weigh thousands of Hz otherwise.
            const double w = 0.5 - 0.5 * std::cos(2 * M_PI * (double)at / (double)expected);
            if (at < 20) continue;
            sum += w * std::atan2(im1, re1); weights += w;
        }
    }
    return weights > 0 ? sum / weights * (RATE / 4) / (2 * M_PI) : 0;
}
}  // namespace

/** From the middle of the band to both ends in long steps; between two grid points, off the RTL2832U's own carrier. */
double Calibration::windowHz(int i) { return 88450000.0 + ((i * 7 + 14) % 24) * 800000.0; }

void Calibration::begin(int window) {
    hz_ = windowHz(window);
    spectrum_.clear();
    samples_.clear();
    samples_.reserve((size_t)SLOTS * SLOT * 2);
}

void Calibration::add(const uint8_t* iq) {
    spectrum_.add(iq, PIECE);
    samples_.insert(samples_.end(), iq, iq + 2 * PIECE);
}

void Calibration::end() {
    const float noise = spectrum_.floor(-BINS / 2 + 60, BINS / 2 - 60);
    // power of each grid place of the window, 100 kHz wide
    std::array<double, 2 * REACH + 4> power{};
    const auto place = [&](int g) { return (g - REACH - 1.5) * GRID_HZ; };
    for (size_t g = 0; g < power.size(); g++) {
        const int m = (int)std::lround(place((int)g) / BIN_HZ);
        for (int k = m - 106; k <= m + 106; k++) if (std::abs(k) > 3 && std::abs(k) < BINS / 2 - 20) power[g] += spectrum_.at(k);
        power[g] /= 213 * noise;
    }
    // not the outermost two to each side: a station there is cut by the dongle's own filter
    for (int g = 2; g + 2 < (int)power.size(); g++) {
        // 17 dB over the noise, and stronger than what is beside it
        const double beside = std::max({power[g - 1], power[g + 1], power[g - 2], power[g + 2]});
        if (power[g] < 50 || power[g] < beside) continue;
        const double off = carrier(samples_, place(g)), error = off / (hz_ + place(g));
        if (std::abs(error) < WORST) errors_.push_back(error);
    }
    std::sort(errors_.begin(), errors_.end());
    // the largest group that agrees
    stations_ = 0;
    for (size_t i = 0; i < errors_.size(); i++) {
        size_t j = i;
        double sum = 0;
        for (; j < errors_.size() && errors_[j] - errors_[i] <= 2 * AGREE; j++) sum += errors_[j];
        if ((int)(j - i) > stations_) { stations_ = (int)(j - i); error_ = sum / (double)(j - i); }
    }
}

}  // namespace pmr
}  // namespace rtldab
